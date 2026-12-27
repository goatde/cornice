package dev.cornice.launcher

import dev.cornice.launcher.tiling.FIXED_TILES
import dev.cornice.launcher.tiling.Tile
import dev.cornice.launcher.tiling.Workspaces
import dev.cornice.launcher.tiling.tiles
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspacesTest {
    private fun of(vararg keys: String) = keys.fold(Workspaces()) { all, key -> all.open(key) }

    @Test fun `si parte vuoti e un'app va nel workspace attuale`() {
        val all = of("a", "b").go(1).open("c")
        assertEquals(listOf(listOf("a", "b"), listOf("c"), emptyList()), all.apps)
        assertEquals(1, all.current)
    }

    @Test fun `un'app di un altro workspace si sposta in quello attuale, senza doppioni`() {
        val all = of("a", "b").go(2).open("a")
        assertEquals(listOf(listOf("b"), emptyList(), listOf("a")), all.apps)
        assertEquals(2, all.current)
        assertEquals(all, all.open("a"))
    }

    @Test fun `pieno, prende il posto dell'ultima e non cambia workspace`() {
        val all = of("a", "b", "c", "d", "z")
        assertEquals(listOf("a", "b", "c", "z"), all.shown)
        assertEquals(0, all.current)
    }

    @Test fun `senza modo di cambiare resta solo quello in vista, al primo posto`() {
        val all = of("a").go(1).open("b").open("c").single()
        assertEquals(listOf(listOf("b", "c"), emptyList(), emptyList()), all.apps)
        assertEquals(0, all.current)
    }

    @Test fun `con i posti fissi la quarta prende il posto della terza`() {
        assertEquals(listOf("a", "b", "z", null), of("a", "b", "c").open("z", FIXED_TILES).shown)
    }

    @Test fun `il posto lasciato libero lo prende la prossima, le altre non si muovono`() {
        val all = of("a", "b", "c").close("a")
        assertEquals(listOf(null, "b", "c", null), all.shown)
        assertEquals(listOf("d", "b", "c", null), all.open("d").shown)
    }

    @Test fun `con Shizuku la nuova va in fondo, anche se si è liberato il primo posto`() {
        assertEquals(listOf("b", "c", "d", null), of("a", "b", "c").close("a").append("d").shown)
        assertEquals(listOf("b", "c", "d", "z"), of("a", "b", "c", "d").close("a").append("y").close("y").append("z").shown)
        // Pieno, prende il posto dell'ultima.
        assertEquals(listOf("a", "b", "c", "z"), of("a", "b", "c", "d").append("z").shown)
    }

    @Test fun `svuotare libera solo quel workspace e non cambia quello attuale`() {
        val all = of("a", "b").go(1).open("d").clear(0)
        assertEquals(listOf(emptyList(), listOf("d"), emptyList()), all.apps)
        assertEquals(1, all.current)
    }

    @Test fun `un'app disinstallata libera il suo posto`() =
        assertEquals(listOf("a", null, "c", null), of("a", "b", "c").only(setOf("a", "c")).shown)

    @Test fun `una nuova app si avvia da sola, nel suo posto`() =
        assertEquals(listOf("c" to 2), of("a", "b", "c").launches(emptySet(), "c"))

    @Test fun `un pallino avvia tutte nei loro posti, saltando quelli liberi`() =
        assertEquals(listOf("a" to 0, "c" to 2), of("a", "b", "c").close("b").launches(setOf("a", "c")))

    @Test fun `la scelta va per ultima, dopo quelle rimaste in fila`() =
        assertEquals(listOf("b" to 1, "c" to 2, "a" to 0), of("a", "b", "c").launches(setOf("b", "c"), "a"))

    @Test fun `i posti riempiono l'area senza toccarsi`() {
        val area = Tile(100, 20, 1900, 1160)
        val (left, top, bottom) = tiles(area, 10)
        assertEquals(Tile(100, 20, 995, 1160), left)
        assertEquals(Tile(1005, 20, 1900, 585), top)
        assertEquals(Tile(1005, 595, 1900, 1160), bottom)
    }
}
