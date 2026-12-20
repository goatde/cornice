package dev.cornice.launcher

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.lifecycleScope
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.panel.PresenceService
import dev.cornice.launcher.ui.SettingsActions
import dev.cornice.launcher.ui.SettingsState
import dev.cornice.launcher.widgets.HOME_HOST
import dev.cornice.launcher.widgets.PANEL_HOST
import dev.cornice.launcher.widgets.WidgetController
import kotlinx.coroutines.launch
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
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
import dev.cornice.launcher.ui.systemColors
import dev.cornice.launcher.ui.rememberBattery
import dev.cornice.launcher.ui.rememberNow
import dev.cornice.launcher.wallpaper.WallpaperPalette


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
        home.restoreState(savedInstanceState)
        panel.restoreState(savedInstanceState)
        home.cleanUp()
        home.beforeOpen = model::closePanels
        // Qui e non al ripristino: l'Activity può essere ricreata mentre la coda della Home va avanti.
        home.onRestored = panel::continueRestore

        val actions = HomeActions(
            app = AppActions(model::launch, model::toggleDock, model::openDetails),
            openDrawer = model::openDrawer,
            closePanels = ::closePanels,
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
            widgets = home.actions,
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
            ),
            settings = SettingsActions(
                toggle = {
                    home.closePicker()
                    model.toggleSettings()
                },
                change = { OptionsStore.save(this, it) },
                themedIcons = model::useThemedIcons,
                openWallpapers = model::toggleWallpapers,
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
            val history by FocusTimer.history.collectAsStateWithLifecycle()
            val options by OptionsStore.options.collectAsStateWithLifecycle()
            val dock = remember(model.apps, model.dockKeys) { model.dock }
            val seeds by WallpaperPalette.seeds.collectAsStateWithLifecycle()

            // Una Home non si chiude: "indietro" serve solo a richiudere i pannelli.
            BackHandler { closePanels() }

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
                        settings = SettingsState(
                            open = model.settingsOpen,
                            options = options,
                            study = history,
                            themedIcons = model.wallpapers.themedIcons,
                            battery = battery,
                            sensorNote = remember(model.settingsOpen) { PresenceService.lastStop(this) },
                            message = model.wallpapers.configMessage,
                        ),
                        widgets = home.widgets,
                        widgetColors = seeds?.let(::systemColors),
                        widgetPickerOpen = home.pickerOpen,
                        widgetChoices = home.choices,
                    ),
                    actions,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        home.start()
    }

    override fun onStop() {
        super.onStop()
        home.stop()
        // Ogni volta che si lascia la Home: il file è sempre quello dell'ultima sistemazione.
        // A metà di un ripristino no: cancellerebbe dal file i widget che mancano ancora.
        if (!home.busy && !panel.busy) model.saveConfig(home.saved(), panel.saved())
    }

    private fun closePanels() {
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
        isDefault = roles.isRoleHeld(RoleManager.ROLE_HOME)
        FocusTimer.refreshToday(this)
    }

    /** Il tasto Home premuto quando siamo già nella Home. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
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
