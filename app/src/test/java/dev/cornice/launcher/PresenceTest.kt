package dev.cornice.launcher

import dev.cornice.launcher.panel.MotionDetector
import dev.cornice.launcher.panel.PresenceTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class PresenceTest {

    private val tracker = PresenceTracker(graceMs = 30_000, startedAt = 0)

    private fun frame(now: Long, face: Boolean = false, motion: Boolean = false, screenOn: Boolean = true) =
        tracker.onFrame(now, face, motion, screenOn)

    @Test fun `resta acceso per il tempo di grazia e poi si spegne`() {
        assertTrue(frame(29_000).present)
        assertFalse(frame(30_000).present)
    }

    @Test fun `chi scrive a testa bassa tiene acceso con il movimento`() {
        frame(25_000, motion = true)
        assertTrue(frame(50_000).present)
    }

    @Test fun `a schermo spento il movimento non conta, il volto si`() {
        assertEquals(PresenceTracker.Result(false, false), frame(60_000, motion = true, screenOn = false))
        assertEquals(PresenceTracker.Result(true, true), frame(61_000, face = true, screenOn = false))
    }

    @Test fun `riaccenderlo a mano fa ripartire il conto`() {
        assertFalse(frame(60_000).present)
        tracker.onScreenOn(61_000)
        assertTrue(frame(62_000).present)
    }

    private val w = 640
    private val h = 480
    private val stride = 672

    private fun luma(base: Int, block: Boolean = false): ByteBuffer {
        val bytes = ByteArray(stride * h) { base.toByte() }
        if (block) for (y in 100 until 260) for (x in 200 until 360) bytes[y * stride + x] = (base + 80).toByte()
        return ByteBuffer.wrap(bytes)
    }

    @Test fun `una sagoma che compare e movimento`() {
        val d = MotionDetector()
        assertFalse(d.onFrame(luma(80), stride, w, h))
        assertTrue(d.onFrame(luma(80, block = true), stride, w, h))
        assertFalse(d.onFrame(luma(80, block = true), stride, w, h))
    }

    @Test fun `l'esposizione che cambia non e movimento`() {
        val d = MotionDetector()
        d.onFrame(luma(80), stride, w, h)
        assertFalse(d.onFrame(luma(130), stride, w, h))
    }
}
