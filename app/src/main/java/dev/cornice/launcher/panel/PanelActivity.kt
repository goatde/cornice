package dev.cornice.launcher.panel

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.focus.FocusSettingsStore
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.tiling.FreeWindows
import dev.cornice.launcher.tiling.OverlayWindow
import dev.cornice.launcher.tiling.Shell
import dev.cornice.launcher.ui.CorniceTheme
import dev.cornice.launcher.ui.PanelScreen
import dev.cornice.launcher.ui.PanelState
import dev.cornice.launcher.ui.PanelWidgets
import dev.cornice.launcher.ui.systemColors
import dev.cornice.launcher.widgets.PANEL_HOST
import dev.cornice.launcher.widgets.WidgetController
import dev.cornice.launcher.ui.rememberBattery
import dev.cornice.launcher.ui.rememberNow
import dev.cornice.launcher.wallpaper.WallpaperPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val LOCK_CHECK_MS = 500L
private const val OVER_HIDDEN_MS = 1_500L

/**
 * Il tablet quando non ci studi. Si vede anche sopra la schermata di blocco, per questo è
 * un'Activity a parte: da qui non si raggiungono né app né file senza sbloccare.
 */
class PanelActivity : ComponentActivity() {

    private var sensorAllowed by mutableStateOf(false)
    private var unlocked by mutableStateOf(false)
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val widgets by lazy { WidgetController(this, PANEL_HOST, "panel_widgets", requestBase = 300) }

    /** Lo sblocco fatto mentre il pannello è in vista: i widget compaiono senza uscire. */
    private val onUnlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshLock()
    }
    /**
     * One UI tiene le finestre delle app sopra ogni Activity: se non si possono togliere, il pannello si disegna in una
     * finestra sopra di loro. Mai da bloccato: lì le finestre non si vedono, e basta l'Activity.
     */
    private val over by lazy {
        OverlayWindow(
            this,
            onBack = { if (widgets.pickerOpen) widgets.closePicker() else finish() },
            // Uscendo ci pensa onStop. Spegnendo lo schermo il pannello deve restare.
            onLeaving = {},
            hide = WindowInsets.Type.systemBars(),
            onTouch = PresenceService::noteTouch,
        ) { Content() }
    }
    /** Quando si è aperta la finestra sopra le app: se non prende mai il focus, un'altra app la nasconde. */
    private var overSince = 0L
    private var overHidden = false

    /** I widget sono già pronti: tornando in vista la fotocamera non deve più aspettarli. */
    private var loaded = false
    private var screensaverOn by mutableStateOf(false)
    /** Quante volte il pannello è stato aperto per il timer. */
    private var timerOpened by mutableIntStateOf(0)
    /** Aperto da solo per la pausa: quando si ricomincia a studiare si toglie, e torna quello che c'era sotto. */
    private var openedByBreak = false
    /** L'utente è uscito dal pannello, che però è ancora vivo sotto le altre app. */
    private var left = true

    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        sensorAllowed = granted
        if (granted) PresenceService.start(this)
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun startTimer(phase: Phase, minutes: Int) {
        // Senza, la fine della sessione passerebbe in silenzio.
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        FocusTimer.start(this, phase, minutes)
    }

    private fun readIntent(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_TIMER, false)) return
        timerOpened++
        if (left) openedByBreak = intent.getBooleanExtra(EXTRA_ALONE, false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        OptionsStore.restore(this)
        FocusTimer.restore(this)
        WallpaperPalette.restore(this)
        widgets.restoreState(savedInstanceState)
        widgets.cleanUp()
        // Ricreato da Android l'intent è quello vecchio: il pannello non si è appena aperto per la pausa.
        if (savedInstanceState != null) left = false
        readIntent(intent)

        lifecycleScope.launch {
            FocusTimer.state.collect {
                if (!openedByBreak || !it.running || it.phase != Phase.STUDY) return@collect
                openedByBreak = false
                // Da bloccato sotto c'è solo la schermata di blocco: meglio l'anello.
                if (!keyguard.isKeyguardLocked) finish()
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PresenceService.present.collect(::keepScreenOn)
            }
        }
        // Il blocco può scattare un attimo dopo il ritorno in vista, senza che l'Activity lo sappia:
        // i widget non devono restare visibili, quindi si ricontrolla finché il pannello si vede.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    refreshLock()
                    delay(LOCK_CHECK_MS)
                }
            }
        }

        setContent { if (!over.shown) Content() }
    }

    @Composable
    private fun Content() {
        val now by rememberNow(60_000)
        val battery by rememberBattery()
        val focus by FocusTimer.state.collectAsStateWithLifecycle()
        val today by FocusTimer.todayMinutes.collectAsStateWithLifecycle()
        val options by OptionsStore.options.collectAsStateWithLifecycle()
        val week by FocusTimer.weekMinutes.collectAsStateWithLifecycle()
        val alarms = remember { getSystemService(AlarmManager::class.java) }
        val seeds by WallpaperPalette.seeds.collectAsStateWithLifecycle()

        // Prima si chiude l'elenco dei widget; solo dopo "indietro" esce dal pannello.
        BackHandler(enabled = widgets.pickerOpen) { widgets.closePicker() }

        val timer by FocusSettingsStore.settings.collectAsStateWithLifecycle()
        val pause = focus.running && focus.phase == Phase.BREAK

        CorniceTheme(dark = true, tint = timer.breakColor.takeIf { pause }) {
            PanelScreen(
                PanelState(
                    now = now,
                    battery = battery,
                    focus = focus,
                    todayMinutes = today,
                    weekMinutes = week,
                    nextAlarm = remember(now) { alarms.nextAlarmClock?.triggerTime },
                    // Spento nelle impostazioni, il pannello non lo propone.
                    sensorAllowed = sensorAllowed || !options.presence,
                    screensaverOn = screensaverOn && options.presence,
                    timer = timer,
                    timerOpened = timerOpened,
                ),
                onEnableSensor = { requestCamera.launch(Manifest.permission.CAMERA) },
                onScreensaver = ::openScreensaverSettings,
                onExit = ::finish,
                onSkip = { FocusTimer.skip(this) },
                onExtend = { FocusTimer.extend(this) },
                onLoaded = {
                    loaded = true
                    PresenceService.panelLoaded.value = true
                },
                widgets = PanelWidgets(
                    pages = widgets.pages,
                    colors = remember(seeds) { seeds?.let(::systemColors) },
                    unlocked = unlocked,
                    pickerOpen = widgets.pickerOpen,
                    choices = widgets.choices,
                    actions = widgets.actions,
                    closePicker = widgets::closePicker,
                    unlock = ::unlock,
                    added = widgets.added,
                    addedSeen = widgets::addedSeen,
                    addTo = widgets::openPickerFor,
                    swap = widgets::swap,
                    separate = widgets::separate,
                    join = widgets::join,
                    startTimer = ::startTimer,
                    stopTimer = { FocusTimer.stop(this) },
                ),
            )
        }
    }

    /** Bloccato vuol dire anche il blocco a scorrimento: chi prende il tablet non vede i widget. */
    private fun refreshLock() {
        unlocked = !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked
        if (!unlocked) widgets.closePicker()
        goOverWindows()
    }

    private fun goOverWindows() {
        val started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || PresenceService.panelVisible
        val covered = OptionsStore.options.value.tiling && !Shell.active && FreeWindows.supported(this)
        if (over.shown && !over.seen && SystemClock.uptimeMillis() - overSince > OVER_HIDDEN_MS) overHidden = true
        if (!started || !unlocked || !covered || overHidden || isFinishing) return over.remove()
        if (over.shown || !OverlayWindow.allowed(this) || !over.show()) return
        overSince = SystemClock.uptimeMillis()
        over.keepScreenOn(PresenceService.present.value)
    }

    private fun unlock() {
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = refreshLock()
            },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        widgets.saveState(outState)
    }

    @Deprecated("Permessi e configurazione dei widget passano ancora da qui")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        widgets.onActivityResult(requestCode, resultCode)
    }

    /** Finché c'è qualcuno lo schermo resta acceso, poi torna a valere il timeout di sistema. */
    private fun keepScreenOn(present: Boolean) {
        if (present) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        over.keepScreenOn(present)
    }

    /** Da Android 14 un servizio con la fotocamera può partire solo con l'app in primo piano. */
    override fun onResume() {
        super.onResume()
        sensorAllowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        screensaverOn = isScreensaverOn()
        FocusTimer.refreshToday(this)
        refreshLock()
        if (sensorAllowed && OptionsStore.options.value.presence) PresenceService.start(this)
    }

    /** Chi tocca il pannello c'è, anche se la fotocamera non lo vede. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        PresenceService.noteTouch()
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
        left = false
        PresenceService.panelLoaded.value = loaded
        _shown.value = true
        widgets.start()
        refreshLock()
        registerReceiver(onUnlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onPause() {
        super.onPause()
        if (isFinishing) over.remove()
    }

    override fun onDestroy() {
        over.remove()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        over.remove()
        overHidden = false
        PresenceService.panelVisible = false
        _shown.value = false
        widgets.stop()
        unregisterReceiver(onUnlocked)
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        // A schermo spento i widget spariscono subito. Coperto da un'altra schermata, per esempio la
        // configurazione di un widget, si resta alla stessa pagina: al ritorno onStart ricontrolla.
        if (!screenOn) unlocked = false
        left = screenOn
        // A schermo spento il servizio resta: decide lui se continuare. Se sei uscito, basta.
        if (isFinishing || screenOn) PresenceService.stop(this)
    }

    companion object {
        private const val EXTRA_TIMER = "timer"
        private const val EXTRA_ALONE = "alone"

        /**
         * Il pannello sull'anello, anche senza il widget del timer. [alone] se si apre da solo per la pausa: dallo
         * sfondo Android lo permette quando Cornice è la Home o può stare sopra le altre app.
         */
        fun openTimer(context: Context, alone: Boolean) = context.startActivity(timerIntent(context, alone))

        fun timerIntent(context: Context, alone: Boolean): Intent = Intent(context, PanelActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_TIMER, true)
            .putExtra(EXTRA_ALONE, alone)

        private val _shown = MutableStateFlow(false)
        /** Il pannello in vista: la Home toglie di mezzo le finestre affiancate e le riapre dopo. */
        val shown: StateFlow<Boolean> = _shown.asStateFlow()
    }
}
