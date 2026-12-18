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
}
