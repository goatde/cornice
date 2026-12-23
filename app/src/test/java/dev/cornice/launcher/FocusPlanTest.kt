package dev.cornice.launcher

import dev.cornice.launcher.focus.FocusSettings
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.NextPhase
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.focus.automatic
import dev.cornice.launcher.focus.breakMinutes
import dev.cornice.launcher.focus.finished
import dev.cornice.launcher.focus.next
import dev.cornice.launcher.focus.otherStudy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FocusPlanTest {

    private val min = 60_000L
    private val auto = FocusSettings(study = 25, shortBreak = 5, longBreak = 15, sessions = 3, autoBreak = true, autoStudy = true)

    private fun FocusState.begin(next: NextPhase, now: Long) = copy(phase = next.phase, startedAt = now, endsAt = now + next.minutes * min)

    @Test fun `il ciclo automatico finisce dopo la pausa lunga`() {
        var now = 1_000L
        var state = FocusState().begin(FocusState().next(now, auto), now)
        val seen = mutableListOf(state.phase to 25)
        while (true) {
            now = state.endsAt
            state = state.finished(now, auto.sessions)
            val next = state.automatic(now, auto) ?: break
            seen += next.phase to next.minutes
            state = state.begin(next, now)
        }
        val s = Phase.STUDY
        val b = Phase.BREAK
        assertEquals(listOf(s to 25, b to 5, s to 25, b to 5, s to 25, b to 15), seen)
        assertEquals(NextPhase(s, 25), state.next(now, auto))
    }

    @Test fun `senza automatismi si propone e basta`() {
        val state = FocusState(Phase.STUDY, done = 0).finished(5 * min, 4)
        val settings = FocusSettings()
        assertNull(state.automatic(5 * min, settings))
        assertEquals(NextPhase(Phase.BREAK, 10), state.next(5 * min, settings))
    }

    @Test fun `dopo un'ora il ciclo ricomincia`() {
        val state = FocusState(Phase.STUDY, done = 2, endedAt = 0)
        assertEquals(NextPhase(Phase.STUDY, 25), state.next(61 * min, auto))
        assertEquals(Phase.BREAK, state.next(59 * min, auto).phase)
    }

    @Test fun `chi parte con una durata diversa continua con quella`() =
        assertEquals(40, FocusState(Phase.BREAK, done = 1, study = 40).next(0, auto).minutes)

    @Test fun `una pausa presa da sola non fa partire lo studio`() =
        assertNull(FocusState(Phase.BREAK).finished(0, 3).automatic(0, auto))

    @Test fun `il tasto della pausa propone quella lunga a ciclo pieno`() {
        assertEquals(15, FocusState(Phase.STUDY, done = 3).breakMinutes(0, auto))
        assertEquals(5, FocusState().breakMinutes(0, auto))
    }

    @Test fun `le due scelte rapide non sono mai uguali`() {
        assertEquals(25, FocusSettings(study = 50).otherStudy())
        assertEquals(50, auto.otherStudy())
    }
}
