package dev.cornice.launcher

import dev.cornice.launcher.wallpaper.extractSeeds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeedsTest {
    private fun rgb(color: Long) = color.toInt()
    private val olive = rgb(0xFF232116)
    private val beige = rgb(0xFFC4A97C)
    private val red = rgb(0xFFD24428)

    private fun image(vararg parts: Pair<Int, Int>) =
        parts.flatMap { (color, count) -> List(count) { color } }.toIntArray()

    @Test
    fun `l'accento è il colore vivo, la base quello diffuso`() {
        val seeds = extractSeeds(image(olive to 700, beige to 180, red to 120))!!
        assertEquals(red, seeds.accent)
        assertEquals(olive, seeds.base)
    }

    @Test
    fun `pochi pixel vivi non decidono l'accento`() {
        val green = rgb(0xFF4F8A4B)
        assertEquals(green, extractSeeds(image(green to 995, red to 5))!!.accent)
    }

    @Test
    fun `uno sfondo grigio resta grigio`() {
        val gray = rgb(0xFF808080)
        val seeds = extractSeeds(image(gray to 100))!!
        assertEquals(gray, seeds.accent)
        assertEquals(gray, seeds.base)
    }

    @Test
    fun `senza pixel opachi non c'è palette`() = assertNull(extractSeeds(intArrayOf(0, 0)))
}
