package dev.cornice.launcher

import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.WidgetGrid
import dev.cornice.launcher.widgets.formatCells
import dev.cornice.launcher.widgets.parseCells
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetGridTest {
    private val grid = WidgetGrid.fit(1000f, 600f)

    @Test
    fun fillsTheAreaWithCellsCloseToTheTarget() {
        assertEquals(10, grid.columns)
        assertEquals(6, grid.rows)
        val width = grid.columns * grid.cellWidth + (grid.columns - 1) * WidgetGrid.GAP
        assertEquals(1000f, width, 0.01f)
    }

    @Test
    fun firstFreeSkipsTakenCells() {
        val taken = listOf(Cells(0, 0, 4, 2))
        assertEquals(Cells(4, 0, 3, 2), grid.firstFree(3, 2, taken))
        assertEquals(Cells(0, 2, 10, 1), grid.firstFree(10, 1, taken))
        assertNull(grid.firstFree(11, 1, taken))
    }

    @Test
    fun overlapsOnlyWhenCellsAreShared() {
        assertTrue(Cells(0, 0, 2, 2).overlaps(Cells(1, 1, 2, 2)))
        assertFalse(Cells(0, 0, 2, 2).overlaps(Cells(2, 0, 2, 2)))
    }

    @Test
    fun clampKeepsWidgetsInsideASmallerGrid() {
        val small = WidgetGrid.fit(400f, 400f)
        val clamped = small.clamp(Cells(8, 1, 3, 2))
        assertTrue(small.fits(clamped))
        assertEquals(3, clamped.cols)
    }

    @Test
    fun cellsSurviveTextAndRejectGarbage() {
        val cells = Cells(2, 3, 4, 1)
        assertEquals(cells, parseCells(formatCells(cells)))
        assertNull(parseCells("MEDIUM"))
        assertNull(parseCells("1,2,0,1"))
        assertNull(parseCells(""))
    }

    /** Le misure della Home sul Tab A8: lo studio è largo 232 dp, alto 300 e centrato. */
    @Test
    fun homeGridIsSymmetricAroundTheStudyCard() {
        val home = WidgetGrid.beside(1318f, 834f, 240f)
        assertEquals(WidgetGrid.fit(1078f, 834f).columns + 2, home.columns)
        val card = home.covered(1106f, 267f, 1338f, 567f)!!
        assertEquals(home.columns - 2, card.col)
        assertEquals(home.columns, card.right)
        assertEquals(card.row, home.rows - card.bottom)
        assertTrue(card.row >= 2)
        // Il dock è in basso al centro: copre solo l'ultima riga e lascia liberi gli angoli.
        val dock = home.covered(479f, 777f, 839f, 854f)!!
        assertEquals(home.rows - 1, dock.row)
        assertTrue(dock.col > 0 && dock.right < home.columns)
    }

    private val study = Cells(8, 1, 2, 4)
    private val small: (Int) -> Pair<Int, Int> = { 2 to 1 }

    @Test
    fun widgetsStayWhereTheyWereSavedWhenThereIsRoom() {
        val saved = mapOf(1 to Cells(0, 0, 3, 2), 2 to Cells(5, 3, 3, 3))
        assertEquals(saved, grid.arrange(saved, listOf(study), small))
    }

    @Test
    fun aCoveredWidgetMovesToTheNearestFreePlace() {
        val saved = mapOf(1 to Cells(7, 2, 3, 2), 2 to Cells(0, 0, 3, 2))
        val shown = grid.arrange(saved, listOf(study), small)
        assertEquals(Cells(5, 2, 3, 2), shown[1])
        assertEquals(saved[2], shown[2])
    }

    @Test
    fun aSmallerScreenLeavesNoWidgetOnTopOfAnother() {
        val narrow = WidgetGrid.fit(600f, 1000f)
        val blocked = listOf(Cells(4, 4, 2, 3), Cells(1, 9, 4, 1))
        val saved = mapOf(1 to Cells(0, 0, 4, 3), 2 to Cells(9, 0, 4, 3), 3 to Cells(9, 5, 4, 2), 4 to Cells(0, 5, 4, 2))
        val shown = narrow.arrange(saved, blocked, small)
        assertEquals(saved.keys, shown.keys)
        val all = blocked + shown.values
        all.forEachIndexed { i, a -> all.drop(i + 1).forEach { assertFalse("$a $it", a.overlaps(it)) } }
        assertTrue(shown.values.all(narrow::fits))
    }

    @Test
    fun aWidgetShrinksOnlyDownToItsMinimum() {
        // Restano libere solo le due colonne di sinistra.
        val blocked = listOf(Cells(2, 0, 8, 6))
        val saved = mapOf(1 to Cells(4, 1, 4, 2))
        assertEquals(2, grid.arrange(saved, blocked) { 2 to 1 }[1]!!.cols)
        assertEquals(saved, grid.arrange(saved, blocked) { 3 to 1 })
    }

    @Test
    fun rectanglesOutsideTheGridCoverNothing() {
        assertNull(grid.covered(0f, 601f, 100f, 700f))
        assertNull(grid.covered(-50f, 0f, 2f, 100f))
    }
}
