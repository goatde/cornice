package dev.cornice.launcher

import android.Manifest
import android.app.role.RoleManager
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
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        hideStatusBar()
        FocusTimer.restore(this)
        WallpaperPalette.restore(this)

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
            ),
        )

        setContent {
            val now by rememberNow(60_000)
            val battery by rememberBattery()
            val focus by FocusTimer.state.collectAsStateWithLifecycle()
            val today by FocusTimer.todayMinutes.collectAsStateWithLifecycle()
            val dock = remember(model.apps, model.dockKeys) { model.dock }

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
                    ),
                    actions,
                )
            }
        }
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
