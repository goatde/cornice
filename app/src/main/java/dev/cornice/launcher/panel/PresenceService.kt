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
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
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
import dev.cornice.launcher.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val TAG = "Presence"
private const val CHANNEL = "presence"
private const val NOTIFICATION_ID = 2
private const val FRAME_INTERVAL_MS = 700L
private const val WAKE_MS = 3_000L
private const val HIDDEN_GRACE_MS = 5_000L

/**
 * Guarda dalla fotocamera frontale mentre il pannello è aperto. I fotogrammi restano in memoria
 * il tempo dell'analisi e l'app non ha il permesso di rete.
 *
 * In carica continua anche a schermo spento, così può riaccenderlo. A batteria si ferma con lo
 * schermo: si riaccende con il tasto.
 */
class PresenceService : LifecycleService() {

    private lateinit var power: PowerManager
    private lateinit var cpuLock: PowerManager.WakeLock
    private lateinit var worker: ExecutorService
    private lateinit var faces: FaceDetector
    private var cameraProvider: ProcessCameraProvider? = null

    private val motion = MotionDetector()
    private val tracker = PresenceTracker(startedAt = SystemClock.elapsedRealtime())
    private var lastFrame = 0L
    private var running = false
    private val main = Handler(Looper.getMainLooper())

    /** Riacceso lo schermo, se il pannello non torna in vista la fotocamera si ferma. */
    private val leaveIfHidden = Runnable { if (!panelVisible) stopSelf() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> if (isPluggedIn()) holdCpu() else stopSelf()
                Intent.ACTION_POWER_DISCONNECTED -> if (!power.isInteractive) stopSelf()
                Intent.ACTION_SCREEN_ON -> {
                    releaseCpu()
                    main.removeCallbacks(leaveIfHidden)
                    main.postDelayed(leaveIfHidden, HIDDEN_GRACE_MS)
                    worker.execute { tracker.onScreenOn(SystemClock.elapsedRealtime()) }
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
            NotificationChannel(CHANNEL, "Sensore di presenza", NotificationManager.IMPORTANCE_MIN),
        )
        try {
            startForeground(
                NOTIFICATION_ID,
                Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_eye)
                    .setContentTitle("Pannello attivo")
                    .setContentText("La fotocamera controlla se c'è qualcuno davanti")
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
        bindCamera()
    }

    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val analysis = ImageAnalysis.Builder()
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
                analysis.setAnalyzer(worker, ::analyze)
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (e: Exception) {
                Log.w(TAG, "Fotocamera non disponibile: ${e.javaClass.simpleName}")
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyze(frame: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val image = frame.image
        if (image == null || now - lastFrame < FRAME_INTERVAL_MS) {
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
                val result = tracker.onFrame(now, face, moved, power.isInteractive)
                _present.value = result.present
                if (result.wake) wakeScreen()
            }
    }

    /**
     * Due strade, perché nessuna è garantita. Aprire il pannello, che ha turnScreenOn nel manifest,
     * dallo sfondo è permesso solo all'app Home. Il wake lock funziona anche senza, ma un produttore
     * o un Android futuro può pretendere TURN_SCREEN_ON, che si concede solo a mano (vedi README).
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
        main.removeCallbacks(leaveIfHidden)
        if (!running) {
            faces.close()
            worker.shutdown()
            super.onDestroy()
            return
        }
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
        private val _present = MutableStateFlow(false)
        val present: StateFlow<Boolean> = _present.asStateFlow()

        fun start(context: Context) {
            context.startForegroundService(Intent(context, PresenceService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PresenceService::class.java))
        }
    }
}
