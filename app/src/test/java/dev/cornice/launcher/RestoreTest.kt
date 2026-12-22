package dev.cornice.launcher

import dev.cornice.launcher.config.SavedWidget
import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.withAbsent
import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreTest {
    private val clock = SavedWidget("clock/.Widget", Cells(0, 0, 2, 2))
    private val mail = SavedWidget("mail/.Widget", Cells(4, 0, 2, 2))

    @Test fun `a widget whose app is not installed stays in the backup`() =
        assertEquals(listOf(clock, mail), withAbsent(listOf(clock), listOf(mail)))

    @Test fun `once the widget is placed the backup has it only once`() =
        assertEquals(listOf(clock, mail), withAbsent(listOf(clock, mail), listOf(mail)))

    @Test fun `a widget whose place was taken keeps no place`() {
        val mail = mail.copy(cells = Cells(1, 1, 2, 2))
        assertEquals(listOf(clock, mail.copy(cells = null)), withAbsent(listOf(clock), listOf(mail)))
    }
}
