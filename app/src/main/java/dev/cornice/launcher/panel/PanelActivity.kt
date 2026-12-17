package dev.cornice.launcher.panel

import android.Manifest
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.ui.CorniceTheme
import dev.cornice.launcher.ui.PanelScreen
import dev.cornice.launcher.ui.PanelState
import dev.cornice.launcher.ui.rememberBattery
import dev.cornice.launcher.ui.rememberNow
import dev.cornice.launcher.wallpaper.WallpaperPalette
import kotlinx.coroutines.launch

/**
 * Il tablet quando non ci studi. Si vede anche sopra la schermata di blocco, per questo è
 * un'Activity a parte: da qui non si raggiungono né app né file senza sbloccare.
 */
class PanelActivity : ComponentActivity() {

    private var sensorAllowed by mutableStateOf(false)
    private var screensaverOn by mutableStateOf(false)

    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        sensorAllowed = granted
        if (granted) PresenceService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        FocusTimer.restore(this)
        WallpaperPalette.restore(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PresenceService.present.collect(::keepScreenOn)
            }
        }

        setContent {
            val now by rememberNow(60_000)
            val battery by rememberBattery()
            val focus by FocusTimer.state.collectAsStateWithLifecycle()
            val today by FocusTimer.todayMinutes.collectAsStateWithLifecycle()
            val alarms = remember { getSystemService(AlarmManager::class.java) }

            CorniceTheme(dark = true) {
                PanelScreen(
                    PanelState(
                        now = now,
                        battery = battery,
                        focus = focus,
                        todayMinutes = today,
                        nextAlarm = remember(now) { alarms.nextAlarmClock?.triggerTime },
                        sensorAllowed = sensorAllowed,
                        screensaverOn = screensaverOn,
                    ),
                    onEnableSensor = { requestCamera.launch(Manifest.permission.CAMERA) },
                    onScreensaver = ::openScreensaverSettings,
                    onExit = ::finish,
                )
            }
        }
    }

    /** Finché c'è qualcuno lo schermo resta acceso, poi torna a valere il timeout di sistema. */
    private fun keepScreenOn(present: Boolean) {
        if (present) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Da Android 14 un servizio con la fotocamera può partire solo con l'app in primo piano. */
    override fun onResume() {
        super.onResume()
        sensorAllowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        screensaverOn = isScreensaverOn()
        if (sensorAllowed) PresenceService.start(this)
    }

    private fun openScreensaverSettings() {
        try {
            startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        }
    }

    /**
     * In carica il salvaschermo parte al posto dello spegnimento, copre il pannello e ferma il sensore.
     * La chiave non è documentata: se un giorno non si leggesse più, l'avviso sparisce e basta.
     */
    private fun isScreensaverOn(): Boolean =
        runCatching { Settings.Secure.getInt(contentResolver, "screensaver_enabled", 0) == 1 }.getOrDefault(false)

    override fun onStart() {
        super.onStart()
        PresenceService.panelVisible = true
    }

    override fun onStop() {
        super.onStop()
        PresenceService.panelVisible = false
        // A schermo spento il servizio resta: decide lui se continuare. Se sei uscito, basta.
        if (isFinishing || getSystemService(PowerManager::class.java).isInteractive) PresenceService.stop(this)
    }
}
