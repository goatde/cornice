package dev.cornice.launcher.panel

import java.nio.ByteBuffer
import kotlin.math.abs

/** Secondi senza nessuno davanti prima di lasciar spegnere lo schermo. */
const val GRACE_MS = 30_000L

/** Il solo movimento, senza mai un volto, vale al massimo questo tempo: una tenda non si stanca. */
const val MOTION_ONLY_MS = 10 * 60_000L

/** Fotogrammi di fila con un volto perché conti: un falso volto dura un fotogramma solo. */
private const val FACE_FRAMES = 2
/** Il movimento conta se è in almeno 3 degli ultimi 5 fotogrammi. */
private const val MOTION_FRAMES = 3
private const val MOTION_WINDOW = 5
/** Oltre questo vuoto, per esempio a fotocamera riaperta, i fotogrammi non sono più di fila. */
private const val FRAME_GAP_MS = 3_000L
/** Un'accensione entro questo tempo dal risveglio è la nostra, non del tasto. */
private const val OWN_WAKE_MS = 5_000L
private const val LOG_GAP_MS = 60_000L

/** Quanto prima dello spegnimento si guarda se c'è ancora qualcuno. */
const val LOOK_MS = 60_000L
/** Una pausa più corta non vale la fatica di chiudere e riaprire la fotocamera. */
private const val MIN_REST_MS = 20_000L

/**
 * Fino a quando la fotocamera può restare chiusa dopo un segno certo, dato lo spegnimento automatico
 * scelto in Android. Se è troppo corto per una pausa torna [sureAt] stesso: si guarda sempre.
 */
fun restUntil(sureAt: Long, screenTimeoutMs: Long): Long {
    val rest = screenTimeoutMs - LOOK_MS
    return if (rest < MIN_REST_MS) sureAt else sureAt + rest
}

/**
 * Decide se c'è qualcuno davanti al tablet.
 *
 * A schermo acceso basta un volto oppure del movimento (chi scrive guarda in basso e il volto
 * non si vede). A schermo spento serve un volto, altrimenti ogni ombra riaccenderebbe il pannello.
 * Un fotogramma da solo non conta mai: con la stanza al buio ne bastava uno ogni paio di minuti
 * per non far spegnere più lo schermo.
 *
 * Non è protetto dai thread: si usa solo dal worker del servizio.
 */
class PresenceTracker(
    private val graceMs: Long = GRACE_MS,
    private val motionOnlyMs: Long = MOTION_ONLY_MS,
    startedAt: Long,
    private val log: (String) -> Unit = {},
) {
    private enum class Sign(val label: String) {
        START("accensione"), FACE("volto"), MOTION("movimento"), TOUCH("tocco")
    }

    private var lastSeen = startedAt
    /** L'ultimo segno certo: volto, tocco o tasto. Il movimento da solo non lo è. */
    var sureAt = startedAt
        private set
    /** Fin quando il movimento può bastare da solo. Lo rinnovano volto, tocco e tasto. */
    private var motionUntil = startedAt + motionOnlyMs
    private var lastFrame = startedAt
    private var lastTouch = startedAt
    private var wokeAt: Long? = null

    private var faceStreak = 0
    private val moves = ArrayDeque<Boolean>()

    private var present = true
    private var since = startedAt
    private var sign = Sign.START
    private var loggedSign = Sign.START
    private var loggedAt = startedAt
    private var motionExpired = false
    private var frames = 0
    private var faceFrames = 0
    private var motionFrames = 0

    /** Un volto visto una volta sola: conviene guardare di nuovo presto. */
    val faceToConfirm get() = faceStreak in 1 until FACE_FRAMES

    data class Result(val present: Boolean, val wake: Boolean)

    fun onFrame(now: Long, face: Boolean, motion: Boolean, screenOn: Boolean): Result {
        if (now - lastFrame > FRAME_GAP_MS) forgetFrames()
        lastFrame = now
        frames++
        if (face) faceFrames++
        if (motion) motionFrames++

        faceStreak = if (face) faceStreak + 1 else 0
        if (screenOn) {
            moves.addLast(motion)
            if (moves.size > MOTION_WINDOW) moves.removeFirst()
        } else {
            moves.clear()
        }
        val seen = faceStreak >= FACE_FRAMES
        val moving = motion && moves.count { it } >= MOTION_FRAMES

        if (seen && !screenOn) {
            // Da qui il movimento non basta finché un volto o un tocco non conferma il risveglio.
            log("Risveglio: volto in $FACE_FRAMES fotogrammi")
            wokeAt = now
            forgetFrames()
            motionUntil = now
            motionExpired = false
            renew(now, Sign.FACE)
            return Result(present = true, wake = true)
        }
        when {
            seen -> confirm(now, Sign.FACE)
            moving && now < motionUntil -> renew(now, Sign.MOTION)
            moving && !motionExpired -> {
                motionExpired = true
                log("Il solo movimento non conta più: serve un volto o un tocco")
            }
        }
        return Result(present = check(now), wake = false)
    }

    /** Vale anche senza fotogrammi nuovi: a fotocamera ferma la presenza deve scadere lo stesso. */
    fun check(now: Long): Boolean {
        if (present && now - lastSeen >= graceMs) {
            log("Assente dopo ${(now - since) / 1000} s, ultimo segno: ${sign.label}${tally()}")
            present = false
            since = now
        }
        return present
    }

    /** Lo schermo è stato riacceso: il conto riparte da capo. */
    fun onScreenOn(now: Long) {
        val ours = wokeAt?.let { now - it < OWN_WAKE_MS } ?: false
        wokeAt = null
        if (ours) {
            renew(now, Sign.FACE)
        } else {
            forgetFrames()
            confirm(now, Sign.START)
        }
    }

    /** Si può ripetere con lo stesso istante: conta una volta sola. */
    fun onTouch(at: Long) {
        if (at <= lastTouch) return
        lastTouch = at
        confirm(at, Sign.TOUCH)
    }

    /** Un segno che viene di sicuro da una persona: ridà tempo anche al movimento. */
    private fun confirm(at: Long, by: Sign) {
        sureAt = maxOf(sureAt, at)
        motionUntil = maxOf(motionUntil, at + motionOnlyMs)
        motionExpired = false
        renew(at, by)
    }

    private fun renew(at: Long, by: Sign) {
        lastSeen = maxOf(lastSeen, at)
        sign = by
        if (!present) {
            log("Presente: ${by.label}, dopo ${(at - since) / 1000} s${tally()}")
            present = true
            since = at
        } else if (by != loggedSign && at - loggedAt >= LOG_GAP_MS) {
            // Chi alza e abbassa la testa cambia segno di continuo: una riga al minuto basta.
            log("Ancora presente: ${by.label}")
        } else {
            return
        }
        loggedSign = by
        loggedAt = at
    }

    /** I fotogrammi grezzi, anche quelli scartati: dicono se a disturbare è il volto o il movimento. */
    private fun tally(): String =
        " (su $frames fotogrammi: $faceFrames volto, $motionFrames movimento)".also {
            frames = 0
            faceFrames = 0
            motionFrames = 0
        }

    private fun forgetFrames() {
        faceStreak = 0
        moves.clear()
    }
}

/** Confronta due fotogrammi ridotti a una griglia di luminosità medie. Non conserva immagini. */
class MotionDetector(
    private val columns: Int = 32,
    private val rows: Int = 24,
    private val cellThreshold: Int = 12,
    private val movingCells: Float = 0.03f,
    private val settleFrames: Int = 3,
) {
    private var previous: IntArray? = null
    private var settling = settleFrames

    /** Luminosità media dell'ultimo fotogramma, da 0 a 255: serve solo al log. */
    var brightness = 0
        private set

    fun onFrame(luma: ByteBuffer, rowStride: Int, width: Int, height: Int): Boolean {
        val grid = IntArray(columns * rows)
        val cellW = width / columns
        val cellH = height / rows
        for (r in 0 until rows) for (c in 0 until columns) {
            var sum = 0
            var count = 0
            var y = r * cellH
            while (y < (r + 1) * cellH) {
                var x = c * cellW
                while (x < (c + 1) * cellW) {
                    sum += luma.get(y * rowStride + x).toInt() and 0xFF
                    count++
                    x += 4
                }
                y += 4
            }
            grid[r * columns + c] = sum / count
        }

        val before = previous
        previous = grid
        val mean = grid.average().toFloat()
        brightness = mean.toInt()
        // Appena aperta la fotocamera o acceso lo schermo l'esposizione si sta ancora assestando.
        if (settling > 0) {
            settling--
            return false
        }
        if (before == null) return false

        // L'esposizione che cambia alza tutto di un tanto oppure, con il guadagno, in proporzione.
        // Si tiene lo scarto più piccolo dei due: chi si muove non torna con nessuno.
        val meanBefore = before.average().toFloat()
        val drift = mean - meanBefore
        val gain = mean / meanBefore.coerceAtLeast(1f)
        val residual = FloatArray(grid.size) {
            minOf(abs(grid[it] - before[it] - drift), abs(grid[it] - before[it] * gain))
        }

        // Al buio il sensore fa rumore ovunque: lo scarto della cella mediana dice quanto. Il tetto
        // serve a chi sta vicino e muove mezza inquadratura.
        val noise = residual.sortedArray()[residual.size / 2]
        val threshold = (noise * 4).coerceIn(cellThreshold.toFloat(), cellThreshold * 2f)
        return residual.count { it > threshold } > grid.size * movingCells
    }

    /** I prossimi fotogrammi servono solo da riferimento. */
    fun reset() {
        previous = null
        settling = settleFrames
    }
}
