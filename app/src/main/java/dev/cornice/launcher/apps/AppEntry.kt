package dev.cornice.launcher.apps

import android.content.ComponentName
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import java.text.Normalizer

@Immutable
data class AppEntry(
    val component: ComponentName,
    val label: String,
    val icon: ImageBitmap,
    /** Sagoma bianca dell'icona, da colorare con il tema. */
    val glyph: ImageBitmap,
) {
    val key: String = component.flattenToString()
    val searchKey: String = label.normalized()
}

private val diacritics = Regex("\\p{Mn}+")

fun String.normalized(): String =
    Normalizer.normalize(lowercase().trim(), Normalizer.Form.NFD).replace(diacritics, "")

/**
 * Posizione nei risultati: 0 se il nome inizia con la query, 1 se lo fa una sua parola,
 * 2 se la contiene, null se non c'entra. Entrambi gli argomenti già normalizzati.
 */
fun searchRank(name: String, query: String): Int? = when {
    name.startsWith(query) -> 0
    name.split(' ', '-', '.').any { it.startsWith(query) } -> 1
    name.contains(query) -> 2
    else -> null
}

fun List<AppEntry>.search(query: String): List<AppEntry> {
    val q = query.normalized()
    if (q.isEmpty()) return this
    return mapNotNull { app -> searchRank(app.searchKey, q)?.let { it to app } }
        .sortedBy { it.first }
        .map { it.second }
}
