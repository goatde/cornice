package dev.cornice.launcher.widgets

import dev.cornice.launcher.config.SavedWidget

/**
 * I widget di un file che qui mancano ancora. Le copie si contano: se il file ne ha due e qui ce n'è
 * una, ne manca una.
 */
fun missing(saved: List<SavedWidget>, present: List<String>): List<SavedWidget> {
    val left = present.toMutableList()
    return saved.filterNot { left.remove(it.provider) }
}

/**
 * I widget da scrivere nel file: quelli presenti, più quelli di un ripristino la cui app non è ancora installata
 * ([absent]). Senza, il primo salvataggio li cancellerebbe dal file da cui venivano. Un posto ormai occupato si perde.
 */
fun withAbsent(present: List<SavedWidget>, absent: List<SavedWidget>): List<SavedWidget> =
    present + missing(absent, present.map { it.provider }).map { widget ->
        val taken = widget.cells?.let { cells -> present.any { it.cells?.overlaps(cells) == true } } == true
        if (taken) widget.copy(cells = null) else widget
    }

/** Un widget in coda come testo: la coda deve sopravvivere all'Activity, che Android può chiudere. */
fun encodeSaved(widget: SavedWidget) = "${widget.provider}|${widget.cells?.let(::formatCells) ?: "-"}"

fun decodeSaved(text: String): SavedWidget? {
    val provider = text.substringBeforeLast('|', "")
    return if (provider.isEmpty()) null else SavedWidget(provider, parseCells(text.substringAfterLast('|')))
}
