package dev.cornice.launcher.tiling

const val WORKSPACES = 3
/** I posti di ogni workspace. Il quarto c'è solo quando Cornice può spostare le finestre aperte. */
const val TILES = 4
/** I posti fissi, senza Shizuku. */
const val FIXED_TILES = 3

private val Empty = List<String?>(TILES) { null }

/**
 * Le app di ogni workspace, ognuna nel suo posto; null se è libero. Un'app sta in un workspace solo e, senza
 * Shizuku, non cambia mai posto: One UI non sposta una finestra già aperta. Non si salvano: ogni avvio di Cornice
 * parte con i workspace vuoti.
 */
data class Workspaces(val current: Int = 0, val slots: List<List<String?>> = List(WORKSPACES) { Empty }) {

    val shown: List<String?> get() = slots[current]
    val apps: List<List<String>> get() = slots.map { it.filterNotNull() }

    /**
     * Un'app scelta dall'elenco va sempre nel workspace attuale, nel primo posto libero; se è pieno prende
     * il posto dell'ultima. Se stava in un altro workspace, lì si libera il suo posto. [places]: quanti posti si usano.
     */
    fun open(key: String, places: Int = TILES): Workspaces {
        if (key in shown) return this
        val moved = keep { it != key }
        val free = moved.shown.take(places).indexOf(null)
        return moved.put(current, if (free >= 0) free else places - 1, key)
    }

    /**
     * Come [open] quando Cornice può spostare le finestre: quelle aperte si stringono e la nuova va in fondo, mai nel
     * posto lasciato da un'app chiusa, che può essere la metà più grande. A workspace pieno prende il posto dell'ultima.
     */
    fun append(key: String): Workspaces {
        if (key in shown) return this
        val moved = keep { it != key }
        val order = moved.shown.filterNotNull().take(TILES - 1) + key
        return moved.copy(slots = moved.slots.mapIndexed { i, apps -> if (i == current) List(TILES, order::getOrNull) else apps })
    }

    fun close(key: String) = keep { it != key }
    /** Libera tutti i posti di un workspace. */
    fun clear(index: Int) = copy(slots = slots.mapIndexed { i, apps -> if (i == index) Empty else apps })
    fun go(index: Int) = copy(current = index.coerceIn(0, WORKSPACES - 1))
    /** Resta solo quello in vista, al primo posto: senza modo di cambiare, gli altri non si raggiungerebbero più. */
    fun single() = Workspaces(slots = List(WORKSPACES) { if (it == 0) shown else Empty })
    /** Toglie le app che non sono più installate. */
    fun only(installed: Set<String>) = keep(installed::contains)

    /** Le app da avviare con il loro posto: solo queste, e per ultima quella appena scelta, che resta attiva. */
    fun launches(keys: Set<String>, chosen: String? = null): List<Pair<String, Int>> =
        shown.mapIndexedNotNull { slot, key -> key?.takeIf { it == chosen || it in keys }?.to(slot) }
            .sortedBy { (key, _) -> key == chosen }

    private fun keep(test: (String) -> Boolean) = copy(slots = slots.map { apps -> apps.map { it?.takeIf(test) } })

    private fun put(index: Int, slot: Int, key: String) = copy(
        slots = slots.mapIndexed { i, apps -> if (i == index) apps.mapIndexed { j, old -> if (j == slot) key else old } else apps },
    )
}

/** Un riquadro in pixel. Non è il Rect di Android per poterlo provare senza tablet. */
data class Tile(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** I posti, sempre gli stessi: la metà sinistra, poi i due quarti a destra. */
fun tiles(area: Tile, gap: Int, rowGap: Int = gap): List<Tile> {
    val left = area.copy(right = (area.left + area.right - gap) / 2)
    val top = Tile(left.right + gap, area.top, area.right, (area.top + area.bottom - rowGap) / 2)
    return listOf(left, top, top.copy(top = top.bottom + rowGap, bottom = area.bottom))
}
