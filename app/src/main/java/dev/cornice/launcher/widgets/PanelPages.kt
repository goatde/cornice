package dev.cornice.launcher.widgets

/** Quanti widget stanno in una pagina del pannello. */
const val PAGE_LIMIT = 4

/**
 * Le pagine del pannello. Le celle qui non sono una griglia: la colonna è la pagina e la riga il
 * posto nella pagina, così bastano lo stesso archivio e lo stesso file di configurazione della Home.
 * Un widget senza celle, com'erano tutti fino alla 0.5.0, ha una pagina sua.
 */
fun pagesOf(widgets: List<PlacedWidget>): List<List<PlacedWidget>> {
    val (placed, loose) = widgets.partition { it.cells != null }
    return placed.groupBy { it.cells!!.col }.toSortedMap().values
        .flatMap { page -> page.sortedBy { it.cells!!.row }.chunked(PAGE_LIMIT) } + loose.map(::listOf)
}

/** Riscrive le celle secondo le pagine, senza lasciare buchi. */
fun flatten(pages: List<List<PlacedWidget>>): List<PlacedWidget> =
    pages.filter { it.isNotEmpty() }.flatMapIndexed { page, widgets ->
        widgets.mapIndexed { place, widget -> widget.copy(cells = Cells(page, place, 1, 1)) }
    }

/** Aggiunge alla pagina [page], o a una nuova in fondo se non c'è o è piena. */
fun List<List<PlacedWidget>>.adding(widget: PlacedWidget, page: Int?): List<List<PlacedWidget>> =
    if (page == null || page !in indices || this[page].size >= PAGE_LIMIT) this + listOf(listOf(widget))
    else mapIndexed { i, widgets -> if (i == page) widgets + widget else widgets }

fun List<List<PlacedWidget>>.swapping(a: Int, b: Int): List<List<PlacedWidget>> {
    val all = flatten()
    val first = all.find { it.id == a } ?: return this
    val second = all.find { it.id == b } ?: return this
    return map { page -> page.map { if (it.id == a) second else if (it.id == b) first else it } }
}

/** Sposta un widget in una pagina sua, subito dopo quella in cui era. */
fun List<List<PlacedWidget>>.separating(id: Int): List<List<PlacedWidget>> = flatMap { page ->
    val widget = page.find { it.id == id }
    if (widget == null || page.size == 1) listOf(page) else listOf(page - widget, listOf(widget))
}

/** Porta un widget nella pagina prima della sua, se c'è posto. */
fun List<List<PlacedWidget>>.joining(id: Int): List<List<PlacedWidget>> {
    val from = indexOfFirst { page -> page.any { it.id == id } }
    if (from < 1 || this[from - 1].size >= PAGE_LIMIT) return this
    val widget = this[from].first { it.id == id }
    return mapIndexed { i, page ->
        when (i) {
            from - 1 -> page + widget
            from -> page - widget
            else -> page
        }
    }.filter { it.isNotEmpty() }
}

/** Un riquadro della pagina, in dp. */
data class Slot(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun contains(px: Float, py: Float) = px >= x && px < x + width && py >= y && py < y + height
}

/**
 * I posti di [count] widget in un'area di [width] per [height] dp. Due si dividono il lato lungo,
 * tre stanno due sopra e uno sotto, quattro in un quadrato.
 */
fun slots(count: Int, width: Float, height: Float, gap: Float = WidgetGrid.GAP): List<Slot> {
    if (count <= 0) return emptyList()
    val halfW = (width - gap) / 2
    val halfH = (height - gap) / 2
    val below = halfH + gap
    val beside = halfW + gap
    return when (count) {
        1 -> listOf(Slot(0f, 0f, width, height))
        2 -> if (height >= width) listOf(Slot(0f, 0f, width, halfH), Slot(0f, below, width, halfH))
        else listOf(Slot(0f, 0f, halfW, height), Slot(beside, 0f, halfW, height))
        3 -> listOf(Slot(0f, 0f, halfW, halfH), Slot(beside, 0f, halfW, halfH), Slot(0f, below, width, halfH))
        else -> listOf(
            Slot(0f, 0f, halfW, halfH), Slot(beside, 0f, halfW, halfH),
            Slot(0f, below, halfW, halfH), Slot(beside, below, halfW, halfH),
        )
    }
}
