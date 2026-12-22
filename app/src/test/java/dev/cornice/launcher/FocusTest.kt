package dev.cornice.launcher

import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.focus.formatMinutes
import dev.cornice.launcher.ui.formatRemaining
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FocusTest {

    private val min = 60_000L
    private val study = FocusState(Phase.STUDY, startedAt = 1_000, endsAt = 1_000 + 50 * min)

    @Test fun `fermarlo prima accredita solo i minuti fatti`() =
        assertEquals(12, study.studiedMinutes(1_000 + 12 * min + 5_000))

    @Test fun `chiuderlo in ritardo non supera la durata`() =
        assertEquals(50, study.studiedMinutes(1_000 + 300 * min))

    @Test fun `la pausa non conta come studio`() =
        assertEquals(0, study.copy(phase = Phase.BREAK).studiedMinutes(1_000 + 50 * min))

    @Test fun `a riposo non c'e nulla da mostrare`() {
        val idle = FocusState()
        assertFalse(idle.running)
        assertEquals(0f, idle.progress(5_000), 0f)
        assertEquals(0, idle.studiedMinutes(5_000))
    }

    @Test fun formati() {
        assertEquals("25:00", formatRemaining(25 * min))
        assertEquals("0:01", formatRemaining(1))
        val text = { format: Int, numbers: Array<Any> ->
            when (format) {
                R.string.duration_minutes -> "%d min"
                R.string.duration_hours -> "%d h"
                else -> "%d h %d min"
            }.format(*numbers)
        }
        assertEquals("25 min", formatMinutes(25, text))
        assertEquals("1 h 15 min", formatMinutes(75, text))
        assertEquals("2 h", formatMinutes(120, text))
    }
}
