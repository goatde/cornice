package dev.cornice.launcher.panel

import java.nio.ByteBuffer
import kotlin.math.abs

/** Secondi senza nessuno davanti prima di lasciar spegnere lo schermo. */
const val GRACE_MS = 30_000L

/**
 * Decide se c'è qualcuno davanti al tablet.
 *
 * A schermo acceso basta un volto oppure del movimento (chi scrive guarda in basso e il volto
 * non si vede). A schermo spento serve un volto, altrimenti ogni ombra riaccenderebbe il pannello.
 */
class PresenceTracker(private val graceMs: Long = GRACE_MS, startedAt: Long) {

    private var lastSeen = startedAt

    data class Result(val present: Boolean, val wake: Boolean)

    fun onFrame(now: Long, face: Boolean, motion: Boolean, screenOn: Boolean): Result {
        if (face || (motion && screenOn)) lastSeen = now
        return Result(
            present = now - lastSeen < graceMs,
            wake = face && !screenOn,
        )
    }

    /** Lo schermo è stato riacceso a mano: il conto riparte da capo. */
    fun onScreenOn(now: Long) {
        lastSeen = now
    }
}

/** Confronta due fotogrammi ridotti a una griglia di luminosità medie. Non conserva immagini. */
class MotionDetector(
    private val columns: Int = 32,
    private val rows: Int = 24,
    private val cellThreshold: Int = 12,
    private val movingCells: Float = 0.03f,
) {
    private var previous: IntArray? = null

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
        if (before == null) return false

        // Lo scarto medio è l'esposizione che cambia, non qualcuno che si muove.
        var drift = 0
        for (i in grid.indices) drift += grid[i] - before[i]
        drift /= grid.size

        val moving = grid.indices.count { abs(grid[it] - before[it] - drift) > cellThreshold }
        return moving > grid.size * movingCells
    }

    fun reset() {
        previous = null
    }
}
