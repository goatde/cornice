package dev.cornice.launcher

import dev.cornice.launcher.media.Playhead
import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.adding
import dev.cornice.launcher.widgets.flatten
import dev.cornice.launcher.widgets.joining
import dev.cornice.launcher.widgets.pagesOf
import dev.cornice.launcher.widgets.separating
import dev.cornice.launcher.widgets.slots
import dev.cornice.launcher.widgets.swapping
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelPagesTest {

    private fun widget(id: Int) = PlacedWidget(id, null)
    private fun ids(pages: List<List<PlacedWidget>>) = pages.map { page -> page.map { it.id } }
    private val pages = listOf(listOf(widget(1), widget(2), widget(3)), listOf(widget(4)))

    @Test fun `i widget della 0_5 hanno una pagina ciascuno`() =
        assertEquals(listOf(listOf(7), listOf(5)), ids(pagesOf(listOf(widget(7), widget(5)))))

    @Test fun `andata e ritorno`() = assertEquals(ids(pages), ids(pagesOf(flatten(pages).shuffled())))

    @Test fun `una pagina non supera quattro widget`() {
        val full = pages.adding(widget(5), 0)
        assertEquals(listOf(listOf(1, 2, 3, 5), listOf(4)), ids(full))
        assertEquals(listOf(listOf(1, 2, 3, 5), listOf(4), listOf(6)), ids(full.adding(widget(6), 0)))
        assertEquals(ids(full), ids(full.joining(4)))
        val crowded = (1..5).map { PlacedWidget(it, Cells(0, it, 1, 1)) }
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(5)), ids(pagesOf(crowded)))
    }

    @Test fun `scambiare, separare, unire`() {
        assertEquals(listOf(listOf(3, 2, 1), listOf(4)), ids(pages.swapping(1, 3)))
        assertEquals(listOf(listOf(1, 3), listOf(2), listOf(4)), ids(pages.separating(2)))
        assertEquals(listOf(listOf(1, 2, 3, 4)), ids(pages.joining(4)))
        assertEquals(ids(pages), ids(pages.joining(1)))
    }

    @Test fun `i riquadri riempiono l'area senza toccarsi`() {
        for (count in 1..4) for ((w, h) in listOf(576f to 704f, 728f to 560f)) {
            val slots = slots(count, w, h, 12f)
            assertEquals(count, slots.size)
            assertEquals(w, slots.maxOf { it.x + it.width }, 0.01f)
            assertEquals(h, slots.maxOf { it.y + it.height }, 0.01f)
            for (a in slots) for (b in slots) if (a != b) {
                val apart = a.x + a.width + 11.9f <= b.x || b.x + b.width + 11.9f <= a.x ||
                    a.y + a.height + 11.9f <= b.y || b.y + b.height + 11.9f <= a.y
                assertEquals("$count: $a $b", true, apart)
            }
        }
        val three = slots(3, 576f, 704f, 12f)
        assertEquals(576f, three[2].width, 0.01f)
    }

    @Test fun `la posizione avanza solo mentre suona`() {
        val playing = Playhead(position = 10_000, updatedAt = 1_000, speed = 1f, playing = true, duration = 12_000)
        assertEquals(11_000, playing.at(2_000))
        assertEquals(12_000, playing.at(60_000))
        assertEquals(10_000, playing.copy(playing = false).at(60_000))
        assertEquals(0f, playing.copy(duration = 0).progress(2_000), 0f)
    }
}
