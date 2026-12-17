package dev.cornice.launcher.wallpaper

import android.app.WallpaperManager
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * I colori dello sfondo attuale. Li ricava Cornice perché One UI tiene ferma la tavolozza scelta
 * nelle impostazioni, anche quando lo sfondo cambia.
 */
object WallpaperPalette {

    private val lock = Mutex()
    private val _seeds = MutableStateFlow<Seeds?>(null)

    /** null finché non si sa: in quel caso vale la palette di sistema. */
    val seeds: StateFlow<Seeds?> = _seeds.asStateFlow()

    private fun prefs(context: Context) = context.getSharedPreferences("palette", Context.MODE_PRIVATE)

    /** Gli ultimi colori usati, subito, così all'avvio non si vede il cambio. */
    fun restore(context: Context) {
        if (_seeds.value != null) return
        val prefs = prefs(context)
        if (prefs.contains("accent")) _seeds.value = Seeds(prefs.getInt("accent", 0), prefs.getInt("base", 0))
    }

    /** Dopo uno sfondo messo da Cornice, con i colori presi dall'immagine intera. */
    suspend fun set(context: Context, wallpaperId: Int, seeds: Seeds) = lock.withLock {
        save(context, wallpaperId, seeds)
    }

    /**
     * Se lo sfondo è cambiato altrove riparte dai tre colori che ne dà Android, anche quando cambiano
     * quelli di uno sfondo animato. Senza colori torna la palette di sistema.
     */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            val manager = WallpaperManager.getInstance(context)
            val id = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            // Quelli messi da Cornice vengono dall'immagine intera: sono migliori, si tengono.
            if (id == prefs(context).getInt("wallpaper", -1)) return@withLock
            val colors = manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            if (colors == null) {
                prefs(context).edit { clear() }
                _seeds.value = null
                return@withLock
            }
            // In ordine di diffusione: ripeterli ne riproduce il peso.
            val pixels = listOfNotNull(
                colors.primaryColor to 6,
                colors.secondaryColor?.let { it to 3 },
                colors.tertiaryColor?.let { it to 1 },
            ).flatMap { (color, times) -> List(times) { color.toArgb() } }
            extractSeeds(pixels.toIntArray())?.let { save(context, wallpaperId = -1, it) }
        }
    }

    /** [wallpaperId] vale -1 per i colori approssimati, che si ricalcolano a ogni avviso. */
    private fun save(context: Context, wallpaperId: Int, seeds: Seeds) {
        prefs(context).edit {
            putInt("wallpaper", wallpaperId)
            putInt("accent", seeds.accent)
            putInt("base", seeds.base)
        }
        _seeds.value = seeds
    }
}
