package dev.cornice.launcher

import dev.cornice.launcher.focus.StudyLog
import dev.cornice.launcher.focus.studyLevel
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class StudyLogTest {

    private val today = LocalDate.of(2026, 12, 19)
    private val log = StudyLog().add(today, 50).add(today, 25).add(today.minusDays(1), 30)

    @Test fun `i giorni si sommano ciascuno per conto suo`() {
        assertEquals(75, log.on(today))
        assertEquals(30, log.on(today.minusDays(1)))
        assertEquals(0, log.on(today.plusDays(1)))
    }

    @Test fun `la settimana e fatta di sette giorni`() {
        val long = log.add(today.minusDays(6), 10).add(today.minusDays(7), 500)
        assertEquals(115, long.week(today))
    }

    @Test fun `andata e ritorno sul disco`() = assertEquals(log, StudyLog.parse(log.format()))

    @Test fun `una voce rovinata non fa perdere le altre`() {
        assertEquals(StudyLog(mapOf(today to 75)), StudyLog.parse("2026-12-19=75;boh;2026-99-01=3;2026-12-18=x;=4"))
        assertEquals(StudyLog(), StudyLog.parse(""))
    }

    @Test fun `ripristinare due volte non raddoppia`() {
        assertEquals(log, log.merge(log))
        assertEquals(80, log.merge(StudyLog(mapOf(today to 80))).on(today))
    }

    @Test fun `la serie resiste a un oggi ancora vuoto ma non a un buco`() {
        assertEquals(2, log.streak(today))
        assertEquals(2, log.streak(today.plusDays(1)))
        assertEquals(0, log.streak(today.plusDays(2)))
        assertEquals(0, StudyLog().streak(today))
    }

    @Test fun `le soglie del grafico`() =
        assertEquals(listOf(0, 1, 1, 2, 3, 4), listOf(0, 1, 29, 30, 60, 120).map(::studyLevel))
}
