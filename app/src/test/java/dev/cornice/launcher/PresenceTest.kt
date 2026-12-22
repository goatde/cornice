package dev.cornice.launcher

import dev.cornice.launcher.panel.MotionDetector
import dev.cornice.launcher.panel.PresenceTracker
import dev.cornice.launcher.panel.restUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random

class PresenceTest {

    private val log = mutableListOf<String>()
    private val tracker = PresenceTracker(startedAt = 0) { log += it }
    private var now = 0L

    private fun frame(face: Boolean = false, motion: Boolean = false, screenOn: Boolean = true, step: Long = 700) =
        tracker.onFrame(now + step, face, motion, screenOn).also { now += step }

    /** Fotogrammi vuoti per [ms], poi dice se qualcuno risulta presente. */
    private fun quiet(ms: Long): Boolean {
        val end = now + ms
        var present = tracker.check(now)
        while (now < end) present = frame().present
        return present
    }

    @Test fun `resta acceso per il tempo di grazia e poi si spegne`() {
        assertTrue(quiet(29_000))
        assertFalse(quiet(1_400))
    }

    /** Come il 20 dicembre: un fotogramma mosso ogni tanto non faceva più spegnere lo schermo. */
    @Test fun `il movimento isolato non tiene acceso e non fa tornare presenti`() {
        assertFalse(quiet(31_000))
        for (gap in listOf(94_000L, 104_000, 60_000, 120_000, 4_000, 15_000, 31_000, 3_500, 80_000)) {
            assertFalse(frame(motion = true).present)
            assertFalse(quiet(gap))
        }
        assertEquals(1, log.size)
    }

    @Test fun `un movimento isolato non allunga la presenza`() {
        quiet(25_000)
        frame(motion = true)
        assertFalse(quiet(6_000))
    }

    @Test fun `un volto isolato non fa tornare presenti, due di fila si`() {
        quiet(31_000)
        assertFalse(frame(face = true).present)
        assertFalse(frame().present)
        assertFalse(frame(face = true).present)
        assertTrue(frame(face = true).present)
        assertTrue(log.last().startsWith("Presente: volto"))
    }

    @Test fun `due volti lontani nel tempo non sono di fila`() {
        quiet(31_000)
        frame(face = true)
        assertFalse(frame(face = true, step = 15_000).present)
    }

    @Test fun `il movimento che dura fa tornare presenti`() {
        quiet(31_000)
        frame(motion = true)
        frame()
        assertFalse(frame(motion = true).present)
        assertTrue(frame(motion = true).present)
    }

    /** Scrive a testa bassa, si ferma a pensare, alza gli occhi ogni otto minuti. */
    @Test fun `chi prende appunti tiene acceso`() {
        repeat(6) {
            frame(face = true)
            assertTrue(frame(face = true).present)
            repeat(24) {
                for (moved in listOf(true, false, true, true, false)) assertTrue(frame(motion = moved).present)
                assertTrue(quiet(16_500))
            }
        }
        assertTrue(now > 40 * 60_000)
    }

    @Test fun `il solo movimento basta per dieci minuti, poi serve un volto o un tocco`() {
        while (now < 10 * 60_000 - 1_000) assertTrue(frame(motion = true).present)
        while (now < 10 * 60_000 + 31_000) frame(motion = true)
        repeat(1_000) { assertFalse(frame(motion = true).present) }
        assertEquals(1, log.count { it.startsWith("Il solo movimento") })

        tracker.onTouch(now)
        assertTrue(frame().present)
        repeat(100) { assertTrue(frame(motion = true).present) }
    }

    @Test fun `un tocco conta una volta sola`() {
        quiet(31_000)
        val touch = now
        tracker.onTouch(touch)
        assertTrue(quiet(29_000))
        tracker.onTouch(touch)
        assertFalse(quiet(1_400))
    }

    @Test fun `a schermo spento serve un volto in due fotogrammi`() {
        quiet(60_000)
        repeat(10) { assertEquals(PresenceTracker.Result(false, false), frame(motion = true, screenOn = false)) }
        assertFalse(frame(face = true, screenOn = false, step = 1_200).wake)
        assertTrue(tracker.faceToConfirm)
        assertFalse(frame(screenOn = false).wake)
        assertFalse(tracker.faceToConfirm)
        frame(face = true, screenOn = false, step = 1_200)
        assertEquals(PresenceTracker.Result(true, true), frame(face = true, screenOn = false))
        // Se lo schermo non si è acceso si riprova, ma con altri due volti.
        assertFalse(frame(face = true, screenOn = false).wake)
        assertTrue(frame(face = true, screenOn = false).wake)
    }

    private fun wake() {
        quiet(60_000)
        frame(face = true, screenOn = false)
        assertTrue(frame(face = true, screenOn = false).wake)
        tracker.onScreenOn(now + 300)
    }

    @Test fun `dopo un risveglio senza conferma resta solo il tempo di grazia`() {
        wake()
        repeat(40) { assertTrue(frame(motion = true).present) }
        repeat(5) { frame(motion = true) }
        assertFalse(frame(motion = true).present)
    }

    @Test fun `dopo un risveglio confermato vale di nuovo il movimento`() {
        wake()
        frame(face = true)
        frame(face = true)
        repeat(200) { assertTrue(frame(motion = true).present) }
    }

    @Test fun `riaccenderlo a mano fa ripartire il conto`() {
        assertFalse(quiet(60_000))
        tracker.onScreenOn(now)
        assertTrue(frame().present)
        repeat(200) { assertTrue(frame(motion = true).present) }
    }

    @Test fun `a fotocamera ferma la presenza scade lo stesso`() {
        assertTrue(tracker.check(29_000))
        assertFalse(tracker.check(30_000))
    }

    @Test fun `la fotocamera riapre un minuto prima dello spegnimento`() {
        assertEquals(1_000L + 4 * 60_000, restUntil(1_000, 5 * 60_000L))
        assertEquals(1_000L + 60_000, restUntil(1_000, 2 * 60_000L))
    }

    @Test fun `con uno spegnimento breve la fotocamera guarda sempre`() {
        for (timeout in listOf(0L, 15_000, 30_000, 60_000)) assertEquals(1_000L, restUntil(1_000, timeout))
    }

    @Test fun `solo volto, tocco e tasto fanno riposare la fotocamera`() {
        repeat(20) { frame(motion = true) }
        assertEquals(0L, tracker.sureAt)
        frame(face = true)
        assertEquals(0L, tracker.sureAt)
        frame(face = true)
        assertEquals(now, tracker.sureAt)
        tracker.onTouch(now + 100)
        assertEquals(now + 100, tracker.sureAt)
        tracker.onScreenOn(now + 200)
        assertEquals(now + 200, tracker.sureAt)
    }

    @Test fun `il nostro risveglio non e un segno certo finche il volto non torna`() {
        val before = tracker.sureAt
        wake()
        frame(motion = true)
        assertEquals(before, tracker.sureAt)
        frame(face = true)
        frame(face = true)
        assertEquals(now, tracker.sureAt)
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
        val d = MotionDetector(settleFrames = 0)
        assertFalse(d.onFrame(luma(80), stride, w, h))
        assertTrue(d.onFrame(luma(80, block = true), stride, w, h))
        assertFalse(d.onFrame(luma(80, block = true), stride, w, h))
    }

    @Test fun `l'esposizione che cambia non e movimento`() {
        val d = MotionDetector(settleFrames = 0)
        d.onFrame(luma(80), stride, w, h)
        assertFalse(d.onFrame(luma(130), stride, w, h))
    }

    private fun scene(pixel: (x: Int, y: Int) -> Int): ByteBuffer {
        val bytes = ByteArray(stride * h)
        for (y in 0 until h) for (x in 0 until w) bytes[y * stride + x] = pixel(x, y).coerceIn(0, 255).toByte()
        return ByteBuffer.wrap(bytes)
    }

    @Test fun `il guadagno che cambia su una scena contrastata non e movimento`() {
        val d = MotionDetector(settleFrames = 0)
        d.onFrame(scene { x, _ -> if (x < w / 2) 20 else 150 }, stride, w, h)
        assertFalse(d.onFrame(scene { x, _ -> if (x < w / 2) 28 else 210 }, stride, w, h))
    }

    /** Rumore a macchie grandi come una cella, quello che la media non cancella. */
    private fun noise(random: Random, shape: Boolean = false): ByteBuffer {
        val cells = IntArray(32 * 24) { (random.nextGaussian() * 5).toInt() }
        return scene { x, y ->
            val person = if (shape && x in 200 until 360 && y in 100 until 260) 60 else 0
            30 + cells[y / 20 * 32 + x / 20] + person
        }
    }

    @Test fun `il rumore del sensore al buio non e movimento, una sagoma si`() {
        val random = Random(1)
        val d = MotionDetector(settleFrames = 0)
        repeat(50) { assertFalse(d.onFrame(noise(random), stride, w, h)) }
        assertTrue(d.onFrame(noise(random, shape = true), stride, w, h))
    }

    @Test fun `dopo un reset i primi fotogrammi fanno solo da riferimento`() {
        val d = MotionDetector()
        repeat(2) {
            assertFalse(d.onFrame(luma(80), stride, w, h))
            assertFalse(d.onFrame(luma(80, block = true), stride, w, h))
            assertFalse(d.onFrame(luma(80), stride, w, h))
            assertTrue(d.onFrame(luma(80, block = true), stride, w, h))
            d.reset()
        }
    }
}
