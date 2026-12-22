package dev.cornice.launcher.panel

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.camera2.CaptureRequest
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import androidx.core.content.edit
import dev.cornice.launcher.R
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.config.textLocale
import dev.cornice.launcher.ui.show
import dev.cornice.launcher.ui.showDate
import dev.cornice.launcher.ui.toLocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.lifecycleScope
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val TAG = "Presence"
const val PRESENCE_CHANNEL = "presence"
private const val NOTIFICATION_ID = 2
private const val FRAME_INTERVAL_MS = 700L
/** A schermo spento si guarda più di rado, per scaldare e consumare meno. */
private const val DARK_INTERVAL_MS = 1_200L
/** Senza fotogrammi per questo tempo, la fotocamera si riapre. */
private const val STALL_MS = 15_000L
/** Ogni quanto si controlla se la presenza è scaduta. */
private const val EXPIRE_MS = 5_000L
private const val WAKE_MS = 3_000L
private const val HIDDEN_GRACE_MS = 5_000L
/** Oltre questo tempo la fotocamera parte anche se i widget non sono pronti. */
private const val LOADING_MS = 10_000L

/** Perché il sensore si è fermato. Si salva [code]; fino alla 0.6.0 si salvava [old], che resta nel log. */
enum class StopReason(val code: String, val old: String, @param:StringRes val label: Int) {
    HIDDEN("hidden", "pannello non più in vista", R.string.stop_hidden),
    BATTERY_TIME("battery_time", "tempo a batteria finito", R.string.stop_battery_time),
    SCREEN_OFF("screen_off", "schermo spento a batteria", R.string.stop_screen_off),
    NO_CAMERA("no_camera", "fotocamera non disponibile", R.string.stop_no_camera);

    companion object {
        /** Null se non c'è niente di salvato, o niente di noto. */
        fun of(saved: String?): StopReason? = entries.find { it.code == saved || it.old == saved }
    }
}

/**
 * Guarda dalla fotocamera frontale mentre il pannello è aperto. I fotogrammi restano in memoria
 * il tempo dell'analisi e l'app non ha il permesso di rete.
 *
 * A schermo acceso la fotocamera sta quasi sempre chiusa: dopo un volto o un tocco si riapre solo poco
 * prima che lo schermo si spenga (vedi [restUntil]). Se vede soltanto movimento resta aperta, in cerca
 * di un volto.
 *
 * In carica continua anche a schermo spento, così può riaccenderlo. A batteria lo fa per i minuti
 * scelti nelle impostazioni, poi si ferma e lo schermo si riaccende con il tasto.
 */
class PresenceService : LifecycleService() {

    private lateinit var power: PowerManager
    private lateinit var cpuLock: PowerManager.WakeLock
    private lateinit var worker: ExecutorService
    private lateinit var faces: FaceDetector
    private var cameraProvider: ProcessCameraProvider? = null

    private val motion = MotionDetector()
    /** Solo cambi di stato, mai immagini: il log deve dire se è stato un volto o un movimento. */
    private val tracker = PresenceTracker(startedAt = SystemClock.elapsedRealtime()) {
        Log.i(TAG, "$it, luce ${motion.brightness}")
    }
    @Volatile private var lastFrame = 0L
    private var running = false
    /** La fotocamera serve adesso. Si legge e si cambia solo dal thread principale. */
    private var watching = false
    /** Il segno certo su cui è stata decisa l'ultima pausa. Si usa solo dal worker. */
    private var planned = 0L
    private val main = Handler(Looper.getMainLooper())

    /** Riacceso lo schermo, se il pannello non torna in vista la fotocamera si ferma. */
    private val leaveIfHidden = Runnable { if (!panelVisible) quit(StopReason.HIDDEN) }

    private val batteryLimit = Runnable { if (!power.isInteractive && !isPluggedIn()) quit(StopReason.BATTERY_TIME) }

    /** Il sistema o un'altra app può togliere la fotocamera senza avvisare: allora si riapre. */
    private val watchdog = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (watching && now - lastFrame > STALL_MS) {
                Log.w(TAG, "Nessun fotogramma: riapro la fotocamera")
                lastFrame = now
                worker.execute { _present.value = tracker.check(now) }
                cameraProvider?.unbindAll()
                bindCamera()
            }
            main.postDelayed(this, STALL_MS)
        }
    }

    /** Finita la pausa: un tocco arrivato nel frattempo la allunga. */
    private val lookAgain = Runnable { worker.execute(::plan) }

    /** A fotocamera chiusa nessun fotogramma fa scadere la presenza: ci pensa questo. */
    private val expire = object : Runnable {
        override fun run() {
            worker.execute {
                tracker.onTouch(lastTouch)
                _present.value = tracker.check(SystemClock.elapsedRealtime())
            }
            main.postDelayed(this, EXPIRE_MS)
        }
    }

    /** Decide se guardare o riposare. Gira nel worker, come tutto quello che tocca [tracker]. */
    private fun plan() {
        tracker.onTouch(lastTouch)
        val timeout = Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0).toLong()
        planned = tracker.sureAt
        val until = restUntil(planned, timeout)
        // Il servizio può essersi chiuso mentre il worker decideva.
        main.post {
            when {
                !running -> Unit
                power.isInteractive && until > SystemClock.elapsedRealtime() -> rest(until)
                else -> watch()
            }
        }
    }

    private fun watch() {
        main.removeCallbacks(lookAgain)
        if (watching) return
        Log.i(TAG, "Fotocamera aperta")
        watching = true
        lastFrame = SystemClock.elapsedRealtime()
        bindCamera()
    }

    private fun rest(until: Long) {
        val pause = until - SystemClock.elapsedRealtime()
        main.removeCallbacks(lookAgain)
        main.postDelayed(lookAgain, pause)
        if (!watching) return
        Log.i(TAG, "Fotocamera chiusa per ${pause / 1000} s")
        watching = false
        cameraProvider?.unbindAll()
    }

    private fun quit(reason: StopReason) {
        noteStop(this, reason)
        stopSelf()
    }

    /** Schermo spento: in carica si continua, a batteria solo per il tempo concesso. */
    private fun watchInTheDark() {
        main.removeCallbacks(batteryLimit)
        val minutes = OptionsStore.options.value.batteryMinutes
        when {
            isPluggedIn() -> holdCpu()
            minutes == 0 -> quit(StopReason.SCREEN_OFF)
            else -> {
                holdCpu()
                main.postDelayed(batteryLimit, minutes * 60_000L)
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // Un'accensione di pochi secondi, per una notifica, non deve fermare il sensore.
                    main.removeCallbacks(leaveIfHidden)
                    watch()
                    watchInTheDark()
                }
                Intent.ACTION_POWER_DISCONNECTED -> if (!power.isInteractive) watchInTheDark()
                Intent.ACTION_SCREEN_ON -> {
                    releaseCpu()
                    main.removeCallbacks(batteryLimit)
                    main.removeCallbacks(leaveIfHidden)
                    main.postDelayed(leaveIfHidden, HIDDEN_GRACE_MS)
                    worker.execute {
                        motion.reset()
                        tracker.onScreenOn(SystemClock.elapsedRealtime())
                        plan()
                    }
                }
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun holdCpu() {
        if (!cpuLock.isHeld) cpuLock.acquire()
    }

    private fun releaseCpu() {
        if (cpuLock.isHeld) cpuLock.release()
    }

    override fun onCreate() {
        super.onCreate()
        power = getSystemService(PowerManager::class.java)
        cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cornice:watch")
        // Scarta in silenzio i risultati che arrivano dopo la chiusura del servizio.
        worker = ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy(),
        )
        faces = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.12f)
                .build(),
        )

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(PRESENCE_CHANNEL, getString(R.string.presence_sensor), NotificationManager.IMPORTANCE_MIN),
        )
        try {
            startForeground(
                NOTIFICATION_ID,
                Notification.Builder(this, PRESENCE_CHANNEL)
                    .setSmallIcon(R.drawable.ic_eye)
                    .setContentTitle(getString(R.string.sensor_running))
                    .setContentText(getString(R.string.sensor_running_detail))
                    .build(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            )
        } catch (e: Exception) {
            // Android rifiuta la fotocamera a un'app che non è in primo piano.
            Log.w(TAG, "Servizio non avviato: ${e.javaClass.simpleName}")
            stopSelf()
            return
        }
        running = true

        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
        )
        _present.value = true
        main.postDelayed(expire, EXPIRE_MS)
        // Il servizio parte subito perché Android lo concede solo con il pannello in vista. Fotocamera e
        // riconoscimento aspettano i widget: nei primi secondi chi ha aperto il pannello c'è di sicuro.
        lifecycleScope.launch {
            withTimeoutOrNull(LOADING_MS) { panelLoaded.first { it } }
            worker.execute(::plan)
            main.postDelayed(watchdog, STALL_MS)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                // Mentre si apriva è arrivato un tocco: non serve più.
                if (!watching) return@addListener
                val analysis = ImageAnalysis.Builder()
                    .also { builder ->
                        slowest(provider)?.let {
                            Camera2Interop.Extender(builder)
                                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it)
                        }
                    }
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(640, 480),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                                ),
                            )
                            .build(),
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                worker.execute { motion.reset() }
                analysis.setAnalyzer(worker, ::analyze)
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (e: Exception) {
                Log.w(TAG, "Fotocamera non disponibile: ${e.javaClass.simpleName}")
                quit(StopReason.NO_CAMERA)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Si guarda un fotogramma ogni 700 ms: gli altri scaldano e basta. Il minimo basso serve al buio. */
    private fun slowest(provider: ProcessCameraProvider): Range<Int>? =
        provider.getCameraInfo(CameraSelector.DEFAULT_FRONT_CAMERA).supportedFrameRateRanges
            .minWithOrNull(compareBy({ it.upper }, { it.lower }))

    @OptIn(ExperimentalGetImage::class)
    private fun analyze(frame: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val image = frame.image
        // Al buio un primo volto si conferma subito, così il risveglio resta sotto i 3 secondi.
        val interval = if (power.isInteractive || tracker.faceToConfirm) FRAME_INTERVAL_MS else DARK_INTERVAL_MS
        if (image == null || now - lastFrame < interval) {
            frame.close()
            return
        }
        lastFrame = now

        val luma = frame.planes[0]
        val moved = motion.onFrame(luma.buffer, luma.rowStride, frame.width, frame.height)

        faces.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
            .addOnCompleteListener(worker) { task ->
                val face = task.isSuccessful && task.result.isNotEmpty()
                frame.close()
                tracker.onTouch(lastTouch)
                val result = tracker.onFrame(now, face, moved, power.isInteractive)
                _present.value = result.present
                if (result.wake) wakeScreen()
                // Un segno certo appena arrivato: per un po' non serve guardare.
                if (power.isInteractive && tracker.sureAt > planned) plan()
            }
    }

    /**
     * Due strade, perché nessuna è garantita. Aprire il pannello, che ha turnScreenOn nel manifest,
     * dallo sfondo è permesso solo all'app Home. Il wake lock funziona anche senza, ma un produttore
     * o un Android futuro può pretendere TURN_SCREEN_ON, che si concede solo a mano (vedi docs/FAQ.md).
     */
    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        startActivity(Intent(this, PanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "cornice:wake",
        ).acquire(WAKE_MS)
    }

    /** Attaccato alla corrente, anche se la protezione batteria ha fermato la carica. */
    private fun isPluggedIn(): Boolean =
        (registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    /** Se Android chiude il processo, il servizio non riparte da solo senza pannello. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (!running) {
            faces.close()
            worker.shutdown()
            super.onDestroy()
            return
        }
        running = false
        watching = false
        unregisterReceiver(screenReceiver)
        cameraProvider?.unbindAll()
        releaseCpu()
        faces.close()
        worker.shutdown()
        _present.value = false
        super.onDestroy()
    }

    companion object {
        /** Lo aggiorna [PanelActivity]: la fotocamera serve solo a pannello aperto. */
        @Volatile
        var panelVisible = false

        /** Vero quando il pannello ha finito di caricare i widget. */
        val panelLoaded = MutableStateFlow(false)

        /** Ultimo tocco sul pannello. Lo legge il worker al fotogramma dopo, senza svegliarlo apposta. */
        @Volatile
        private var lastTouch = 0L

        fun noteTouch() {
            lastTouch = SystemClock.elapsedRealtime()
        }

        private val _present = MutableStateFlow(false)
        val present: StateFlow<Boolean> = _present.asStateFlow()

        private fun prefs(context: Context) = context.getSharedPreferences("presence", Context.MODE_PRIVATE)

        /** Resta scritto anche a processo chiuso: si legge nelle impostazioni. */
        private fun noteStop(context: Context, reason: StopReason) {
            Log.i(TAG, "Fermo: ${reason.old}")
            prefs(context).edit {
                putString("stop", reason.code)
                putLong("stopAt", System.currentTimeMillis())
            }
        }

        fun lastStop(context: Context): String? = StopReason.of(prefs(context).getString("stop", null))?.let {
            val locale = context.resources.textLocale()
            val at = prefs(context).getLong("stopAt", 0).toLocalTime()
            context.getString(
                R.string.stop_at, context.getString(it.label), "${at.showDate("dMMM", locale)} ${at.show("HH:mm", locale)}",
            )
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, PresenceService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PresenceService::class.java))
        }
    }
}
