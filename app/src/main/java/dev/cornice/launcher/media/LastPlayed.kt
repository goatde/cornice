package dev.cornice.launcher.media

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import dev.cornice.launcher.wallpaper.Seeds
import java.io.File

private const val TAG = "NowPlaying"
/** Quanto si aspetta che l'app di musica riparta da sola, prima di aprirla. */
private const val RESTART_MS = 3_000L

/**
 * L'ultimo brano ascoltato. Le app di musica chiudono la sessione dopo un po' di pausa, e senza
 * questo il riquadro resterebbe vuoto. Sta solo nella memoria privata di Cornice.
 */
class LastPlayed(
    val app: String,
    val title: String,
    val artist: String,
    val position: Long,
    val duration: Long,
    val art: ImageBitmap?,
    val seeds: Seeds?,
) {
    fun isSame(other: LastPlayed) = app == other.app && title == other.title && artist == other.artist

    companion object {
        private var current: LastPlayed? = null
        private var read = false

        private fun prefs(context: Context) = context.getSharedPreferences("last_played", Context.MODE_PRIVATE)
        private fun cover(context: Context) = File(context.filesDir, "last_cover.jpg")

        @Synchronized
        fun get(context: Context): LastPlayed? {
            if (read) return current
            read = true
            val prefs = prefs(context)
            val title = prefs.getString("title", null) ?: return null
            val image = if (prefs.getBoolean("art", false)) BitmapFactory.decodeFile(cover(context).path)?.asImageBitmap() else null
            current = LastPlayed(
                prefs.getString("app", "").orEmpty(), title, prefs.getString("artist", "").orEmpty(),
                prefs.getLong("position", 0), prefs.getLong("duration", 0),
                image, image?.asAndroidBitmap()?.let(::coverSeeds),
            )
            return current
        }

        /** La copertina si riscrive solo quando cambia: gli altri avvisi spostano appena la posizione. */
        @Synchronized
        fun keep(context: Context, next: LastPlayed) {
            val before = get(context)
            current = next
            val newCover = next.art != null && (before?.isSame(next) != true || before.art !== next.art)
            val saved = if (newCover) writeCover(context, next.art.asAndroidBitmap()) else next.art != null
            prefs(context).edit {
                putString("app", next.app)
                putString("title", next.title)
                putString("artist", next.artist)
                putLong("position", next.position)
                putLong("duration", next.duration)
                putBoolean("art", saved)
            }
        }

        private fun writeCover(context: Context, bitmap: Bitmap): Boolean = try {
            // Prima accanto e poi al suo posto: un file a metà non resta mai.
            val draft = File(context.filesDir, "last_cover.tmp")
            draft.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } && draft.renameTo(cover(context))
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Copertina non salvata: ${e.javaClass.simpleName}")
            false
        }
    }
}

/** Apre l'app di musica, per quelle che non dicono quale schermata aprire. */
fun openPlayer(context: Context, app: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(app) ?: return
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * Fa ripartire la musica a sessione chiusa, come il tasto delle cuffie: Android sveglia l'ultima app
 * che ha suonato. Se non risponde la si apre, ma non da bloccato.
 */
fun resumePlayer(context: Context, app: String) {
    val audio = context.getSystemService(AudioManager::class.java)
    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
    Handler(Looper.getMainLooper()).postDelayed({
        val started = runCatching {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(MediaAccess.component(context)).any { it.metadata != null }
        }.getOrDefault(false)
        if (!started && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) openPlayer(context, app)
    }, RESTART_MS)
}
