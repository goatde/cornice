package dev.cornice.launcher

import android.app.Application
import android.app.KeyguardManager
import android.app.WallpaperManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.apps.AppRepository
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.config.HomeConfig
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.config.SavedWidget
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.panel.PanelActivity
import dev.cornice.launcher.tiling.FIXED_TILES
import dev.cornice.launcher.tiling.Frame
import dev.cornice.launcher.tiling.FreeWindows
import dev.cornice.launcher.tiling.HiddenTask
import dev.cornice.launcher.tiling.HomeKey
import dev.cornice.launcher.tiling.HomeView
import dev.cornice.launcher.tiling.Links
import dev.cornice.launcher.tiling.OwnPresses
import dev.cornice.launcher.tiling.Parking
import dev.cornice.launcher.tiling.Shell
import dev.cornice.launcher.tiling.ShellTask
import dev.cornice.launcher.tiling.Shift
import dev.cornice.launcher.tiling.TILES
import dev.cornice.launcher.tiling.Tile
import dev.cornice.launcher.tiling.Workspaces
import dev.cornice.launcher.tiling.floorOf
import dev.cornice.launcher.tiling.link
import dev.cornice.launcher.tiling.moves
import dev.cornice.launcher.tiling.orphans
import dev.cornice.launcher.tiling.strayed
import dev.cornice.launcher.tiling.taskFor
import dev.cornice.launcher.tiling.windowsOf
import dev.cornice.launcher.ui.WallpaperState
import dev.cornice.launcher.wallpaper.Wallpaper
import dev.cornice.launcher.wallpaper.WallpaperPalette
import dev.cornice.launcher.wallpaper.WallpaperRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val DOCK_LIMIT = 7

/**
 * Tra l'avvio di una finestra e il successivo: One UI può disegnare fuori posto quelle avviate durante
 * l'animazione di un'altra. È una pausa perché nessun segnale dice quando finisce:
 * onTopResumedActivityChanged scatta circa 100 ms dopo l'avvio, l'animazione (in emulatore) dura molto di più.
 */
private const val WINDOW_PAUSE_MS = 700L

/** Quanto la fila aspetta la Home, se sparisce a metà: dallo sfondo Android può bloccare gli avvii. */
private const val OUT_OF_VIEW_MS = 3_000L

/** Quanto si aspetta la Home dopo averla chiamata con il tasto: poi la fila parte lo stesso. */
private const val HOME_KEY_MS = 1_500L

/** Con Shizuku: ogni quanto Cornice guarda quali finestre sono ancora aperte. */
private const val WATCH_MS = 1_000L
/** Quanto dura il cambio della barra delle finestre in One UI. */
private const val CAPTION_MS = 1_500L
/** Dopo un avvio, quanto si seguono le finestre per rimetterle a posto (One UI le sposta di 13 px). */
private const val SETTLE_MS = 5_000L
private const val SETTLE_STEP_MS = 250L
/** Quante letture di fila con tutte le finestre a posto prima di smettere: l'animazione può spostarle ancora. */
private const val SETTLE_STEADY = 3
/** Quante volte, al massimo, si rimette a posto la stessa finestra dopo un avvio, e a che distanza. */
private const val SETTLE_TRIES = 4
private const val RETRY_MS = 1_000L
/** Dopo un ridimensionamento, per quanto e ogni quanto si guarda dove è finita la finestra. */
private const val PLACED_MS = 600L
private const val PLACED_STEP_MS = 100L

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AppRepository(application)
    private val wallpaperRepository = WallpaperRepository(application)
    private var listing: Job? = null
    /** Le finestre ancora da avviare: una fila sola, vince l'ultima richiesta. */
    private var launching: Job? = null
    /** Le app che la fila deve ancora avviare. */
    private var waiting = emptySet<String>()
    private var lastLaunch = 0L
    private val inView = MutableStateFlow(false)
    private val onTop = MutableStateFlow(false)
    /** Gli avvisi delle pressioni di Home fatte da Cornice: il tasto e l'intent che riceve la Home. */
    private val ownKeys = OwnPresses()
    private val ownIntents = OwnPresses()
    /** Le pressioni di Cornice che non hanno ancora portato alla Home. */
    private val homeComing = MutableStateFlow(0)
    /** Con Shizuku: il task di ogni app dei workspace, legato dopo l'avvio. */
    private var bound = emptyMap<String, Int>()
    /** Le finestre degli altri workspace, vive ma nascoste. */
    private val hidden = HashMap<Int, HiddenTask>()
    /** L'ultimo riquadro che Cornice ha dato a ogni finestra, e dove è finita davvero. */
    private val resting = HashMap<Int, Pair<Tile, Tile>>()
    /** Cornice è appena partita, o ci sono ancora sue finestre di prima ridotte a bolla. */
    private var recovering = true
    /** I task che l'utente non può ridimensionare trascinando i bordi. */
    private val locked = HashSet<Int>()
    /** Lo scarto di One UI sui ridimensionamenti, visto in questa sessione. */
    private var shift = Shift()
    /**
     * Sopra quest'altezza Android non lascia salire le finestre, se lo si è visto: i riquadri partono da qui.
     * Non si salva: dipende dalla barra delle finestre, che si cambia in One UI.
     */
    private var floor = Int.MIN_VALUE
    /** La barra delle finestre è cambiata in One UI: il limite è un altro, e si riprova dall'alto. */
    private val captionChanges = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            Log.i(Shell.TAG, "Barra delle finestre cambiata")
            floor = Int.MIN_VALUE
            captionChanged = SystemClock.uptimeMillis()
        }
    }
    private var captionChanged = 0L
    /** L'ultima area dei riquadri arrivata dalla Home: serve quando un'app si chiude da sola. */
    private var frame: Frame? = null
    /** Le finestre tolte di mezzo per un pannello di Cornice. */
    private var parking = Parking()
    /** Le finestre ridotte per un pannello e non riaperte: finché restano giù non si rimettono a posto. */
    private var minimised = false
    private val canTile = FreeWindows.supported(application)
    private val power = application.getSystemService(PowerManager::class.java)
    private val keyguard = application.getSystemService(KeyguardManager::class.java)
    private val wallpaperManager = WallpaperManager.getInstance(application)
    private val onColors = WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0) refreshPalette()
    }

    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    var dockKeys by mutableStateOf(repository.loadDock())
        private set
    var workspaces by mutableStateOf(Workspaces().also { repository.forgetWorkspaces() })
        private set
    var drawerOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var wallpapers by mutableStateOf(
        WallpaperState(
            hasFolder = wallpaperRepository.folder != null,
            current = wallpaperRepository.current,
            themedIcons = repository.themedIcons,
        ),
    )
        private set

    val dock: List<AppEntry>
        get() = apps.associateBy { it.key }.let { byKey -> dockKeys.mapNotNull(byKey::get) }

    val workspaceApps: List<List<AppEntry>>
        get() = apps.associateBy { it.key }.let { byKey -> workspaces.apps.map { it.mapNotNull(byKey::get) } }

    init {
        repository.apps.onEach { apps = it }.launchIn(viewModelScope)
        wallpaperManager.addOnColorsChangedListener(onColors, Handler(Looper.getMainLooper()))
        refreshPalette()
        // Fino alla 0.6.0 il limite si salvava, e restava quello della barra più alta anche tolti i tasti.
        application.deleteSharedPreferences("tiling")
        if (canTile) FreeWindows.watchCaption(application, captionChanges)
        viewModelScope.launch { watchWindows() }
        PanelActivity.shown.onEach(::panelShown).launchIn(viewModelScope)
    }

    private fun refreshPalette() {
        viewModelScope.launch { WallpaperPalette.refresh(getApplication()) }
    }

    override fun onCleared() {
        wallpaperManager.removeOnColorsChangedListener(onColors)
        getApplication<Application>().contentResolver.unregisterContentObserver(captionChanges)
    }

    fun openDrawer() {
        closePanels()
        drawerOpen = true
    }

    fun closePanels() {
        shut()
        reopenIfBack()
    }

    private fun shut() {
        drawerOpen = false
        settingsOpen = false
        query = ""
        if (wallpapers.open) wallpaperRepository.forgetThumbnails()
        wallpapers = wallpapers.copy(open = false, failed = false, configMessage = null)
    }

    /** Scrive la Home nel file di configurazione, con i widget di Home e pannello. */
    fun saveConfig(widgets: List<SavedWidget>, panelWidgets: List<SavedWidget>) {
        val config = HomeConfig(
            dock = dockKeys,
            widgets = widgets,
            panelWidgets = panelWidgets,
            themedIcons = repository.themedIcons,
            seeds = WallpaperPalette.seeds.value,
            study = FocusTimer.log(getApplication()),
            options = OptionsStore.options.value,
        )
        // Subito dopo onStop Android può distruggere l'Activity: il salvataggio deve finire lo stesso.
        viewModelScope.launch(NonCancellable) { ConfigFile.save(getApplication(), config) }
    }

    /** Dock, icone e colori subito; i widget li ricrea l'Activity, che ha l'host. */
    fun applyConfig(config: HomeConfig) {
        dockKeys = config.dock.distinct().take(DOCK_LIMIT)
        repository.saveDock(dockKeys)
        useThemedIcons(config.themedIcons)
        FocusTimer.restoreLog(getApplication(), config.study)
        config.options?.let { OptionsStore.save(getApplication(), it) }
        config.seeds?.let { seeds ->
            viewModelScope.launch {
                val id = wallpaperManager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                WallpaperPalette.set(getApplication(), id, seeds)
            }
        }
        wallpapers = wallpapers.copy(configMessage = R.string.home_restored)
    }

    fun configUnreadable() {
        wallpapers = wallpapers.copy(configMessage = R.string.config_unreadable)
    }

    fun toggleSettings() {
        val open = !settingsOpen
        shut()
        settingsOpen = open
        reopenIfBack()
    }

    fun toggleWallpapers() {
        val open = !wallpapers.open
        shut()
        if (open) {
            wallpapers = wallpapers.copy(open = true)
            listWallpapers()
        }
        reopenIfBack()
    }

    fun useWallpaperFolder(uri: Uri) {
        wallpaperRepository.useFolder(uri)
        wallpapers = wallpapers.copy(hasFolder = true, items = emptyList())
        listWallpapers()
    }

    /** A ogni apertura, così i file aggiunti nel frattempo si vedono. */
    private fun listWallpapers() {
        if (!wallpapers.hasFolder) return
        wallpapers = wallpapers.copy(loading = true)
        listing?.cancel()
        listing = viewModelScope.launch {
            val items = wallpaperRepository.list()
            wallpapers = wallpapers.copy(items = items, loading = false)
        }
    }

    fun applyWallpaper(wallpaper: Wallpaper) {
        if (wallpapers.applying != null) return
        wallpapers = wallpapers.copy(applying = wallpaper.uri, failed = false)
        viewModelScope.launch {
            val done = wallpaperRepository.apply(wallpaper, OptionsStore.options.value.lockWallpaper)
            wallpapers = wallpapers.copy(applying = null, current = wallpaperRepository.current, failed = !done)
        }
    }

    suspend fun thumbnail(wallpaper: Wallpaper) = wallpaperRepository.thumbnail(wallpaper)

    fun useThemedIcons(themed: Boolean) {
        repository.themedIcons = themed
        wallpapers = wallpapers.copy(themedIcons = themed)
    }

    fun launch(app: AppEntry) {
        repository.launch(app)
        closePanels()
    }

    /** Avvia solo l'app scelta, nel suo posto. Se porta a un altro workspace, tornano davanti anche le altre. */
    fun launchTiled(app: AppEntry, frame: Frame) {
        useFrame(frame)
        shut()
        val closed = parking.closed
        parking = Parking()
        if (closed) {
            // Le altre app del workspace le aveva chiuse Cornice: tornano insieme a quella scelta.
            val kept = workspaces.only(apps.mapTo(HashSet()) { it.key })
            keepWorkspaces(if (Shell.active) kept.append(app.key) else kept.open(app.key, FIXED_TILES))
            if (Shell.active) arrangeWithShell(frame) else openWindows(allShown(), tilesOf(frame), chosen = app.key)
            return
        }
        if (Shell.active) {
            launchWithShell(app, frame)
            return
        }
        keepWorkspaces(workspaces.only(apps.mapTo(HashSet()) { it.key }).open(app.key, FIXED_TILES))
        // Parte solo l'app scelta, più quelle che un tocco sul pallino non ha ancora avviato.
        openWindows(waiting, tilesOf(frame), chosen = app.key)
    }

    /** I posti fissi, sotto l'altezza dove Android lascia salire le finestre. */
    private fun tilesOf(frame: Frame): List<Tile> {
        val area = frame.below(floor)
        val count = allShown().size
        // Con Shizuku fermato a workspace pieno le app sono quattro, e i posti fissi solo tre.
        return if (count > FIXED_TILES) area.arrange(count) else area.fixed
    }

    /**
     * Riporta davanti tutte le app del workspace. Con Shizuku le app degli altri workspace si chiudono e quelle
     * di questo si riaprono da capo, ognuna nel suo riquadro. Senza, se è un altro workspace il tasto Home del
     * servizio di accessibilità riduce le finestre di quello che si lascia; se non c'è, o restando nello stesso,
     * si usa [raise].
     */
    fun goToWorkspace(index: Int, frame: Frame, raise: () -> Unit) {
        useFrame(frame)
        // Le finestre coprirebbero un pannello rimasto aperto, che poi sembrerebbe non aprirsi più.
        shut()
        parking = Parking()
        if (Shell.active) {
            keepWorkspaces(workspaces.go(index))
            arrangeWithShell(frame)
            return
        }
        val pressed = index != workspaces.current && pressHome()
        if (!pressed) raise()
        keepWorkspaces(workspaces.go(index))
        openWindows(allShown(), tilesOf(frame))
    }

    /** L'area dei riquadri della Home, a ogni ritorno e rotazione. */
    fun useFrame(next: Frame) {
        if (next == frame) return
        if (next.area != frame?.area) floor = Int.MIN_VALUE
        frame = next
    }

    private fun tilingOn() = canTile && OptionsStore.options.value.tiling

    /**
     * Toglie di mezzo le finestre del workspace prima di un pannello di Cornice, poi fa [then]. Con Shizuku le
     * nasconde, con il servizio di accessibilità le riduce. Falso se non può: niente Shizuku né
     * servizio, e allora [then] tocca a chi chiama.
     */
    fun hideWindows(panel: Boolean, then: () -> Unit): Boolean {
        val next = if (panel) parking.forPanel() else parking.forSettings()
        if (parking.parked || !tilingOn() || allShown().isEmpty()) {
            if (parking.parked) parking = next
            then()
            return true
        }
        val hide: suspend () -> Unit = when {
            Shell.active -> ::hideShown
            pressHome() -> ::awaitHome
            else -> return false
        }
        stopLaunching()
        parking = next.copy(closed = Shell.active)
        launching = viewModelScope.launch {
            try {
                hide()
                then()
            } catch (e: CancellationException) {
                // Il pannello non si aprirà più: basta la Home per riavere le finestre.
                parking = parking.panelSeen()
                throw e
            }
        }
        return true
    }

    /** Con Shizuku: nasconde le finestre del workspace in vista, che resta com'è. */
    private suspend fun hideShown() {
        val tasks = shellTasks() ?: return
        val shown = allShown()
        val windows = windowsOf(shown, bound, tasks.filter { it.free && it.id !in hidden })
        if (!exchange(show = emptyList(), hide = windows)) closeApps(shown, shownToo = true)
    }

    private fun panelShown(shown: Boolean) {
        if (!shown) return reopenIfBack()
        if (parking.waitingPanel) {
            parking = parking.panelSeen()
        } else if (!parking.parked && tilingOn() && Shell.active && allShown().isNotEmpty()) {
            // Aperto da solo (risveglio, sensore): lo si vede solo se le finestre si chiudono. Il tasto Home no,
            // porterebbe la Home sopra il pannello.
            stopLaunching()
            parking = Parking(parked = true, closed = true)
            launching = viewModelScope.launch { hideShown() }
        }
    }

    /**
     * Riapre le finestre tolte di mezzo, se l'utente è tornato alla Home. Quelle solo ridotte può averle già chiuse
     * l'utente: con Shizuku si guarda quali ci sono ancora, senza restano ridotte e tornano toccando il pallino.
     */
    private fun reopenIfBack() {
        val home = HomeView(
            front = inView.value && onTop.value,
            screenReady = power.isInteractive && !keyguard.isKeyguardLocked,
            panelShown = PanelActivity.shown.value,
            homePanels = settingsOpen || wallpapers.open,
        )
        if (!parking.reopen(home)) return
        val closed = parking.closed
        parking = Parking()
        val frame = frame ?: return
        if (!tilingOn()) return
        if (!closed && !Shell.active) {
            Log.i(HomeKey.TAG, "Finestre ridotte: tornano toccando il pallino")
            minimised = true
            return
        }
        Log.i(HomeKey.TAG, "Riapro il workspace ${workspaces.current + 1}")
        if (!Shell.active) return openWindows(allShown(), tilesOf(frame))
        if (closed) return arrangeWithShell(frame)
        stopLaunching()
        launching = viewModelScope.launch {
            shellTasks()?.let(::relink)
            arrangeWithShell(frame)
        }
    }

    /** Il tasto Home, con il servizio di accessibilità. */
    private fun pressHome(): Boolean {
        if (!HomeKey.press()) return false
        val now = SystemClock.uptimeMillis()
        ownKeys.pressed(now)
        ownIntents.pressed(now)
        homeComing.value = ownIntents.pending
        // Anche le finestre che si riducono sono un'animazione da lasciar finire.
        lastLaunch = now
        return true
    }

    /** Il tasto Home è stato premuto: falso se è stata Cornice, e allora la fila va avanti. */
    fun userPressedHome(): Boolean = !ownKeys.arrived(SystemClock.uptimeMillis()).also {
        Log.i(HomeKey.TAG, if (it) "Tasto Home: Cornice" else "Tasto Home: utente")
    }

    /** Come [userPressedHome], per l'intent che il tasto manda alla Home. */
    fun userWentHome(): Boolean = !ownIntents.arrived(SystemClock.uptimeMillis()).also {
        homeComing.value = ownIntents.pending
        Log.i(HomeKey.TAG, if (it) "Home davanti: Cornice" else "Home davanti: utente")
    }

    private suspend fun awaitHome() {
        if (homeComing.value == 0) return
        val arrived = withTimeoutOrNull(HOME_KEY_MS) {
            combine(homeComing, inView, onTop) { coming, visible, top -> coming == 0 && visible && top }.first { it }
        }
        if (arrived == null) {
            homeComing.value = 0
            Log.w(HomeKey.TAG, "La Home non ha risposto: la fila parte lo stesso")
        }
    }

    private fun allShown() = workspaces.shown.filterNotNull().toSet()

    fun removeFromWorkspace(app: AppEntry) {
        letGo(listOf(app.key))
        keepWorkspaces(workspaces.close(app.key))
        waiting = waiting - app.key
        // La finestra resta aperta, ma il suo posto va alle altre. Una fila in corso lo fa da sé, alla fine.
        val frame = frame ?: return
        if (!Shell.active || launching?.isActive == true) return
        launching = viewModelScope.launch { shellTasks()?.let { tidy(frame, it) } }
    }

    fun clearWorkspace(index: Int) {
        letGo(workspaces.apps[index])
        waiting = waiting - workspaces.apps[index].toSet()
        keepWorkspaces(workspaces.clear(index))
    }

    private suspend fun shellTasks(): List<ShellTask>? = withContext(Dispatchers.IO) { Shell.tasks() }
    private suspend fun resize(id: Int, tile: Tile) = withContext(Dispatchers.IO) { Shell.resize(id, tile) }
    private suspend fun closeTask(id: Int) = withContext(Dispatchers.IO) { Shell.close(id) }

    /**
     * Mette la finestra in [tile] e guarda dove è finita. One UI sposta le finestre ridimensionate (sul tablet
     * 22 px più in basso di quelle avviate): lo scarto visto si toglie da questo e dai ridimensionamenti dopo.
     */
    private suspend fun place(id: Int, tile: Tile) {
        val before = floor
        move(id, tile)
        // Scoperto un limite nuovo, il riquadro è cambiato: la finestra non è ancora al suo posto.
        if (floor != before) resting.remove(id) else shellTasks()?.find { it.id == id }?.let { resting[id] = tile to it.bounds }
    }

    private suspend fun move(id: Int, tile: Tile) {
        repeat(2) {
            val before = shellTasks()?.find { it.id == id }?.bounds ?: return
            val asked = shift.ask(tile)
            if (!resize(id, asked)) return
            // Il nuovo posto può arrivare dopo la risposta: si aspetta che la finestra si muova.
            var actual = before
            val end = SystemClock.uptimeMillis() + PLACED_MS
            while (actual == before && SystemClock.uptimeMillis() < end) {
                delay(PLACED_STEP_MS)
                actual = shellTasks()?.find { it.id == id }?.bounds ?: return
            }
            floorOf(tile, before, actual)?.takeIf { it > floor }?.let {
                Log.i(Shell.TAG, "Le finestre non salgono sopra $it: i riquadri partono da lì")
                floor = it
            }
            val next = shift.learn(asked, tile, before, actual)
            if (next == shift) return
            Log.i(Shell.TAG, "Scarto dei ridimensionamenti: ${next.dx},${next.dy} (task $id in ${actual.left},${actual.top},${actual.right},${actual.bottom})")
            shift = next
        }
    }

    /** Blocca le misure delle finestre del workspace: tirando giù le notifiche è facile prenderne un bordo. */
    private suspend fun lockSizes(tasks: List<ShellTask>) {
        locked.retainAll(tasks.mapTo(HashSet()) { it.id })
        for (id in workspaces.shown.mapNotNull { bound[it] } - locked) {
            // Una prova sola: se Android non vuole, la finestra torna comunque a posto da sola.
            locked += id
            withContext(Dispatchers.IO) { Shell.setResizeable(id, false) }
        }
    }

    /**
     * Android può riavviare Cornice (un aggiornamento, la memoria finita) con le sue finestre ancora aperte: tornano
     * nel workspace in vista. Quelle ridotte a bolla si aspettano, finché l'utente le riapre; le app chiuse non
     * tornano. Vero se ne ha trovate.
     */
    private fun recover(tasks: List<ShellTask>, frame: Frame): Boolean {
        if (!recovering || apps.isEmpty()) return false
        val lost = tasks.filter { it.free && it.locked && it.id !in bound.values && it.id !in hidden }
        recovering = lost.any { !it.visible }
        val placed = workspaces.apps.flatten().mapTo(HashSet()) { it.substringBefore('/') }
        val candidates = apps.map { it.key }.filter { it.substringBefore('/') !in placed }
        val windows = orphans(lost, candidates, frame).take(TILES - allShown().size)
        if (windows.isEmpty()) return false
        Log.i(Shell.TAG, "Finestre ritrovate: ${windows.joinToString { it.first }}")
        bound = bound + windows
        keepWorkspaces(windows.fold(workspaces) { all, (key, _) -> all.append(key) })
        return true
    }

    /** App tolte da un workspace: una finestra nascosta non la rivedrebbe più nessuno, e si chiude. */
    private fun letGo(keys: Collection<String>) {
        val (unseen, open) = keys.mapNotNull { bound[it] }.partition(hidden::containsKey)
        bound = bound - keys.toSet()
        unlockSizes(open)
        hidden -= unseen.toSet()
        if (unseen.isNotEmpty()) viewModelScope.launch { unseen.forEach { closeTask(it) } }
    }

    /** Fuori dal workspace una finestra è dell'utente, che la ridimensiona come vuole. */
    private fun unlockSizes(ids: Collection<Int>) {
        val free = ids.filter(locked::remove)
        if (free.isNotEmpty()) viewModelScope.launch(Dispatchers.IO) { free.forEach { Shell.setResizeable(it, true) } }
    }

    /** Con Shizuku: chiude le finestre delle app [keys]. Mai quelle del workspace in vista, se non con [shownToo]. */
    private suspend fun closeApps(keys: Collection<String>, shownToo: Boolean = false) {
        if (keys.isEmpty()) return
        val keep = if (shownToo) emptySet() else allShown().mapNotNullTo(HashSet()) { bound[it] }
        val tasks = shellTasks()?.filter { it.id !in keep } ?: return
        for (id in windowsOf(keys, bound, tasks)) closeTask(id)
        bound = bound - keys.toSet()
    }

    /** Lega le app [order] ai loro task; i legami degli altri workspace restano, le loro finestre sono nascoste. */
    private fun follow(order: List<String>, tasks: List<ShellTask>): Links {
        val links = link(order, bound, tasks)
        bound = bound.filterKeys { it !in order } + links.bound
        return links
    }

    /**
     * Lascia in vista, tra le finestre dei workspace, solo quelle delle app [shown]. Le altre si nascondono e non si
     * chiudono: riaprire quattro app da capo a ogni cambio riempiva la RAM e bloccava il tablet per secondi.
     */
    private suspend fun showOnly(shown: Set<String>, tasks: List<ShellTask>) {
        val keep = shown.mapNotNullTo(HashSet()) { bound[it] }
        val others = workspaces.apps.flatten() - shown
        val leaving = windowsOf(others, bound, tasks.filter { it.free && it.id !in keep && it.id !in hidden })
        if (!exchange(keep.filter(hidden::containsKey), leaving)) closeApps(others)
    }

    /** Falso se Android non lo permette. Il conto di quelle nascoste si tiene anche se la fila viene interrotta. */
    private suspend fun exchange(show: Collection<Int>, hide: Collection<Int>): Boolean = withContext(NonCancellable) {
        if (show.isEmpty() && hide.isEmpty()) return@withContext true
        val done = withContext(Dispatchers.IO) { Shell.setHidden(show, hide) }
        if (done) {
            hidden -= show.toSet()
            hide.forEach { hidden[it] = HiddenTask(SystemClock.uptimeMillis()) }
        }
        done
    }

    /** Il workspace attuale nei suoi riquadri, che dipendono da quante app ha. */
    private fun shownTiles(frame: Frame): Pair<List<String>, List<Tile>> {
        val order = workspaces.shown.filterNotNull()
        return order to frame.below(floor).arrange(order.size)
    }

    /** Sposta le finestre aperte del workspace attuale nei loro riquadri. */
    private suspend fun tidy(frame: Frame, tasks: List<ShellTask>) {
        val (order, tiles) = shownTiles(frame)
        for ((id, tile) in moves(order, tiles, bound, tasks)) place(id, tile)
    }

    /**
     * Con Shizuku. Restano in vista solo le finestre del workspace attuale, al massimo 4: le 5 finestre libere di
     * One UI non si raggiungono (quelle nascoste non contano), e un'app che esce dal workspace pieno si chiude. Le finestre già aperte si
     * spostano prima, così la nuova trova libero il suo posto e non viene spinta di lato.
     */
    private fun launchWithShell(app: AppEntry, frame: Frame) {
        // Un'altra app scelta un attimo prima, o un workspace che si stava riaprendo, non si perdono.
        val pending = waiting - app.key
        stopLaunching()
        waiting = pending + app.key
        launching = viewModelScope.launch {
            val installed = apps.mapTo(HashSet()) { it.key }
            val tasks = shellTasks()
            if (tasks == null) {
                // Shizuku si è fermato proprio ora: come senza.
                keepWorkspaces((pending + app.key).fold(workspaces.only(installed)) { all, key -> all.open(key, FIXED_TILES) })
                openWindows(pending, tilesOf(frame), chosen = app.key)
                return@launch
            }
            recover(tasks, frame)
            relink(tasks)
            val window = bound[app.key] ?: taskFor(app.key, tasks, bound.values)?.id
            val before = workspaces.shown.filterNotNull()
            keepWorkspaces((pending + app.key).fold(workspaces.only(installed)) { all, key -> all.append(key) })
            val shown = allShown()
            // Un workspace pieno lascia fuori l'ultima app: la sua finestra si chiude.
            closeApps(before - workspaces.apps.flatten().toSet())
            minimised = false
            if (window != null) bound = bound + (app.key to window)
            showOnly(shown, tasks)
            val (order, tiles) = shownTiles(frame)
            val (starting, open) = order.zip(tiles).partition { (key, _) -> key in waiting }
            for ((id, tile) in moves(open.map { it.first }, open.map { it.second }, bound, tasks)) place(id, tile)
            if (launchInTurn(starting.sortedBy { (key, _) -> key == app.key })) settle()
        }
    }

    /**
     * Con Shizuku: scambia le finestre degli altri workspace con quelle di questo, poi avvia le app che non ne
     * hanno una, ognuna nel suo riquadro.
     */
    private fun arrangeWithShell(frame: Frame) {
        stopLaunching()
        minimised = false
        val (order, tiles) = shownTiles(frame)
        waiting = order.toSet()
        launching = viewModelScope.launch {
            val tasks = shellTasks().orEmpty()
            follow(order, tasks)
            val inPlace = tasks.filter { it.free && (it.visible || it.id in hidden) }.mapTo(HashSet()) { it.id }
            showOnly(order.toSet(), tasks)
            val (open, starting) = order.zip(tiles).partition { (key, _) -> bound[key] in inPlace }
            waiting = waiting - open.mapTo(HashSet()) { it.first }
            for ((id, tile) in moves(open.map { it.first }, open.map { it.second }, bound, tasks)) place(id, tile)
            if (launchInTurn(starting)) settle()
        }
    }

    /**
     * Avvia le app una alla volta, ognuna nel suo riquadro: la prima subito, se non c'è una finestra ancora in
     * movimento. Falso se la Home non è più in vista, e allora il resto non si apre.
     */
    private suspend fun launchInTurn(items: List<Pair<String, Tile>>): Boolean {
        for ((key, tile) in items) {
            delay(lastLaunch + WINDOW_PAUSE_MS - SystemClock.uptimeMillis())
            if (withTimeoutOrNull(OUT_OF_VIEW_MS) { inView.first { it } } == null) {
                waiting = emptySet()
                return false
            }
            waiting = waiting - key
            // Tolta dal workspace mentre era in fila.
            if (key !in workspaces.shown) continue
            val app = apps.find { it.key == key } ?: continue
            lastLaunch = SystemClock.uptimeMillis()
            Log.i(Shell.TAG, "Avvio ${app.label} in ${tile.left},${tile.top},${tile.right},${tile.bottom}")
            repository.launch(app, FreeWindows.options(tile))
        }
        waiting = emptySet()
        return true
    }

    /**
     * Segue le finestre del workspace attuale finché stanno tutte nei loro riquadri: lega ogni app al suo task
     * e raddrizza quelle che One UI ha messo altrove. Un'app che non apre nessuna finestra esce dal workspace.
     */
    private suspend fun settle() {
        val frame = frame ?: return
        val end = SystemClock.uptimeMillis() + SETTLE_MS
        var steady = 0
        var tasks: List<ShellTask>? = null
        // Android può tenere una finestra qualche pixel più in là (la barra di stato in emulatore), e un'app
        // che passa da un'attività all'altra può perdere il primo spostamento: poche prove, distanziate.
        val tries = HashMap<Int, Int>()
        val last = HashMap<Int, Long>()
        while (SystemClock.uptimeMillis() < end && steady < SETTLE_STEADY) {
            delay(SETTLE_STEP_MS)
            tasks = shellTasks() ?: return
            val (order, tiles) = shownTiles(frame)
            val links = follow(order, tasks)
            lockSizes(tasks)
            val wrong = moves(order, tiles, bound, tasks).filter { (id, _) -> (tries[id] ?: 0) < SETTLE_TRIES }
            steady = if (wrong.isEmpty() && links.closed.isEmpty()) steady + 1 else 0
            val now = SystemClock.uptimeMillis()
            for ((id, tile) in wrong) {
                if (now - (last[id] ?: 0L) < RETRY_MS) continue
                tries[id] = (tries[id] ?: 0) + 1
                last[id] = now
                place(id, tile)
            }
        }
        // Finito il tempo, chi non ha un task non si è aperto.
        tasks?.let { relink(it) }
    }

    /**
     * Lega le app del workspace in vista ai task e toglie quelle chiuse. Vero se il workspace è cambiato. Le app
     * degli altri workspace non hanno finestre: le ha chiuse Cornice, e restano dove sono.
     */
    private fun relink(tasks: List<ShellTask>): Boolean {
        val links = follow(workspaces.shown.filterNotNull(), tasks)
        // Quelle ancora in fila non hanno una finestra perché Cornice non le ha avviate.
        val closed = links.closed - waiting
        if (closed.isEmpty()) return false
        Log.i(Shell.TAG, "Finestre chiuse: ${closed.joinToString()}")
        val before = workspaces.shown
        keepWorkspaces(closed.fold(workspaces) { all, key -> all.close(key) })
        return workspaces.shown != before
    }

    /**
     * Un'app nascosta che l'utente ha aperto da fuori di Cornice: si va nel suo workspace. Se si è aperta a tutto
     * schermo, o ce n'è un'altra davanti, si mostra e basta, e non è più dei workspace.
     */
    private suspend fun showOpened(tasks: List<ShellTask>): Boolean {
        hidden.keys.retainAll(tasks.mapTo(HashSet()) { it.id })
        val now = SystemClock.uptimeMillis()
        val task = tasks.filter { hidden[it.id]?.opened(it, now) == true }.maxByOrNull { it.active } ?: return false
        Log.i(Shell.TAG, "Task ${task.id} aperto da fuori")
        exchange(show = listOf(task.id), hide = emptyList())
        val key = bound.entries.find { it.value == task.id }?.key ?: return true
        val index = workspaces.apps.indexOfFirst { key in it }
        val frame = frame
        if (task.free && inView.value && frame != null && index >= 0) {
            keepWorkspaces(workspaces.go(index))
            arrangeWithShell(frame)
        } else {
            keepWorkspaces(workspaces.close(key))
        }
        return true
    }

    /** Con Shizuku: un'app chiusa dall'utente esce dal suo workspace, e le altre si allargano nel posto lasciato. */
    private suspend fun watchWindows() {
        // Quando Shizuku arriva (o torna) le finestre aperte senza di lui vanno messe nei riquadri.
        var fresh = true
        var seen = emptyMap<Int, Tile>()
        while (true) {
            delay(WATCH_MS)
            if (!Shell.active) {
                fresh = true
                // Le chiude il servizio della shell quando si ferma.
                hidden.clear()
                continue
            }
            // One UI sta ancora cambiando la barra alle finestre: misurate ora, direbbero il limite di prima.
            if (SystemClock.uptimeMillis() - captionChanged < CAPTION_MS) continue
            // Con le finestre tolte di mezzo mancano tutte, ma non le ha chiuse l'utente.
            if (parking.parked || launching?.isActive == true) continue
            // Senza la Home in vista le finestre non si vedono, e si guardano al ritorno: restano quelle nascoste,
            // che l'utente può aprire da una notifica.
            val watching = inView.value && (recovering || workspaces.shown.any { it != null })
            if (!watching && hidden.isEmpty()) continue
            val tasks = shellTasks() ?: continue
            // Una fila partita durante la lettura ha la precedenza.
            if (launching?.isActive == true || parking.parked) continue
            if (showOpened(tasks) || !watching) continue
            val changed = frame?.let { recover(tasks, it) } == true || relink(tasks)
            if (minimised) {
                // Riaperte a mano dalla loro bolla: da qui si seguono come le altre.
                if (tasks.none { it.visible && it.id in bound.values }) continue
                minimised = false
            }
            lockSizes(tasks)
            resting.keys.retainAll(tasks.mapTo(HashSet()) { it.id })
            if (launching?.isActive == true) continue
            val frame = frame ?: continue
            val before = seen
            val everything = changed || fresh
            // Come una fila: un avvio chiesto intanto la interrompe, e non si spostano finestre in due.
            val correcting = viewModelScope.launch {
                if (everything) return@launch tidy(frame, tasks)
                val (order, tiles) = shownTiles(frame)
                for ((id, tile) in strayed(moves(order, tiles, bound, tasks), tasks, before, resting)) {
                    Log.i(Shell.TAG, "Task $id spostato a mano: torna al suo posto")
                    place(id, tile)
                }
            }
            launching = correcting
            correcting.join()
            seen = tasks.associate { it.id to it.bounds }
            fresh = false
        }
    }

    /** La Home è tornata davanti: le finestre che mancano non devono più aprirsi. */
    fun stopLaunching() {
        launching?.cancel()
        waiting = emptySet()
    }

    fun homeInView(visible: Boolean) {
        inView.value = visible
        reopenIfBack()
    }

    fun homeOnTop(top: Boolean) {
        onTop.value = top
        reopenIfBack()
    }

    /** Senza poter spostare le finestre aperte: avvia le app [keys], e per ultima [chosen], nei posti [tiles]. */
    private fun openWindows(keys: Set<String>, tiles: List<Tile>, chosen: String? = null) {
        stopLaunching()
        minimised = false
        val queue = workspaces.launches(keys, chosen).map { (key, slot) -> key to tiles.getOrElse(slot) { tiles.last() } }
        waiting = queue.mapTo(HashSet()) { it.first }
        launching = viewModelScope.launch {
            awaitHome()
            launchInTurn(queue)
        }
    }

    private fun keepWorkspaces(next: Workspaces) {
        workspaces = next
    }

    fun openDetails(app: AppEntry) = repository.openDetails(app)

    fun toggleDock(app: AppEntry) {
        dockKeys = when {
            app.key in dockKeys -> dockKeys - app.key
            dock.size >= DOCK_LIMIT -> return
            else -> dockKeys + app.key
        }
        repository.saveDock(dockKeys)
    }
}
