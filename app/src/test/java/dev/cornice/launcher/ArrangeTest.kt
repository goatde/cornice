package dev.cornice.launcher

import dev.cornice.launcher.tiling.strayed
import dev.cornice.launcher.tiling.FREEFORM
import dev.cornice.launcher.tiling.HiddenTask
import dev.cornice.launcher.tiling.Frame
import dev.cornice.launcher.tiling.floorOf
import dev.cornice.launcher.tiling.Links
import dev.cornice.launcher.tiling.ShellTask
import dev.cornice.launcher.tiling.Tile
import dev.cornice.launcher.tiling.arrange
import dev.cornice.launcher.tiling.closedByUser
import dev.cornice.launcher.tiling.link
import dev.cornice.launcher.tiling.moves
import dev.cornice.launcher.tiling.orphans
import dev.cornice.launcher.tiling.Shift
import dev.cornice.launcher.tiling.taskFor
import dev.cornice.launcher.tiling.windowsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrangeTest {
    // L'area del tablet.
    private val area = Tile(107, 49, 1893, 1191)
    private val gap = 8

    private fun task(id: Int, component: String, bounds: Tile = Tile(0, 0, 10, 10), mode: Int = FREEFORM) =
        ShellTask(id, mode, true, bounds, component)

    @Test fun `una app prende tutta l'area`() = assertEquals(listOf(area), arrange(area, gap, 1))

    @Test fun `due app a metà, con lo spazio in mezzo`() {
        val (left, right) = arrange(area, gap, 2)
        assertEquals(Tile(107, 49, 996, 1191), left)
        assertEquals(Tile(1004, 49, 1893, 1191), right)
    }

    @Test fun `tre app, metà sinistra e due quarti a destra`() {
        val (left, top, bottom) = arrange(area, gap, 3)
        assertEquals(Tile(107, 49, 996, 1191), left)
        assertEquals(Tile(1004, 49, 1893, 616), top)
        assertEquals(Tile(1004, 624, 1893, 1191), bottom)
    }

    @Test fun `la quarta va sotto la prima e le altre due non si muovono`() {
        val three = arrange(area, gap, 3)
        val four = arrange(area, gap, 4)
        assertEquals(three.drop(1), four.subList(1, 3))
        assertEquals(three[0].copy(bottom = three[1].bottom), four[0])
        assertEquals(three[0].copy(top = three[2].top), four[3])
    }

    @Test fun `una finestra spostata a mano torna, ma solo da ferma`() {
        val old = Tile(0, 0, 100, 100)
        val now = Tile(0, 0, 80, 80)
        val tasks = listOf(ShellTask(7, FREEFORM, true, now, "a/a.Main"))
        val wrong = listOf(7 to old)
        assertEquals(emptyList<Any>(), strayed(wrong, tasks, mapOf(7 to old), emptyMap()))
        assertEquals(wrong, strayed(wrong, tasks, mapOf(7 to now), mapOf(7 to (old to old))))
        // Android la tiene lì: riprovare ogni secondo non servirebbe.
        assertEquals(emptyList<Any>(), strayed(wrong, tasks, mapOf(7 to now), mapOf(7 to (old to now))))
        // Il riquadro è cambiato: quello che valeva per il vecchio non conta.
        assertEquals(wrong, strayed(wrong, tasks, mapOf(7 to now), mapOf(7 to (now to now))))
    }

    @Test fun `nessuna app, nessun riquadro`() = assertEquals(emptyList<Tile>(), arrange(area, gap, 0))

    @Test fun `la riga della shell va e torna uguale`() {
        val one = ShellTask(42, FREEFORM, false, Tile(1, 2, 3, 4), "com.a/com.a.Main", active = 9, locked = true)
        assertEquals(one, ShellTask.parse(one.line()))
    }

    @Test fun `un'app chiusa subito prima di cambiare workspace non torna, una nascosta e chiusa da Android sì`() {
        val bound = mapOf("a/a.Main" to 1, "b/b.Main" to 2, "c/c.Main" to 3)
        assertEquals(setOf("b/b.Main"), closedByUser(bound, hidden = setOf(3), tasks = listOf(task(1, "a/a.Main"))))
        assertTrue(HiddenTask(since = 1_000).wasClosing(now = 2_000))
        assertFalse(HiddenTask(since = 1_000).wasClosing(now = 60_000))
    }

    @Test fun `dopo un riavvio Cornice ritrova solo le sue finestre, ognuna nel riquadro più vicino`() {
        val (left, top, bottom) = arrange(area, gap, 3)
        fun Tile.moved(by: Int) = Tile(this.left + by, this.top + by, this.right + by, this.bottom + by)
        val mine = listOf(
            task(1, "b/b.Main", bottom.moved(40)).copy(locked = true),
            task(2, "a/a.Other", left.moved(-30)).copy(locked = true),
            task(3, "c/c.Main", top).copy(locked = true),
        )
        val others = listOf(
            task(4, "d/d.Main", top),
            task(5, "e/e.Main", top).copy(locked = true, visible = false),
            task(6, "f/f.Main", top, mode = 1).copy(locked = true),
            task(7, "removed/x.Main", top).copy(locked = true),
        )
        val installed = listOf("a/a.Main", "b/b.Main", "c/c.Main", "d/d.Main", "e/e.Main", "f/f.Main")
        val frame = Frame(area, gap)
        assertEquals(listOf("a/a.Main" to 2, "c/c.Main" to 3, "b/b.Main" to 1), orphans(mine + others, installed, frame))
        assertEquals(emptyList<Any>(), orphans(others, installed, frame))
    }

    @Test fun `una riga storta non diventa un task`() {
        assertNull(ShellTask.parse("42|5|1|1,2,3|0|0|com.a/com.a.Main"))
        assertNull(ShellTask.parse("x|5|1|1,2,3,4|0|0|com.a/com.a.Main"))
        assertNull(ShellTask.parse("42|5|1|1,2,3,4|0|0|senza-barra"))
    }

    @Test fun `il task giusto, stesso componente poi finestra libera poi il più nuovo`() {
        val tasks = listOf(
            task(10, "com.a/com.a.Other"),
            task(11, "com.a/com.a.Main", mode = 1),
            task(12, "com.a/com.a.Main"),
            task(13, "com.b/com.b.Main"),
        )
        assertEquals(12, taskFor("com.a/com.a.Main", tasks, emptySet())?.id)
        assertEquals(11, taskFor("com.a/com.a.Main", tasks, setOf(12))?.id)
        assertNull(taskFor("com.c/com.c.Main", tasks, emptySet()))
    }

    @Test fun `un'app chiusa dall'utente esce, una ancora aperta resta legata`() {
        val tasks = listOf(task(5, "com.a/A"), task(7, "com.c/C"))
        val links = link(listOf("com.a/A", "com.b/B", "com.c/C"), mapOf("com.a/A" to 5, "com.b/B" to 6), tasks)
        assertEquals(Links(mapOf("com.a/A" to 5, "com.c/C" to 7), setOf("com.b/B")), links)
    }

    @Test fun `due app dello stesso pacchetto non prendono lo stesso task`() {
        val links = link(listOf("com.a/A", "com.a/B"), emptyMap(), listOf(task(5, "com.a/A")))
        assertEquals(mapOf("com.a/A" to 5), links.bound)
        assertEquals(setOf("com.a/B"), links.closed)
    }

    @Test fun `si spostano solo le finestre libere fuori posto, i 13 px compresi`() {
        val tiles = arrange(area, gap, 3)
        val tasks = listOf(
            task(1, "a/A", tiles[0]),
            task(2, "b/B", tiles[1].let { it.copy(left = it.left - 13, right = it.right - 13) }),
            task(3, "c/C", Tile(0, 0, 100, 100), mode = 1),
        )
        val bound = mapOf("a/A" to 1, "b/B" to 2, "c/C" to 3)
        assertEquals(listOf(2 to tiles[1]), moves(listOf("a/A", "b/B", "c/C"), tiles, bound, tasks))
    }

    @Test fun `con un'app in meno le altre si allargano`() {
        val three = arrange(area, gap, 3)
        val two = arrange(area, gap, 2)
        val tasks = listOf(task(1, "a/A", three[0]), task(3, "c/C", three[2]))
        assertEquals(listOf(3 to two[1]), moves(listOf("a/A", "c/C"), two, mapOf("a/A" to 1, "c/C" to 3), tasks))
    }

    @Test fun `lasciando un workspace si chiudono i suoi task, legati o liberi`() {
        val tasks = listOf(task(1, "a/A"), task(2, "b/B"), task(3, "c/C"), task(4, "d/D", mode = 1))
        // a legata, b libera e non legata, d solo a tutto schermo: aperta dall'utente, resta.
        assertEquals(listOf(1, 2), windowsOf(listOf("a/A", "b/B", "d/D"), mapOf("a/A" to 1), tasks))
        // Un legame a un task che non c'è più non chiude niente al suo posto, se non la finestra libera dell'app.
        assertEquals(listOf(3), windowsOf(listOf("c/C"), mapOf("c/C" to 9), tasks))
        assertEquals(emptyList<Int>(), windowsOf(emptyList(), mapOf("a/A" to 1), tasks))
    }

    @Test fun `una legata a tutto schermo si chiude lo stesso`() {
        val tasks = listOf(task(5, "a/A", mode = 1))
        assertEquals(listOf(5), windowsOf(listOf("a/A"), mapOf("a/A" to 5), tasks))
    }

    @Test fun `una finestra nascosta e lasciata stare non risulta aperta`() {
        val hidden = HiddenTask(since = 0)
        val still = task(1, "a/A").copy(active = 100)
        // Appena nascosta si sta fermando: quel movimento non conta.
        assertFalse(hidden.opened(still.copy(active = 90), now = 500))
        assertFalse(hidden.opened(still, now = 2_000))
        assertFalse(hidden.opened(still, now = 60_000))
    }

    @Test fun `una finestra nascosta che l'utente apre da una notifica si riconosce`() {
        val hidden = HiddenTask(since = 0)
        val task = task(1, "a/A").copy(active = 100)
        hidden.opened(task, now = 2_000)
        assertTrue(hidden.opened(task.copy(active = 5_000), now = 6_000))
        // Un altro launcher la riapre a tutto schermo.
        assertTrue(HiddenTask(since = 0).opened(task.copy(mode = 1), now = 100))
    }

    // Misure del tablet: avviate al posto giusto, ridimensionate 22 px più in basso.
    private val left = Tile(107, 27, 994, 1169)
    private val top = Tile(1005, 27, 1893, 592)

    @Test fun `senza scarto si chiede il riquadro com'è`() {
        assertEquals(left, Shift().ask(left))
        // La finestra arriva dove si è chiesto: lo scarto resta zero, come in emulatore.
        assertEquals(Shift(), Shift().learn(left, left, before = top, actual = left))
    }

    @Test fun `lo scarto visto si toglie dai ridimensionamenti dopo`() {
        val shift = Shift().learn(asked = left, wanted = left, before = top, actual = Tile(107, 49, 994, 1191))
        assertEquals(Shift(0, 22), shift)
        assertEquals(Tile(107, 5, 994, 1147), shift.ask(left))
        assertEquals(Tile(1005, 5, 1893, 570), shift.ask(top))
        // Con la correzione la finestra arriva giusta: lo scarto non cambia più.
        assertEquals(shift, shift.learn(shift.ask(top), top, before = left, actual = top))
    }

    @Test fun `uno scarto che cambia si aggiorna`() {
        val shift = Shift(0, 22).learn(asked = Tile(107, 5, 994, 1147), wanted = left, before = top, actual = Tile(107, 37, 994, 1179))
        assertEquals(Shift(0, 32), shift)
    }

    @Test fun `non si impara da una finestra ferma, ristretta o lontana`() {
        val shift = Shift()
        // Non si è mossa: Android la tiene lì, e uno scarto non servirebbe.
        assertEquals(shift, shift.learn(left, left, before = top, actual = top))
        // Ha cambiato misura per conto suo: un minimo dell'app, non uno scarto.
        assertEquals(shift, shift.learn(left, left, before = top, actual = Tile(107, 49, 994, 1100)))
        // Spostata di mezzo riquadro: messa altrove, non scartata.
        assertEquals(shift, shift.learn(top, top, before = left, actual = Tile(1005, 400, 1893, 965)))
    }

    @Test fun `uno scarto che non sposta niente si abbandona`() {
        // Emulatore: avviata e ridimensionata sempre 5 px più in basso, ferma lì.
        val there = Tile(107, 32, 1893, 1151)
        val wanted = Tile(107, 27, 1893, 1146)
        assertEquals(Shift(), Shift().learn(wanted, wanted, before = there, actual = there))
        // Se One UI tenesse le finestre sotto un limite: la correzione non la sposta, e lo scarto torna zero.
        val shift = Shift().learn(left, left, before = top, actual = Tile(107, 49, 994, 1191))
        val clamped = Tile(107, 49, 994, 1191)
        assertEquals(Shift(), shift.learn(shift.ask(left), left, before = clamped, actual = clamped))
    }

    @Test fun `una finestra tenuta più in basso alza il limite dei riquadri`() {
        // Emulatore con l'area sotto la barra di stato: chiesta a 27, resta intera a 32.
        val wanted = Tile(1005, 27, 1893, 581)
        val there = Tile(1005, 32, 1893, 586)
        assertEquals(32, floorOf(wanted, before = there, actual = there))
        val frame = Frame(Tile(107, 27, 1893, 1146), 8)
        assertEquals(Tile(107, 32, 1893, 1146), frame.below(32).area)
        assertEquals(frame, frame.below(20))
        // Una finestra che si è mossa, o arrivata giusta, o ristretta, non dice niente.
        assertNull(floorOf(wanted, before = Tile(107, 32, 994, 1151), actual = there))
        assertNull(floorOf(wanted, before = wanted, actual = wanted))
        // Dal quarto in basso a quello in alto, con il tablet in ritardo: non si è ancora mossa.
        val below = Tile(1016, 625, 1880, 1160)
        assertNull(floorOf(Tile(1016, 49, 1880, 584), before = below, actual = below))
        // I tasti di One UI invece la trattengono davvero.
        val held = Tile(1016, 92, 1880, 627)
        assertEquals(92, floorOf(Tile(1016, 49, 1880, 584), before = held, actual = held))
        assertNull(floorOf(wanted, before = Tile(1005, 32, 1893, 560), actual = Tile(1005, 32, 1893, 560)))
    }

    @Test fun `tre riquadri sotto il limite restano allineati`() {
        val (left, top, bottom) = Frame(Tile(107, 27, 1893, 1169), 8).below(49).arrange(3)
        assertEquals(49, left.top)
        assertEquals(49, top.top)
        assertEquals(left.bottom, bottom.bottom)
        // La barra di ogni finestra è 22 px più alta del previsto: anche quella di sotto vuole il suo spazio.
        assertEquals(top.bottom + 8 + 22, bottom.top)
    }

    @Test fun `un pavimento più in basso dell'area non la svuota`() {
        val frame = Frame(Tile(107, 27, 1893, 1173), 11)
        assertEquals(frame, frame.below(1173))
    }
}
