package dev.cornice.launcher

import android.Manifest
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.IntentSender
import android.content.res.Configuration
import android.net.Uri
import android.os.Parcel
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.SparseIntArray
import android.view.MotionEvent
import androidx.lifecycle.lifecycleScope
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.config.Language
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.config.renameChannels
import dev.cornice.launcher.panel.PresenceService
import dev.cornice.launcher.ui.SettingsActions
import dev.cornice.launcher.ui.SettingsState
import dev.cornice.launcher.widgets.HOME_HOST
import dev.cornice.launcher.widgets.PANEL_HOST
import dev.cornice.launcher.widgets.WidgetController
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cornice.launcher.focus.FocusSettingsStore
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.panel.PanelActivity
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.tiling.FreeWindows
import dev.cornice.launcher.tiling.HandleWindow
import dev.cornice.launcher.tiling.HomeKey
import dev.cornice.launcher.tiling.OverlayWindow
import dev.cornice.launcher.tiling.Shell
import dev.cornice.launcher.ui.AppActions
import dev.cornice.launcher.ui.CorniceTheme
import dev.cornice.launcher.ui.DotMenu
import dev.cornice.launcher.ui.DrawerState
import dev.cornice.launcher.ui.HomeActions
import dev.cornice.launcher.ui.HomeScreen
import dev.cornice.launcher.ui.HomeState
import dev.cornice.launcher.ui.OverApps
import dev.cornice.launcher.ui.RailHandle
import dev.cornice.launcher.ui.RailState
import dev.cornice.launcher.ui.WallpaperActions
import dev.cornice.launcher.ui.WidgetPickerState
import dev.cornice.launcher.ui.WorkspaceActions
import dev.cornice.launcher.ui.WorkspaceState
import dev.cornice.launcher.ui.systemColors
import dev.cornice.launcher.ui.rememberBattery
import dev.cornice.launcher.ui.rememberNow
import dev.cornice.launcher.wallpaper.WallpaperPalette


/** Dopo quanto la barra richiamata rientra da sola. */
private const val RAIL_TIME = 5_000L

/** I motivi di ACTION_CLOSE_SYSTEM_DIALOGS che portano via le finestre: tasto o gesto Home, e recenti. */
private const val HOME_KEY = "homekey"
private val LEAVING = setOf(HOME_KEY, "recentapps", "fs_gesture")

class MainActivity : ComponentActivity() {

    private val model: HomeViewModel by viewModels()
    private val roles by lazy { getSystemService(RoleManager::class.java) }
    private var isDefault by mutableStateOf(true)
    /** Falso quando la finestra attiva è di un'altra app, anche se Cornice si vede dietro. */
    private var onTop by mutableStateOf(true)
    /** La barra laterale nascosta è stata richiamata con un gesto. */
    private var railOut by mutableStateOf(false)
    private var homeTop by mutableStateOf(0)
    private var wantsHandle = false
    private var inView = false
    private lateinit var handle: HandleWindow
    /** Passando dalla cronologia la Home a volte non riceve nemmeno onNewIntent. */
    private val leaving = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val reason = intent.getStringExtra("reason")
            // La Home premuta da Cornice, per cambiare workspace, non ferma la fila che la segue.
            if (reason in LEAVING && (reason != HOME_KEY || model.userPressedHome())) model.stopLaunching()
        }
    }
    private val canTile by lazy { FreeWindows.supported(this) }
    private var overApps by mutableStateOf(false)
    /** Il workspace con il menu aperto sopra le app, e dove sta il suo pallino. */
    private var dotMenu by mutableStateOf<Pair<Int, IntRect>?>(null)
    private lateinit var overlay: OverlayWindow

    private val requestRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = roles.isRoleHeld(RoleManager.ROLE_HOME)
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(model::useWallpaperFolder)
    }
    /** Il selettore di file, già aperto in Documenti/Cornice. */
    private class OpenConfig : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).putExtra(DocumentsContract.EXTRA_INITIAL_URI, ConfigFile.folderUri)
    }

    private val openConfig = registerForActivityResult(OpenConfig()) { uri ->
        if (uri != null) lifecycleScope.launch { restore(uri) }
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Lazy: leggono le preferenze, che esistono solo da onCreate in poi.
    private val home by lazy { WidgetController(this, HOME_HOST, "widgets", requestBase = 100) }
    /** Qui solo per il file di configurazione: i widget del pannello si vedono in PanelActivity. */
    private val panel by lazy { WidgetController(this, PANEL_HOST, "panel_widgets", requestBase = 200) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        hideStatusBar()
        OptionsStore.restore(this)
        FocusTimer.restore(this)
        WallpaperPalette.restore(this)
        renameChannels(this)
        if (Language.applyPending(this)) model.toggleSettings()
        home.restoreState(savedInstanceState)
        panel.restoreState(savedInstanceState)
        home.cleanUp()
        home.beforeOpen = model::closePanels
        home.beforePicker = {
            closePanels()
            makeWay()
        }
        home.onChoosing = { model.chooseWidget(home.choosing) }
        model.chooseWidget(home.choosing)
        // Qui e non al ripristino: l'Activity può essere ricreata mentre la coda della Home va avanti.
        home.onRestored = panel::continueRestore

        val actions = HomeActions(
            app = AppActions(::launch, model::toggleDock, details = {
                model.openDetails(it)
                if (overlay.shown) closePanels()
            }),
            openDrawer = {
                if (!showOverlay()) raise()
                openDrawer()
            },
            toggleDrawer = {
                if (overlay.shown && model.drawerOpen) {
                    // Chi tocca di nuovo perché non vede niente vuole l'elenco, non chiuderlo.
                    if (overlay.seen) closePanels() else overlayHidden(neverSeen = true)
                } else {
                    if (!showOverlay()) raise()
                    if (model.drawerOpen) closePanels() else openDrawer()
                }
            },
            closePanels = ::closePanels,
            showRail = { out ->
                // Come l'elenco: davanti possono esserci finestre che coprono la Home.
                if (out) showOverlay()
                railOut = out
            },
            placed = { homeTop = it },
            handle = {
                wantsHandle = it
                showHandle()
            },
            query = { model.query = it },
            startFocus = { phase, minutes ->
                askNotificationsOnce()
                FocusTimer.start(this, phase, minutes)
                if (phase == Phase.BREAK && FocusSettingsStore.settings.value.breakPanel) openPanel(PanelActivity.timerIntent(this, alone = true))
            },
            stopFocus = { FocusTimer.stop(this) },
            openPanel = { openPanel(Intent(this, PanelActivity::class.java)) },
            becomeDefault = {
                requestRole.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
            },
            widgets = home.actions,
            workspaces = WorkspaceActions(
                go = { index ->
                    if (!onTop) closePanels()
                    // Prima la Home: copre le finestre del workspace che si lascia.
                    model.goToWorkspace(index, FreeWindows.frame(this), ::raise)
                },
                menu = { index, anchor ->
                    val over = showOverlay()
                    if (over) {
                        // La barra resta: il menu è attaccato al suo pallino.
                        val rail = railOut
                        closePanels()
                        railOut = rail
                        dotMenu = index to anchor
                    } else {
                        raise()
                    }
                    over
                },
                remove = {
                    model.removeFromWorkspace(it)
                    closeEmptyMenu()
                },
                clear = {
                    model.clearWorkspace(it)
                    closeEmptyMenu()
                },
            ),
            wallpapers = WallpaperActions(
                toggle = {
                    if (!model.wallpapers.open) makeWay()
                    model.toggleWallpapers()
                    home.closePicker()
                },
                pickFolder = {
                    try {
                        pickFolder.launch(null)
                    } catch (_: ActivityNotFoundException) {
                        // Selettore di file disattivato: senza, la cartella non si sceglie.
                    }
                },
                apply = model::applyWallpaper,
                thumbnail = model::thumbnail,
            ),
            settings = SettingsActions(
                toggle = {
                    if (!model.settingsOpen) makeWay()
                    model.toggleSettings()
                    home.closePicker()
                },
                change = { OptionsStore.save(this, it) },
                themedIcons = model::useThemedIcons,
                openWallpapers = model::toggleWallpapers,
                openPanel = { openPanel(Intent(this, PanelActivity::class.java)) },
                restoreConfig = {
                    try {
                        openConfig.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                    } catch (_: ActivityNotFoundException) {
                        // Selettore di file disattivato.
                    }
                },
                allowOverApps = {
                    try {
                        startActivity(OverlayWindow.askPermission(this))
                    } catch (_: ActivityNotFoundException) {
                        // Senza quella pagina il permesso non si dà: la beta va avanti nella Home.
                    }
                },
                openAppInfo = {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    } catch (_: ActivityNotFoundException) {
                        // Senza quella pagina restano i passaggi scritti.
                    }
                },
                allowShell = Shell::requestPermission,
                openShizuku = { Shell.managerIntent(this)?.let(::startActivity) },
                allowHomeKey = {
                    try {
                        startActivity(HomeKey.openSettings())
                    } catch (_: ActivityNotFoundException) {
                        // Senza quella pagina i workspace cambiano come prima.
                    }
                },
            ),
        )

        handle = HandleWindow(this) {
            CorniceTheme { RailHandle(onOpen = { actions.showRail(true) }) }
        }
        overlay = OverlayWindow(this, onBack = ::closePanels) {
            val rail = railState()
            val widgetColors = widgetColors()
            CorniceTheme {
                OverApps(
                    drawer = drawerState(),
                    settings = settingsState(rail),
                    wallpapers = model.wallpapers,
                    widgets = WidgetPickerState(home.pickerOpen, home.choices, widgetColors),
                    menu = dotMenu?.let { (index, anchor) ->
                        model.workspaceApps[index].takeIf { it.isNotEmpty() }?.let { DotMenu(index, it, anchor) }
                    },
                    railOut = railOut,
                    rail = rail,
                    homeTop = homeTop,
                    actions = actions,
                    onClosing = overlay::letThrough,
                    // Dopo, non dentro la composizione che si sta per togliere.
                    onClosed = { window.decorView.post { if (!model.drawerOpen && !panelOpen && dotMenu == null && !railOut) overlay.remove() } },
                    onHidden = { neverSeen -> window.decorView.post { overlayHidden(neverSeen) } },
                )
            }
        }

        // Il consenso può sparire anche con la Home in vista, e un ripristino può cambiare l'opzione.
        lifecycleScope.launch {
            combine(OptionsStore.options, HomeKey.ready) { options, _ -> options }.collect {
                HomeKey.sync(this@MainActivity)
                Shell.sync(this@MainActivity, wantsShell(it))
                // Nascondere la barra lascia più posto alle finestre.
                if (canTile) model.useFrame(FreeWindows.frame(this@MainActivity))
            }
        }

        setContent {
            val rail = railState()
            val focus by FocusTimer.state.collectAsStateWithLifecycle()
            val timer by FocusSettingsStore.settings.collectAsStateWithLifecycle()
            val today by FocusTimer.todayMinutes.collectAsStateWithLifecycle()
            val dock = remember(model.apps, model.dockKeys) { model.dock }
            val widgetColors = widgetColors()

            // La barra richiamata rientra da sola, se non si sta usando niente di quello che apre.
            val busy = model.drawerOpen || panelOpen || dotMenu != null
            LaunchedEffect(railOut, busy, model.workspaces.current) {
                if (railOut && !busy) {
                    delay(RAIL_TIME)
                    railOut = false
                }
            }

            // Una Home non si chiude: "indietro" serve solo a richiudere i pannelli.
            BackHandler { closePanels() }

            CorniceTheme {
                HomeScreen(
                    HomeState(
                        now = rail.now,
                        battery = rail.battery,
                        dock = dock,
                        drawer = drawerState(),
                        overApps = overlay.shown,
                        focus = focus,
                        todayMinutes = today,
                        timer = timer,
                        isDefaultLauncher = isDefault,
                        wallpapers = model.wallpapers,
                        settings = settingsState(rail),
                        railOut = railOut,
                        onTop = onTop,
                        workspaces = rail.workspaces,
                        widgets = home.widgets,
                        picker = WidgetPickerState(home.pickerOpen, home.choices, widgetColors),
                    ),
                    actions,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        inView = true
        showHandle()
        home.start()
        model.homeInView(true)
        // Lasciate aperte per andare a dare un permesso o a scegliere un file.
        if (panelOpen && windowsStay()) showOverlay()
        @Suppress("DEPRECATION") // Deprecato per chi lo manda, non per chi lo riceve.
        registerReceiver(leaving, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        super.onStop()
        // Schermo spento, blocco o app a tutto schermo: la linguetta non deve restare sopra.
        inView = false
        showHandle()
        home.stop()
        unregisterReceiver(leaving)
        model.homeInView(false)
        // La Home non si vede più: schermo spento, blocco o un'app a tutto schermo.
        if (overlay.shown) {
            if (!panelOpen) closePanels()
            overlay.remove()
        }
        // Ogni volta che si lascia la Home: il file è sempre quello dell'ultima sistemazione.
        // A metà di un ripristino no: cancellerebbe dal file i widget che mancano ancora.
        if (!home.busy && !panel.busy) model.saveConfig(home.saved(), panel.saved())
    }

    override fun onDestroy() {
        overlay.remove()
        handle.show(false)
        super.onDestroy()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        model.homeTouched()
        return super.dispatchTouchEvent(event)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        onTop = isTopResumedActivity
        model.homeOnTop(isTopResumedActivity)
    }

    @Composable
    private fun railState(): RailState {
        val now by rememberNow(60_000)
        val battery by rememberBattery()
        val options by OptionsStore.options.collectAsStateWithLifecycle()
        val workspaces = if (canTile && options.tiling) {
            remember(model.apps, model.workspaces, model.canSwitch) {
                WorkspaceState(model.workspaces.current, model.workspaceApps, model.canSwitch)
            }
        } else {
            null
        }
        return RailState(now, battery, options, workspaces)
    }

    @Composable
    private fun widgetColors(): SparseIntArray? {
        val seeds by WallpaperPalette.seeds.collectAsStateWithLifecycle()
        return remember(seeds) { seeds?.let(::systemColors) }
    }

    /** Un pannello della Home che si vede ora. Un widget che aspetta il permesso invece ha il selettore già chiuso. */
    private val panelOpen get() = model.settingsOpen || model.wallpapers.open || home.pickerOpen

    @Composable
    private fun settingsState(rail: RailState): SettingsState {
        val history by FocusTimer.history.collectAsStateWithLifecycle()
        val homeKey by HomeKey.ready.collectAsStateWithLifecycle()
        val shell by Shell.state.collectAsStateWithLifecycle()
        return SettingsState(
            open = model.settingsOpen,
            options = rail.options,
            study = history,
            themedIcons = model.wallpapers.themedIcons,
            battery = rail.battery,
            sensorNote = remember(model.settingsOpen) { PresenceService.lastStop(this) },
            message = model.wallpapers.configMessage,
            canTile = canTile,
            overApps = overApps,
            homeKey = homeKey,
            shell = shell,
        )
    }

    private val tiling get() = canTile && OptionsStore.options.value.tiling

    private fun wantsShell(options: dev.cornice.launcher.config.Options) = canTile && options.tiling && options.shizukuWindows

    private fun launch(app: AppEntry) {
        railOut = false
        if (tiling && !alwaysFull(app)) model.launchTiled(app, FreeWindows.frame(this)) else model.launch(app)
    }

    /**
     * Da qui passano i widget quando si toccano: senza riquadro Android aprirebbe l'app a tutto schermo. La schermata
     * resta quella chiesta dal widget, come una mail. I tasti che non aprono niente (play, aggiorna) vanno dritti.
     */
    override fun startIntentSender(
        intent: IntentSender,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?,
    ) {
        val app = if (tiling && opensScreen(intent)) intent.creatorPackage?.let(model::appOf) else null
        if (app == null || alwaysFull(app)) {
            return super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, options)
        }
        model.launchTiled(app, FreeWindows.frame(this)) { place ->
            val all = Bundle(options ?: Bundle.EMPTY).apply { putAll(place) }
            try {
                super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, all)
            } catch (_: IntentSender.SendIntentException) {
                // Il widget l'ha annullata nel frattempo.
            }
        }
    }

    /** Un IntentSender non dice cosa fa, ma il PendingIntent da cui viene sì: sono lo stesso oggetto di sistema. */
    private fun opensScreen(sender: IntentSender): Boolean {
        val parcel = Parcel.obtain()
        return try {
            sender.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            PendingIntent.readPendingIntentOrNullFromParcel(parcel)?.isActivity == true
        } finally {
            parcel.recycle()
        }
    }

    /** Da Android 16 tutto quello che è dell'app Home si apre a tutto schermo: il timer non occupa un posto. */
    private fun alwaysFull(app: AppEntry) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && app.component.packageName == packageName

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (canTile) model.useFrame(FreeWindows.frame(this))
    }

    /**
     * Pannello, impostazioni e sfondi si aprono senza le finestre del workspace davanti: con Shizuku si chiudono,
     * con il servizio di accessibilità si riducono, e tornano quando si torna alla Home. Falso se non si può.
     */
    private fun hideWindows(panel: Boolean, then: () -> Unit = {}): Boolean {
        if (!tiling) {
            then()
            return true
        }
        // L'elenco sopra le app si chiuderebbe da solo al tasto Home, portandosi dietro il pannello appena aperto.
        if (overlay.shown) {
            closePanels()
            overlay.remove()
        }
        return model.hideWindows(panel, then)
    }

    /** Se le finestre del workspace non si possono togliere di mezzo: né Shizuku né il servizio di accessibilità. */
    private fun windowsStay() = tiling && !Shell.active && !HomeKey.ready.value

    /** Prima di aprire impostazioni, sfondi o scelta dei widget: si tolgono le finestre, o i pannelli si aprono sopra di loro. */
    private fun makeWay() {
        if (windowsStay() && showOverlay()) return closePanels()
        if (!hideWindows(panel = false)) raise()
    }

    private fun openPanel(intent: Intent) {
        val open = { startActivity(intent) }
        if (!hideWindows(panel = true, then = open)) open()
    }

    /** Con le finestre affiancate la barra si tocca anche da dietro: i pannelli si aprirebbero coperti. */
    private fun raise() {
        if (!tiling) return
        // Un pannello rimasto aperto dietro le finestre non conta: il tasto lo deve mostrare, non chiudere.
        if (!onTop) closePanels()
        model.stopLaunching()
        FreeWindows.raiseHome(this)
    }

    /**
     * Sempre, con la beta accesa: Cornice non sa se davanti ci sono finestre di altre app. Su One UI
     * restano sopra anche quando l'attività attiva è la Home.
     */
    private fun showOverlay(): Boolean {
        overApps = OverlayWindow.allowed(this)
        return tiling && overApps && overlay.show()
    }

    private fun showHandle() = handle.show(wantsHandle && inView && OverlayWindow.allowed(this))

    /** Un'app ha nascosto gli overlay: l'elenco passa alla Home, come senza permesso. */
    private fun overlayHidden(neverSeen: Boolean) {
        if (!overlay.shown) return
        overlay.remove()
        if (neverSeen && (model.drawerOpen || panelOpen || railOut)) {
            model.stopLaunching()
            FreeWindows.raiseHome(this)
        } else {
            closePanels()
        }
    }

    private fun openDrawer() {
        dotMenu = null
        home.closePicker()
        model.openDrawer()
    }

    private fun drawerState() = DrawerState(model.drawerOpen, model.apps, model.dockKeys, model.query)

    /** Un menu senza più voci si chiude da solo, ma resterebbe in attesa di nuove app. */
    private fun closeEmptyMenu() {
        dotMenu?.let { (index, _) -> if (model.workspaceApps[index].isEmpty()) dotMenu = null }
    }

    private fun closePanels() {
        dotMenu = null
        railOut = false
        model.closePanels()
        home.closePicker()
    }

    private suspend fun restore(uri: Uri) {
        val config = ConfigFile.read(this, uri) ?: return model.configUnreadable()
        model.applyConfig(config)
        // Prima la Home, poi il pannello: un permesso o una configurazione alla volta.
        panel.prepareRestore(config.panelWidgets)
        home.prepareRestore(config.widgets)
        home.continueRestore()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        home.saveState(outState)
        panel.saveState(outState)
    }

    @Deprecated("Permessi e configurazione dei widget passano ancora da qui")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        home.onActivityResult(requestCode, resultCode) || panel.onActivityResult(requestCode, resultCode)
    }

    override fun onResume() {
        super.onResume()
        if (canTile) model.useFrame(FreeWindows.frame(this))
        isDefault = roles.isRoleHeld(RoleManager.ROLE_HOME)
        overApps = OverlayWindow.allowed(this)
        FocusTimer.refreshToday(this)
        HomeKey.sync(this)
        // Shizuku avviato o installato mentre Cornice era dietro.
        Shell.sync(this, wantsShell(OptionsStore.options.value))
    }

    /** Il tasto Home premuto quando siamo già nella Home. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (FreeWindows.isRaise(intent) || !model.userWentHome()) return
        model.stopLaunching()
        closePanels()
    }

    private fun hideStatusBar() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun askNotificationsOnce() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
