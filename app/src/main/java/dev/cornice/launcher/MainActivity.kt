package dev.cornice.launcher

import android.Manifest
import android.app.ActivityOptions
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import androidx.lifecycle.lifecycleScope
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.widgets.Cells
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.panel.PanelActivity
import dev.cornice.launcher.ui.AppActions
import dev.cornice.launcher.ui.CorniceTheme
import dev.cornice.launcher.ui.HomeActions
import dev.cornice.launcher.ui.HomeScreen
import dev.cornice.launcher.ui.HomeState
import dev.cornice.launcher.ui.WallpaperActions
import dev.cornice.launcher.ui.WidgetActions
import dev.cornice.launcher.ui.WidgetChoice
import dev.cornice.launcher.ui.systemColors
import dev.cornice.launcher.widgets.CorniceWidgetHost
import dev.cornice.launcher.widgets.WidgetView
import dev.cornice.launcher.ui.rememberBattery
import dev.cornice.launcher.ui.rememberNow
import dev.cornice.launcher.wallpaper.WallpaperPalette

private const val PENDING_WIDGET = "pendingWidget"
private const val CONFIGURE_WIDGET = 11
private const val RECONFIGURE_WIDGET = 12

class MainActivity : ComponentActivity() {

    private val model: HomeViewModel by viewModels()
    private val roles by lazy { getSystemService(RoleManager::class.java) }
    private var isDefault by mutableStateOf(true)

    private val requestRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = roles.isRoleHeld(RoleManager.ROLE_HOME)
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(model::useWallpaperFolder)
    }
    private val widgetHost by lazy { CorniceWidgetHost(applicationContext) }
    private val widgetManager by lazy { AppWidgetManager.getInstance(this) }

    /** Il widget in attesa del permesso o della configurazione: sopravvive alla rotazione. */
    private var pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID

    private val bindWidget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) configureOrPlace(pendingWidget) else discard(pendingWidget)
    }
    /** Il selettore di file, già aperto in Documenti/Cornice. */
    private class OpenConfig : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).putExtra(DocumentsContract.EXTRA_INITIAL_URI, ConfigFile.folderUri)
    }

    private val openConfig = registerForActivityResult(OpenConfig()) { uri ->
        if (uri != null) lifecycleScope.launch { restore(uri) }
    }

    /** I widget da ricreare dopo un ripristino, uno alla volta: alcuni chiedono permesso o account. */
    private val restoreQueue = ArrayDeque<Pair<AppWidgetProviderInfo, Cells?>>()
    private var pendingCells: Cells? = null

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        hideStatusBar()
        FocusTimer.restore(this)
        WallpaperPalette.restore(this)
        pendingWidget = savedInstanceState?.getInt(PENDING_WIDGET, pendingWidget) ?: pendingWidget
        cleanUpWidgets()

        val actions = HomeActions(
            app = AppActions(model::launch, model::toggleDock, model::openDetails),
            openDrawer = model::openDrawer,
            closePanels = model::closePanels,
            query = { model.query = it },
            startFocus = { phase, minutes ->
                askNotificationsOnce()
                FocusTimer.start(this, phase, minutes)
            },
            stopFocus = { FocusTimer.stop(this) },
            openPanel = { startActivity(Intent(this, PanelActivity::class.java)) },
            becomeDefault = {
                requestRole.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
            },
            widgets = WidgetActions(
                openPicker = model::openWidgetPicker,
                add = ::addWidget,
                remove = { discard(it.id) },
                move = model::moveWidget,
                info = widgetManager::getAppWidgetInfo,
                reconfigure = { startConfigure(it.id, reconfigure = true) },
                view = { widget ->
                    widgetManager.getAppWidgetInfo(widget.id)?.let { info ->
                        widgetHost.createView(this, widget.id, info) as? WidgetView
                    }
                },
                preview = { choice ->
                    choice.info.loadPreviewImage(this, 0) ?: choice.info.loadIcon(this, 0)
                },
            ),
            wallpapers = WallpaperActions(
                toggle = model::toggleWallpapers,
                pickFolder = {
                    try {
                        pickFolder.launch(null)
                    } catch (_: ActivityNotFoundException) {
                        // Selettore di file disattivato: senza, la cartella non si sceglie.
                    }
                },
                apply = model::applyWallpaper,
                thumbnail = model::thumbnail,
                themedIcons = model::useThemedIcons,
                restoreConfig = {
                    try {
                        openConfig.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                    } catch (_: ActivityNotFoundException) {
                        // Selettore di file disattivato.
                    }
                },
            ),
        )

        setContent {
            val now by rememberNow(60_000)
            val battery by rememberBattery()
            val focus by FocusTimer.state.collectAsStateWithLifecycle()
            val today by FocusTimer.todayMinutes.collectAsStateWithLifecycle()
            val dock = remember(model.apps, model.dockKeys) { model.dock }
            val seeds by WallpaperPalette.seeds.collectAsStateWithLifecycle()

            // Una Home non si chiude: "indietro" serve solo a richiudere i pannelli.
            BackHandler { model.closePanels() }

            CorniceTheme {
                HomeScreen(
                    HomeState(
                        now = now,
                        battery = battery,
                        apps = model.apps,
                        dock = dock,
                        dockKeys = model.dockKeys,
                        drawerOpen = model.drawerOpen,
                        query = model.query,
                        focus = focus,
                        todayMinutes = today,
                        isDefaultLauncher = isDefault,
                        wallpapers = model.wallpapers,
                        widgets = model.widgets,
                        widgetColors = seeds?.let(::systemColors),
                        widgetPickerOpen = model.widgetPickerOpen,
                        widgetChoices = model.widgetChoices,
                    ),
                    actions,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        widgetHost.startListening()
    }

    override fun onStop() {
        super.onStop()
        widgetHost.stopListening()
        // Ogni volta che si lascia la Home: il file è sempre quello dell'ultima sistemazione.
        model.saveConfig { id -> widgetManager.getAppWidgetInfo(id)?.provider?.flattenToString() }
    }

    private suspend fun restore(uri: Uri) {
        val config = ConfigFile.read(this, uri) ?: return model.configUnreadable()
        model.applyConfig(config)
        val installed = widgetManager.getInstalledProvidersForProfile(Process.myUserHandle())
            .associateBy { it.provider.flattenToString() }
        // Quelli già nella Home non si duplicano; quelli di app non installate si saltano.
        val present = model.widgets.mapNotNull { widgetManager.getAppWidgetInfo(it.id)?.provider?.flattenToString() }
            .toMutableList()
        restoreQueue.clear()
        config.widgets.forEach { saved ->
            if (!present.remove(saved.provider)) {
                val info = installed[saved.provider] ?: return@forEach
                // In una Home che ha già dei widget i posti salvati potrebbero essere occupati.
                restoreQueue.addLast(info to saved.cells.takeIf { model.widgets.isEmpty() })
            }
        }
        nextRestore()
    }

    private fun nextRestore() {
        if (pendingWidget != AppWidgetManager.INVALID_APPWIDGET_ID) return
        val (info, cells) = restoreQueue.removeFirstOrNull() ?: return
        addWidget(info, cells)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(PENDING_WIDGET, pendingWidget)
    }

    private fun addWidget(choice: WidgetChoice) = addWidget(choice.info, null)

    private fun addWidget(info: AppWidgetProviderInfo, cells: Cells?) {
        model.closePanels()
        val id = widgetHost.allocateAppWidgetId()
        pendingWidget = id
        pendingCells = cells
        if (widgetManager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            configureOrPlace(id)
        } else {
            // La prima volta per ogni app Android chiede il permesso.
            bindWidget.launch(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile),
            )
        }
    }

    private fun configureOrPlace(id: Int) {
        val info = widgetManager.getAppWidgetInfo(id) ?: return discard(id)
        // Anche quando la dichiarano facoltativa: Gmail senza la scelta dell'account resta vuoto.
        if (info.configure != null) startConfigure(id, reconfigure = false) else place(id)
    }

    private fun startConfigure(id: Int, reconfigure: Boolean) {
        if (!reconfigure) pendingWidget = id
        try {
            widgetHost.startAppWidgetConfigureActivityForResult(
                this, id, 0, if (reconfigure) RECONFIGURE_WIDGET else CONFIGURE_WIDGET, launchFromHome(),
            )
        } catch (_: Exception) {
            // Schermata di configurazione assente o non avviabile: il widget va bene anche così.
            if (!reconfigure) place(id)
        }
    }

    /**
     * La schermata di configurazione la avvia Android per conto nostro. Senza questo permesso
     * esplicito One UI la blocca come avvio dallo sfondo e restituisce subito "annullato".
     */
    private fun launchFromHome(): Bundle {
        val mode = if (Build.VERSION.SDK_INT >= 36) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else {
            @Suppress("DEPRECATION")
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    }

    @Deprecated("La configurazione dei widget passa ancora da qui")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != CONFIGURE_WIDGET) return
        if (resultCode == RESULT_OK) place(pendingWidget) else discard(pendingWidget)
    }

    private fun place(id: Int) {
        pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID
        model.placeWidget(id, pendingCells)
        nextRestore()
    }

    private fun discard(id: Int) {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val wasPending = id == pendingWidget
        if (wasPending) pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID
        model.forgetWidget(id)
        widgetHost.deleteAppWidgetId(id)
        // Un widget annullato durante il ripristino non ferma gli altri.
        if (wasPending) nextRestore()
    }

    /** Toglie i widget di app disinstallate e gli id rimasti a metà di un'aggiunta annullata. */
    private fun cleanUpWidgets() {
        val placed = model.widgets.map { it.id }.toSet()
        model.widgets.filter { widgetManager.getAppWidgetInfo(it.id) == null }.forEach { discard(it.id) }
        widgetHost.appWidgetIds.filter { it !in placed && it != pendingWidget }.forEach(widgetHost::deleteAppWidgetId)
    }

    override fun onResume() {
        super.onResume()
        isDefault = roles.isRoleHeld(RoleManager.ROLE_HOME)
        FocusTimer.refreshToday(this)
    }

    /** Il tasto Home premuto quando siamo già nella Home. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        model.closePanels()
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
