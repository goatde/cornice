package dev.cornice.launcher

import dev.cornice.launcher.apps.glyphAlpha
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GlyphTest {
    private val size = 40
    private val red = 0xFFCC2020.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private fun icon(plate: Int, logo: Int) = IntArray(size * size) {
        if (it % size in 12 until 28 && it / size in 12 until 28) logo else plate
    }

    private val center = size * 20 + 20

    @Test
    fun `il fondo sparisce e il logo resta, chiaro o scuro che sia`() {
        for ((plate, logo) in listOf(red to white, white to red)) {
            val alpha = glyphAlpha(icon(plate, logo), size)
            assertEquals(0, alpha[0])
            assertEquals(255, alpha[center])
        }
    }

    @Test
    fun `un logo senza fondo resta com'era`() {
        val alpha = glyphAlpha(icon(0, red), size)
        assertEquals(0, alpha[0])
        assertEquals(255, alpha[center])
    }

    @Test
    fun `un'icona a tinta unita non sparisce`() {
        assertArrayEquals(IntArray(size * size) { 255 }, glyphAlpha(icon(red, red), size))
    }
}
