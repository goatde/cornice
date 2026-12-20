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

/** Un widget in coda come testo: la coda deve sopravvivere all'Activity, che Android può chiudere. */
fun encodeSaved(widget: SavedWidget) = "${widget.provider}|${widget.cells?.let(::formatCells) ?: "-"}"

fun decodeSaved(text: String): SavedWidget? {
    val provider = text.substringBeforeLast('|', "")
    return if (provider.isEmpty()) null else SavedWidget(provider, parseCells(text.substringAfterLast('|')))
}
