package dev.cornice.launcher.tiling

import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.panel.PanelActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tra l'avvio di una finestra e il successivo: One UI può disegnare fuori posto quelle avviate durante
 * l'animazione di un'altra. È una pausa perché nessun segnale dice quando finisce:
 * onTopResumedActivityChanged scatta circa 100 ms dopo l'avvio, l'animazione (in emulatore) dura molto di più.
 */
private const val WINDOW_PAUSE_MS = 700L

/** Quanto la fila aspetta la Home, se sparisce a metà: dallo sfondo Android può bloccare gli avvii. */
private const val OUT_OF_VIEW_MS = 3_000L

/** Con Shizuku: ogni quanto Cornice guarda quali finestre sono ancora aperte. */
private const val WATCH_MS = 1_000L
/** Dopo un avvio, quanto si seguono le finestre per rimetterle a posto (One UI le sposta di 13 px). */
private const val SETTLE_MS = 5_000L
private const val SETTLE_STEP_MS = 250L
/** Quante letture di fila con tutte le finestre a posto prima di smettere: l'animazione può spostarle ancora. */
private const val SETTLE_STEADY = 3
/** Quante volte, al massimo, si rimette a posto la stessa finestra dopo un avvio, e a che distanza. */
private const val SETTLE_TRIES = 4
private const val RETRY_MS = 1_000L

/** Dopo quanto, senza più Shizuku né accessibilità, resta un workspace solo. */
private const val SWITCH_LOST_MS = 2_000L

/** Entro quanto un tocco, o il ritorno in vista, spiega perché la Home è attiva. */
private const val OWN_TOUCH_MS = 1_000L
/** Tra un'app e l'altra la Home può essere attiva per un attimo. */
private const val EMPTIED_MS = 700L

/** Quello che i workspace chiedono alla Home. */
interface WorkspaceHost {
    val apps: List<AppEntry>
    /** Impostazioni, sfondi o scelta dei widget aperti: le finestre li coprirebbero. */
    val panelOpen: Boolean
    fun launch(app: AppEntry, options: Bundle)
}

/** I workspace e le loro finestre: quale app sta dove, cosa si avvia, cosa si nasconde e quando torna. */
class WorkspaceController(context: Context, private val scope: CoroutineScope, private val host: WorkspaceHost) {

    private val placer = WindowPlacer(context, scope)
    private val presses = HomePresses()
    /** Le finestre ancora da avviare: una fila sola, vince l'ultima richiesta. */
    private var launching: Job? = null
    /** Le app che la fila deve ancora avviare. */
    private var waiting = emptySet<String>()
    /** Le app in fila che un widget apre su una sua schermata, invece che da capo. */
    private val openers = HashMap<String, (Bundle) -> Unit>()
    private var lastLaunch = 0L
    private val inView = MutableStateFlow(false)
    private val onTop = MutableStateFlow(false)
    /** Con Shizuku: il task di ogni app dei workspace, legato dopo l'avvio. */
    private var bound = emptyMap<String, Int>()
    /** Le finestre degli altri workspace, vive ma nascoste. */
    private val hidden = HashMap<Int, HiddenTask>()
    /** Cornice è appena partita, o ci sono ancora sue finestre di prima ridotte a bolla. */
    private var recovering = true
    /** L'ultima area dei riquadri arrivata dalla Home: serve quando un'app si chiude da sola. */
    private var frame: Frame? = null
    /** Le finestre tolte di mezzo per un pannello di Cornice. */
    private var parking = Parking()
    /** Le finestre ridotte per un pannello e non riaperte: finché restano giù non si rimettono a posto. */
    private var minimised = false
    /** L'ultimo tocco sulla Home, e da quando si vede. */
    private var touched = 0L
    private var viewedSince = 0L
    private var emptied: Job? = null
    private val canTile = FreeWindows.supported(context)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    var workspaces by mutableStateOf(Workspaces())
        private set

    /**
     * Se si può passare da un workspace all'altro: servono Shizuku o il servizio di accessibilità. Senza, le finestre
     * di quello che si lascia resterebbero davanti.
     */
    var canSwitch by mutableStateOf(false)
        private set

    init {
        if (canTile) placer.start()
        scope.launch {
            combine(Shell.state, HomeKey.ready, OptionsStore.options) { _, ready, _ -> Shell.active || ready }.collectLatest {
                // Android a volte ferma il servizio per un attimo: gli altri workspace non si perdono per questo.
                if (!it) delay(SWITCH_LOST_MS)
                canSwitch = it
                if (it) return@collectLatest
                workspaces = workspaces.single()
                bound = bound.filterKeys { key -> key in allShown() }
            }
        }
        scope.launch { watchWindows() }
        PanelActivity.shown.onEach(::panelShown).launchIn(scope)
    }

    fun stop() = placer.stop()

    /**
     * Avvia solo l'app scelta, nel suo posto. Se porta a un altro workspace, tornano davanti anche le altre. Con
     * [opener] non parte dalla sua icona ma da lì, con le opzioni del riquadro.
     */
    fun launchTiled(app: AppEntry, frame: Frame, opener: ((Bundle) -> Unit)? = null) {
        useFrame(frame)
        if (opener != null) openers[app.key] = opener else openers -= app.key
        val closed = parking.closed
        parking = Parking()
        if (closed) {
            // Le altre app del workspace le aveva chiuse Cornice: tornano insieme a quella scelta.
            val kept = workspaces.only(host.apps.mapTo(HashSet()) { it.key })
            workspaces = if (Shell.active) kept.append(app.key) else kept.open(app.key, FIXED_TILES)
            if (Shell.active) arrangeWithShell(frame) else openWindows(allShown(), tilesOf(frame), chosen = app.key)
            return
        }
        if (Shell.active) {
            launchWithShell(app, frame)
            return
        }
        workspaces = workspaces.only(host.apps.mapTo(HashSet()) { it.key }).open(app.key, FIXED_TILES)
        // Parte solo l'app scelta, più quelle che un tocco sul pallino non ha ancora avviato.
        openWindows(waiting, tilesOf(frame), chosen = app.key)
    }

    /** I posti fissi, sotto l'altezza dove Android lascia salire le finestre. */
    private fun tilesOf(frame: Frame): List<Tile> {
        val area = placer.reachable(frame)
        val count = allShown().size
        // Con Shizuku fermato a workspace pieno le app sono quattro, e i posti fissi solo tre.
        return if (count > FIXED_TILES) area.arrange(count) else area.fixed
    }

    /**
     * Va al workspace [index]. Con Shizuku le finestre degli altri si nascondono e tornano le sue. Senza, Cornice non
     * sa quali app l'utente ha chiuso: cambiando non ne avvia nessuna, e tornano davanti solo toccando il pallino
     * del workspace già in vista. Le finestre che si lasciano le riduce il servizio di accessibilità; se non c'è, o
     * restando nello stesso workspace, si usa [raise].
     */
    fun goToWorkspace(index: Int, frame: Frame, raise: () -> Unit) {
        useFrame(frame)
        parking = Parking()
        if (Shell.active) {
            workspaces = workspaces.go(index)
            arrangeWithShell(frame)
            return
        }
        val changing = index != workspaces.current
        val pressed = changing && pressHome()
        if (!pressed) raise()
        workspaces = workspaces.go(index)
        if (changing) stopLaunching() else openWindows(allShown(), tilesOf(frame))
    }

    /** L'area dei riquadri della Home, a ogni ritorno e rotazione. */
    fun useFrame(next: Frame) {
        if (next == frame) return
        if (next.area != frame?.area) placer.forgetFloor()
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
        launching = scope.launch {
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
            launching = scope.launch { hideShown() }
        }
    }

    /**
     * Riapre le finestre tolte di mezzo, se l'utente è tornato alla Home. Quelle solo ridotte può averle già chiuse
     * l'utente: con Shizuku si guarda quali ci sono ancora, senza restano ridotte e tornano toccando il pallino.
     */
    fun reopenIfBack() {
        val home = HomeView(
            front = inView.value && onTop.value,
            screenReady = power.isInteractive && !keyguard.isKeyguardLocked,
            panelShown = PanelActivity.shown.value,
            homePanels = host.panelOpen,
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
        launching = scope.launch {
            shellTasks()?.let(::relink)
            arrangeWithShell(frame)
        }
    }

    private fun pressHome(): Boolean {
        if (!presses.press()) return false
        // Anche le finestre che si riducono sono un'animazione da lasciar finire.
        lastLaunch = SystemClock.uptimeMillis()
        return true
    }

    /** Il tasto Home è stato premuto: falso se è stata Cornice, e allora la fila va avanti. */
    fun userPressedHome() = presses.byUser()

    /** Come [userPressedHome], per l'intent che il tasto manda alla Home. */
    fun userWentHome() = presses.homeByUser()

    private suspend fun awaitHome() = presses.awaitHome(combine(inView, onTop) { visible, top -> visible && top })

    private fun allShown() = workspaces.shown.filterNotNull().toSet()

    fun removeFromWorkspace(app: AppEntry) {
        letGo(listOf(app.key))
        workspaces = workspaces.close(app.key)
        waiting = waiting - app.key
        // La finestra resta aperta, ma il suo posto va alle altre. Una fila in corso lo fa da sé, alla fine.
        val frame = frame ?: return
        if (!Shell.active || launching?.isActive == true) return
        launching = scope.launch { shellTasks()?.let { tidy(frame, it) } }
    }

    fun clearWorkspace(index: Int) {
        letGo(workspaces.apps[index])
        waiting = waiting - workspaces.apps[index].toSet()
        workspaces = workspaces.clear(index)
    }

    private suspend fun closeTask(id: Int) = withContext(Dispatchers.IO) { Shell.close(id) }

    /** Le finestre del workspace in vista non si ridimensionano trascinandole. */
    private suspend fun lockSizes(tasks: List<ShellTask>) = placer.lock(workspaces.shown.mapNotNull { bound[it] }, tasks)

    /**
     * Android può riavviare Cornice (un aggiornamento, la memoria finita) con le sue finestre ancora aperte: tornano
     * nel workspace in vista. Quelle ridotte a bolla si aspettano, finché l'utente le riapre; le app chiuse non
     * tornano. Vero se ne ha trovate.
     */
    private fun recover(tasks: List<ShellTask>, frame: Frame): Boolean {
        if (!recovering || host.apps.isEmpty()) return false
        val lost = tasks.filter { it.free && it.locked && it.id !in bound.values && it.id !in hidden }
        recovering = lost.any { !it.visible }
        val placed = workspaces.apps.flatten().mapTo(HashSet()) { it.substringBefore('/') }
        val candidates = host.apps.map { it.key }.filter { it.substringBefore('/') !in placed }
        val windows = orphans(lost, candidates, frame).take(TILES - allShown().size)
        if (windows.isEmpty()) return false
        Log.i(Shell.TAG, "Finestre ritrovate: ${windows.joinToString { it.first }}")
        bound = bound + windows
        workspaces = windows.fold(workspaces) { all, (key, _) -> all.append(key) }
        return true
    }

    /** App tolte da un workspace: una finestra nascosta non la rivedrebbe più nessuno, e si chiude. */
    private fun letGo(keys: Collection<String>) {
        val (unseen, open) = keys.mapNotNull { bound[it] }.partition(hidden::containsKey)
        bound = bound - keys.toSet()
        placer.unlock(open)
        hidden -= unseen.toSet()
        if (unseen.isNotEmpty()) scope.launch { unseen.forEach { closeTask(it) } }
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
        return order to placer.reachable(frame).arrange(order.size)
    }

    /** Sposta le finestre aperte del workspace attuale nei loro riquadri. */
    private suspend fun tidy(frame: Frame, tasks: List<ShellTask>) {
        val (order, tiles) = shownTiles(frame)
        for ((id, tile) in moves(order, tiles, bound, tasks)) placer.place(id, tile)
    }

    /**
     * Con Shizuku. Restano in vista solo le finestre del workspace attuale, al massimo 4: le 5 finestre libere di
     * One UI non si raggiungono (quelle nascoste non contano), e un'app che esce dal workspace pieno si chiude. Le finestre già aperte si
     * spostano prima, così la nuova trova libero il suo posto e non viene spinta di lato.
     */
    private fun launchWithShell(app: AppEntry, frame: Frame) {
        // Un'altra app scelta un attimo prima, o un workspace che si stava riaprendo, non si perdono.
        val pending = waiting - app.key
        stopQueue()
        waiting = pending + app.key
        launching = scope.launch {
            val installed = host.apps.mapTo(HashSet()) { it.key }
            val tasks = shellTasks()
            if (tasks == null) {
                // Shizuku si è fermato proprio ora: come senza.
                workspaces = (pending + app.key).fold(workspaces.only(installed)) { all, key -> all.open(key, FIXED_TILES) }
                openWindows(pending, tilesOf(frame), chosen = app.key)
                return@launch
            }
            recover(tasks, frame)
            relink(tasks)
            val window = bound[app.key] ?: taskFor(app.key, tasks, bound.values)?.id
            val before = workspaces.shown.filterNotNull()
            workspaces = (pending + app.key).fold(workspaces.only(installed)) { all, key -> all.append(key) }
            val shown = allShown()
            // Un workspace pieno lascia fuori l'ultima app: la sua finestra si chiude.
            closeApps(before - workspaces.apps.flatten().toSet())
            minimised = false
            if (window != null) bound = bound + (app.key to window)
            showOnly(shown, tasks)
            val (order, tiles) = shownTiles(frame)
            val (starting, open) = order.zip(tiles).partition { (key, _) -> key in waiting }
            for ((id, tile) in moves(open.map { it.first }, open.map { it.second }, bound, tasks)) placer.place(id, tile)
            if (launchInTurn(starting.sortedBy { (key, _) -> key == app.key })) settle()
        }
    }

    /**
     * Con Shizuku: scambia le finestre degli altri workspace con quelle di questo, poi avvia le app che non ne
     * hanno una, ognuna nel suo riquadro.
     */
    private fun arrangeWithShell(frame: Frame) {
        stopQueue()
        minimised = false
        waiting = allShown()
        launching = scope.launch {
            val tasks = shellTasks()
            // Il controllo di ogni secondo può non aver ancora visto un'app chiusa subito prima di cambiare.
            tasks?.let(::loseHidden)
            tasks?.let(::forgetClosed)
            val (order, tiles) = shownTiles(frame)
            waiting = order.toSet()
            arrange(order, tiles, tasks.orEmpty())
        }
    }

    private suspend fun arrange(order: List<String>, tiles: List<Tile>, tasks: List<ShellTask>) {
        follow(order, tasks)
        val inPlace = tasks.filter { it.free && (it.visible || it.id in hidden) }.mapTo(HashSet()) { it.id }
        showOnly(order.toSet(), tasks)
        val (open, starting) = order.zip(tiles).partition { (key, _) -> bound[key] in inPlace }
        waiting = waiting - open.mapTo(HashSet()) { it.first }
        for ((id, tile) in moves(open.map { it.first }, open.map { it.second }, bound, tasks)) placer.place(id, tile)
        if (launchInTurn(starting)) settle()
    }

    /** Toglie dai workspace, anche da quello appena lasciato, le app chiuse dall'utente. */
    private fun forgetClosed(tasks: List<ShellTask>) {
        val closed = closedByUser(bound, hidden.keys, tasks)
        if (closed.isEmpty()) return
        Log.i(Shell.TAG, "Chiuse prima di cambiare: ${closed.joinToString()}")
        bound = bound - closed
        workspaces = closed.fold(workspaces) { all, key -> all.close(key) }
    }

    /**
     * Finestre nascoste che non ci sono più: le ha chiuse Android, e la loro app riparte tornando nel workspace. Se
     * però sono sparite appena nascoste, le stava chiudendo l'utente.
     */
    private fun loseHidden(tasks: List<ShellTask>) {
        val lost = hidden - tasks.mapTo(HashSet()) { it.id }
        if (lost.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val keys = bound.filterValues(lost::containsKey)
        val closed = keys.filterValues { lost.getValue(it).wasClosing(now) }.keys
        hidden -= lost.keys
        bound = bound - keys.keys
        if (closed.isEmpty()) return
        Log.i(Shell.TAG, "Chiuse mentre si cambiava: ${closed.joinToString()}")
        workspaces = closed.fold(workspaces) { all, key -> all.close(key) }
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
            val app = host.apps.find { it.key == key } ?: continue
            lastLaunch = SystemClock.uptimeMillis()
            Log.i(Shell.TAG, "Avvio ${app.label} in ${tile.left},${tile.top},${tile.right},${tile.bottom}")
            val options = FreeWindows.options(tile)
            openers.remove(key)?.invoke(options) ?: host.launch(app, options)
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
                placer.place(id, tile)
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
        workspaces = closed.fold(workspaces) { all, key -> all.close(key) }
        return workspaces.shown != before
    }

    /**
     * Un'app nascosta che l'utente ha aperto da fuori di Cornice: si va nel suo workspace. Se si è aperta a tutto
     * schermo, o ce n'è un'altra davanti, si mostra e basta, e non è più dei workspace.
     */
    private suspend fun showOpened(tasks: List<ShellTask>): Boolean {
        loseHidden(tasks)
        val now = SystemClock.uptimeMillis()
        val task = tasks.filter { hidden[it.id]?.opened(it, now) == true }.maxByOrNull { it.active } ?: return false
        Log.i(Shell.TAG, "Task ${task.id} aperto da fuori")
        exchange(show = listOf(task.id), hide = emptyList())
        val key = bound.entries.find { it.value == task.id }?.key ?: return true
        val index = workspaces.apps.indexOfFirst { key in it }
        val frame = frame
        if (task.free && inView.value && frame != null && index >= 0) {
            workspaces = workspaces.go(index)
            arrangeWithShell(frame)
        } else {
            workspaces = workspaces.close(key)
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
                // Le chiude il servizio della shell quando si ferma: non l'utente.
                bound = bound.filterValues { it !in hidden }
                hidden.clear()
                continue
            }
            if (placer.captionChanging) continue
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
            placer.forget(tasks)
            if (launching?.isActive == true) continue
            val frame = frame ?: continue
            val before = seen
            val everything = changed || fresh
            // Come una fila: un avvio chiesto intanto la interrompe, e non si spostano finestre in due.
            val correcting = scope.launch {
                if (everything) return@launch tidy(frame, tasks)
                val (order, tiles) = shownTiles(frame)
                for ((id, tile) in placer.movedByUser(moves(order, tiles, bound, tasks), tasks, before)) {
                    Log.i(Shell.TAG, "Task $id spostato a mano: torna al suo posto")
                    placer.place(id, tile)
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
        stopQueue()
        openers.clear()
    }

    private fun stopQueue() {
        launching?.cancel()
        waiting = emptySet()
    }

    fun homeInView(visible: Boolean) {
        if (visible && !inView.value) viewedSince = SystemClock.uptimeMillis()
        inView.value = visible
        reopenIfBack()
    }

    fun homeOnTop(top: Boolean) {
        onTop.value = top
        reopenIfBack()
        emptied?.cancel()
        if (top && !canSwitch) emptied = scope.launch { forgetIfEmptied() }
    }

    fun homeTouched() {
        touched = SystemClock.uptimeMillis()
    }

    /**
     * Senza Shizuku nessuno dice a Cornice che una finestra è stata chiusa. Ma se la Home, già in vista, torna attiva
     * da sola, senza che la si tocchi, davanti non è rimasto niente: i posti si liberano, e la prossima app non va
     * nell'angolo come se le altre ci fossero ancora.
     */
    private suspend fun forgetIfEmptied() {
        val now = SystemClock.uptimeMillis()
        if (now - touched < OWN_TOUCH_MS || now - viewedSince < OWN_TOUCH_MS || !inView.value) return
        delay(EMPTIED_MS)
        if (canSwitch || parking.parked || launching?.isActive == true || allShown().isEmpty()) return
        Log.i(Shell.TAG, "Nessuna finestra davanti: posti liberati")
        workspaces = workspaces.clear(workspaces.current)
    }

    /** Senza poter spostare le finestre aperte: avvia le app [keys], e per ultima [chosen], nei posti [tiles]. */
    private fun openWindows(keys: Set<String>, tiles: List<Tile>, chosen: String? = null) {
        stopQueue()
        minimised = false
        val queue = workspaces.launches(keys, chosen).map { (key, slot) -> key to tiles.getOrElse(slot) { tiles.last() } }
        waiting = queue.mapTo(HashSet()) { it.first }
        launching = scope.launch {
            awaitHome()
            launchInTurn(queue)
        }
    }
}
