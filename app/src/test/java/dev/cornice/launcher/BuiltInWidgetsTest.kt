package dev.cornice.launcher

import dev.cornice.launcher.config.SavedWidget
import dev.cornice.launcher.widgets.BUILT_IN
import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.MEDIA_WIDGET
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.TIMER_WIDGET
import dev.cornice.launcher.widgets.WidgetGrid
import dev.cornice.launcher.widgets.builtInKind
import dev.cornice.launcher.widgets.decodeSaved
import dev.cornice.launcher.widgets.encodeSaved
import dev.cornice.launcher.widgets.formatWidgets
import dev.cornice.launcher.widgets.freeBuiltInId
import dev.cornice.launcher.widgets.isBuiltIn
import dev.cornice.launcher.widgets.isMedia
import dev.cornice.launcher.widgets.missing
import dev.cornice.launcher.widgets.pagesOf
import dev.cornice.launcher.widgets.parseWidgets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInWidgetsTest {

    private val media = "cornice:media"
    private val gmail = "com.google.android.gm/.widget.GmailWidget"

    @Test fun `la musica ha più copie, il timer una sola`() {
        val first = freeBuiltInId(MEDIA_WIDGET, emptyList())!!
        val second = freeBuiltInId(MEDIA_WIDGET, listOf(first, TIMER_WIDGET))!!
        assertEquals(MEDIA_WIDGET, first)
        assertNotEquals(first, second)
        assertTrue(PlacedWidget(second, null).isMedia())
        assertEquals(media, BUILT_IN[builtInKind(second)])
        assertEquals(first, freeBuiltInId(MEDIA_WIDGET, listOf(second)))
        assertEquals(TIMER_WIDGET, freeBuiltInId(TIMER_WIDGET, listOf(first)))
        assertNull(freeBuiltInId(TIMER_WIDGET, listOf(TIMER_WIDGET)))
    }

    @Test fun `i widget delle app non sono di Cornice`() {
        for (id in listOf(0, 1, 42, Int.MAX_VALUE)) assertFalse(PlacedWidget(id, null).isBuiltIn())
        assertFalse(PlacedWidget(TIMER_WIDGET, null).isMedia())
        assertTrue(PlacedWidget(TIMER_WIDGET, null).isBuiltIn())
    }

    @Test fun `i dati già salvati restano validi`() {
        val old = parseWidgets("-2147483648:0,0,1,1;-2147483647:1,0,1,1;12:1,1,1,1;13:-;15:MEDIUM;rotto")
        assertEquals(listOf(TIMER_WIDGET, MEDIA_WIDGET, 12, 13, 15), old.map { it.id })
        assertTrue(old[1].isMedia())
        assertNull(old[4].cells)
        assertEquals(old, parseWidgets(formatWidgets(old)))
        assertEquals(emptyList<PlacedWidget>(), parseWidgets(""))
    }

    @Test fun `il widget in attesa torna nella pagina scelta`() {
        val widgets = listOf(PlacedWidget(1, Cells(0, 0, 1, 1)), PlacedWidget(2, Cells(1, 0, 1, 1)))
        val pages = pagesOf(widgets + PlacedWidget(3, Cells(0, 1, 1, 1)))
        assertEquals(listOf(listOf(1, 3), listOf(2)), pages.map { page -> page.map { it.id } })
    }

    @Test fun `la coda del ripristino sopravvive come testo`() {
        for (item in listOf(SavedWidget(gmail, Cells(2, 0, 4, 2)), SavedWidget(media, null))) {
            assertEquals(item, decodeSaved(encodeSaved(item)))
        }
        assertNull(decodeSaved("rotto"))
    }

    @Test fun `il ripristino conta le copie`() {
        val saved = listOf(
            SavedWidget(media, Cells(0, 0, 4, 2)), SavedWidget(gmail, null), SavedWidget(media, Cells(0, 2, 4, 2)),
        )
        assertEquals(saved, missing(saved, emptyList()))
        assertEquals(listOf(saved[1], saved[2]), missing(saved, listOf(media)))
        assertEquals(emptyList<SavedWidget>(), missing(saved, listOf(media, media, media, gmail)))
    }

    @Test fun `il lettore sta anche in una griglia piccola`() {
        val wide = WidgetGrid.fit(1000f, 600f).mediaLimits()
        assertEquals(4 to 2, wide.defaultCols to wide.defaultRows)
        assertEquals(2..10, wide.cols)
        val tiny = WidgetGrid.fit(90f, 90f).mediaLimits()
        assertEquals(1 to 1, tiny.defaultCols to tiny.defaultRows)
        assertEquals(1..1, tiny.rows)
    }
}
