package dev.cornice.launcher.wallpaper

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val TAG = "Wallpapers"
private const val THUMB_PX = 320
private const val SEED_PX = 96
private const val THUMB_CACHE_BYTES = 24 * 1024 * 1024

@Immutable
data class Wallpaper(val uri: Uri, val name: String)

/** Gli sfondi di una cartella scelta dall'utente, letta senza chiedere accesso a tutte le foto. */
class WallpaperRepository(private val context: Context) {

    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("wallpapers", Context.MODE_PRIVATE)
    private val thumbnails = object : LruCache<Uri, ImageBitmap>(THUMB_CACHE_BYTES) {
        override fun sizeOf(key: Uri, value: ImageBitmap) = value.width * value.height * 4
    }
    private val decoders = Semaphore(2)

    var folder: Uri? = prefs.getString("folder", null)?.toUri()
        private set

    /** L'ultimo sfondo messo da Cornice. Se poi lo cambi altrove, qui non si sa. */
    var current: Uri? = prefs.getString("current", null)?.toUri()
        private set

    /** A selettore chiuso le anteprime non servono: su un tablet con poca RAM la occuperebbero per niente. */
    fun forgetThumbnails() = thumbnails.evictAll()

    fun useFolder(uri: Uri) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        resolver.takePersistableUriPermission(uri, read)
        folder?.takeIf { it != uri }?.let { old ->
            try {
                resolver.releasePersistableUriPermission(old, read)
            } catch (_: SecurityException) {
                // Permesso già perso: non c'è niente da restituire.
            }
        }
        folder = uri
        prefs.edit { putString("folder", uri.toString()) }
    }

    /** Le immagini della cartella in ordine di nome, o null se non è più leggibile. */
    suspend fun list(): List<Wallpaper>? = withContext(Dispatchers.IO) {
        val tree = folder ?: return@withContext null
        try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree),
            )
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
            resolver.query(children, columns, null, null, null)?.use { rows ->
                buildList {
                    while (rows.moveToNext()) {
                        val mime = rows.getString(2).orEmpty()
                        // ImageDecoder non legge gli SVG.
                        if (!mime.startsWith("image/") || mime == "image/svg+xml") continue
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0))
                        add(Wallpaper(uri, rows.getString(1).orEmpty().substringBeforeLast('.')))
                    }
                }.sortedBy { it.name.lowercase() }
            }
        } catch (e: Exception) {
            // Cartella cancellata, scheda tolta o permesso perso dopo un ripristino.
            Log.w(TAG, "Cartella non leggibile: ${e.javaClass.simpleName}")
            null
        }
    }

    suspend fun thumbnail(wallpaper: Wallpaper): ImageBitmap? =
        thumbnails[wallpaper.uri] ?: withContext(Dispatchers.IO) {
            decoders.withPermit {
                try {
                    val source = ImageDecoder.createSource(resolver, wallpaper.uri)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        val (w, h) = info.size.width.toFloat() to info.size.height.toFloat()
                        // Il lato corto a THUMB_PX, ma un'immagine lunghissima resta comunque piccola.
                        val scale = minOf(THUMB_PX / minOf(w, h), THUMB_PX * 4 / maxOf(w, h))
                        if (scale < 1f) {
                            decoder.setTargetSize(
                                (info.size.width * scale).toInt().coerceAtLeast(1),
                                (info.size.height * scale).toInt().coerceAtLeast(1),
                            )
                        }
                    }.asImageBitmap().also { thumbnails.put(wallpaper.uri, it) }
                } catch (e: Exception) {
                    Log.w(TAG, "Anteprima non riuscita: ${e.javaClass.simpleName}")
                    null
                } catch (_: OutOfMemoryError) {
                    Log.w(TAG, "Anteprima troppo grande")
                    null
                }
            }
        }

    private fun seedsOf(wallpaper: Wallpaper): Seeds? {
        val source = ImageDecoder.createSource(resolver, wallpaper.uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            // Nella memoria normale: da quella della GPU i pixel non si leggono.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(SEED_PX, SEED_PX)
        }
        val pixels = IntArray(SEED_PX * SEED_PX)
        bitmap.getPixels(pixels, 0, SEED_PX, 0, 0, SEED_PX, SEED_PX)
        return extractSeeds(pixels)
    }

    /** Cambia lo sfondo della Home e, se [lockToo], anche quello della schermata di blocco. */
    suspend fun apply(wallpaper: Wallpaper, lockToo: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val seeds = seedsOf(wallpaper)
            val id = resolver.openInputStream(wallpaper.uri)?.use {
                WallpaperManager.getInstance(context).setStream(it, null, true, WallpaperManager.FLAG_SYSTEM)
            } ?: 0
            if (id == 0) return@withContext false
            // A parte: se il blocco rifiuta lo sfondo, quello della Home resta valido.
            if (lockToo) {
                try {
                    resolver.openInputStream(wallpaper.uri)?.use {
                        WallpaperManager.getInstance(context).setStream(it, null, true, WallpaperManager.FLAG_LOCK)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Sfondo del blocco non impostato: ${e.javaClass.simpleName}")
                }
            }
            if (seeds != null) WallpaperPalette.set(context, id, seeds)
            current = wallpaper.uri
            prefs.edit { putString("current", wallpaper.uri.toString()) }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Sfondo non impostato: ${e.javaClass.simpleName}")
            false
        } catch (_: OutOfMemoryError) {
            Log.w(TAG, "Sfondo troppo grande")
            false
        }
    }
}
