package dev.cornice.launcher.media

import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import dev.cornice.launcher.R
import dev.cornice.launcher.apps.toGlyph
import dev.cornice.launcher.wallpaper.Seeds
import dev.cornice.launcher.wallpaper.extractSeeds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private const val TAG = "NowPlaying"
private const val ICON_PX = 96
private const val ART_PX = 1200
private const val SEED_PX = 64

/**
 * Non legge nessuna notifica: nel manifest sono escluse tutte. Serve perché Android fa vedere cosa
 * suonano le altre app solo a chi ha l'accesso alle notifiche.
 */
class MediaAccess : NotificationListenerService() {
    companion object {
        fun component(context: Context) = ComponentName(context, MediaAccess::class.java)
    }
}

sealed interface MediaStatus {
    /** Manca l'accesso, che si concede nelle impostazioni di Android. */
    data object NoAccess : MediaStatus
    /** Mai sentito niente da quando c'è Cornice. Dopo, resta l'ultimo brano. */
    data object Silent : MediaStatus
    class Active(val track: Track) : MediaStatus
}

/** A che punto è il brano. La posizione tra un avviso e l'altro si calcola, non la si chiede. */
data class Playhead(val position: Long, val updatedAt: Long, val speed: Float, val playing: Boolean, val duration: Long) {
    fun at(now: Long): Long {
        val moved = if (playing) ((now - updatedAt) * speed).toLong() else 0
        return (position + moved).coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
    }

    fun progress(now: Long): Float = if (duration > 0) at(now).toFloat() / duration else 0f
}

/** Un tasto che l'app aggiunge ai soliti, come "mi piace" o "ripeti". */
class ExtraAction(val name: String, val icon: ImageBitmap, val run: () -> Unit)

class Track(
    val title: String,
    val artist: String,
    val app: String,
    val appGlyph: ImageBitmap?,
    val art: ImageBitmap?,
    /** I colori della copertina. */
    val seeds: Seeds?,
    val playhead: Playhead,
    val canSeek: Boolean,
    val canPrevious: Boolean,
    val canNext: Boolean,
    val extras: List<ExtraAction>,
    val output: String,
    /** Null per l'ultimo brano ascoltato, quando l'app ha già chiuso la sessione. */
    private val controller: MediaController?,
    private val resume: () -> Unit,
    private val launch: () -> Unit,
) {
    private val controls get() = controller?.transportControls

    fun toggle() {
        val controls = controls ?: return resume()
        if (playhead.playing) controls.pause() else controls.play()
    }

    fun previous() = controls?.skipToPrevious() ?: Unit
    fun next() = controls?.skipToNext() ?: Unit
    fun seek(fraction: Float) = controls?.seekTo((playhead.duration * fraction).toLong()) ?: Unit

    /** Apre l'app che sta suonando. */
    fun open() {
        // Spotify, per esempio, non la dichiara.
        val intent = controller?.sessionActivity ?: return launch()
        val mode = if (Build.VERSION.SDK_INT >= 36) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else {
            @Suppress("DEPRECATION")
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        try {
            intent.send(ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle())
        } catch (_: PendingIntent.CanceledException) {
            // L'app si è chiusa nel frattempo.
        }
    }
}

/** Quello che arriva dai callback, prima di leggere immagini e icone fuori dal thread principale. */
private class Snapshot(val controller: MediaController?, val state: PlaybackState?, val metadata: MediaMetadata?, val version: Int)

private class Artwork(val version: Int, val token: MediaSession.Token, val image: ImageBitmap?, val seeds: Seeds?)

/** Cosa sta suonando sul tablet, finché qualcuno guarda. */
fun nowPlaying(context: Context): Flow<MediaStatus> {
    val app = context.applicationContext
    val audio = app.getSystemService(AudioManager::class.java)
    val glyphs = HashMap<String, ImageBitmap?>()
    var artwork: Artwork? = null
    // Fuori dal flusso come [artwork]: ripartendo da zero a ogni ritorno, darebbe a un brano la copertina di prima.
    var version = 0

    return callbackFlow {
        val component = MediaAccess.component(app)
        if (!app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val sessions = app.getSystemService(MediaSessionManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val watched = LinkedHashMap<MediaController, MediaController.Callback>()

        fun publish() {
            // Chi suona adesso; se è tutto in pausa, la sessione usata per ultima.
            // Una sessione senza titolo è un'app che si sta chiudendo o non ha ancora scelto cosa suonare.
            val ready = watched.keys.filter { it.metadata?.let(::titleOf).orEmpty().isNotEmpty() }
            val controller = ready.firstOrNull { it.playbackState?.state?.let(::isPlaying) == true } ?: ready.firstOrNull()
            trySend(Snapshot(controller, controller?.playbackState, controller?.metadata, version))
        }

        fun watch(controllers: List<MediaController>) {
            watched.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
            watched.clear()
            controllers.forEach { controller ->
                val callback = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
                    override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = publish()
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        version++
                        publish()
                    }
                }
                controller.registerCallback(callback, main)
                watched[controller] = callback
            }
            version++
            publish()
        }

        val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }
        val onDevices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = publish()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = publish()
        }
        try {
            sessions.addOnActiveSessionsChangedListener(onSessions, component, main)
            watch(sessions.getActiveSessions(component))
            audio.registerAudioDeviceCallback(onDevices, main)
        } catch (e: SecurityException) {
            // Accesso tolto proprio adesso.
            Log.w(TAG, "Sessioni non leggibili: ${e.javaClass.simpleName}")
            trySend(null)
        }
        awaitClose {
            sessions.removeOnActiveSessionsChangedListener(onSessions)
            audio.unregisterAudioDeviceCallback(onDevices)
            watched.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        }
    }.flowOn(Dispatchers.Main.immediate).conflate().map { snapshot -> // I callback arrivano lì: anche il primo giro.
        if (snapshot == null) return@map MediaStatus.NoAccess
        val controller = snapshot.controller ?: return@map resting(app)
        val metadata = snapshot.metadata ?: return@map resting(app)
        val art = artwork?.takeIf { it.version == snapshot.version && it.token == controller.sessionToken }
            ?: loadArt(app, metadata).let { (image, seeds) ->
                Artwork(snapshot.version, controller.sessionToken, image, seeds).also { artwork = it }
            }
        val state = snapshot.state
        val actions = state?.actions ?: 0
        val name = controller.packageName
        val title = titleOf(metadata)
        val artist = metadata.text(
            MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
        )
        val playhead = Playhead(
            position = state?.position ?: 0,
            updatedAt = state?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            speed = state?.playbackSpeed ?: 1f,
            playing = state != null && isPlaying(state.state),
            duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
        )
        LastPlayed.keep(
            app,
            LastPlayed(
                name, title, artist, playhead.at(SystemClock.elapsedRealtime()), playhead.duration, art.image, art.seeds,
            ),
        )
        MediaStatus.Active(
            Track(
                title = title,
                artist = artist,
                app = labelOf(app, name),
                appGlyph = glyphs.getOrPut(name) { glyphOf(app, name) },
                art = art.image,
                seeds = art.seeds,
                playhead = playhead,
                canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
                canPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
                extras = state?.customActions.orEmpty().mapNotNull { action ->
                    val image = glyphs.getOrPut("$name/${action.icon}") {
                        runCatching {
                            Icon.createWithResource(name, action.icon).loadDrawable(app)?.toBitmap(ICON_PX, ICON_PX)?.asImageBitmap()
                        }.getOrNull()
                    } ?: return@mapNotNull null
                    ExtraAction(action.name.toString(), image) {
                        controller.transportControls.sendCustomAction(action, action.extras)
                    }
                },
                output = outputName(app, audio, controller),
                controller = controller,
                resume = {},
                launch = { openPlayer(app, name) },
            ),
        )
    }.flowOn(Dispatchers.Default)
}

/** L'ultimo brano, fermo dov'era: ha la copertina e il tasto per riprendere, ma nient'altro da comandare. */
private fun resting(context: Context): MediaStatus {
    val last = LastPlayed.get(context) ?: return MediaStatus.Silent
    return MediaStatus.Active(
        Track(
            title = last.title,
            artist = last.artist,
            app = labelOf(context, last.app),
            appGlyph = glyphOf(context, last.app),
            art = last.art,
            seeds = last.seeds,
            playhead = Playhead(last.position, 0, 0f, playing = false, last.duration),
            canSeek = false,
            canPrevious = false,
            canNext = false,
            extras = emptyList(),
            output = outputName(context, context.getSystemService(AudioManager::class.java), null),
            controller = null,
            resume = { resumePlayer(context, last.app) },
            launch = { openPlayer(context, last.app) },
        ),
    )
}

private fun labelOf(context: Context, app: String): String = runCatching {
    context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(app, 0)).toString()
}.getOrDefault("")

private fun glyphOf(context: Context, app: String): ImageBitmap? =
    runCatching { context.packageManager.getApplicationIcon(app).toGlyph(ICON_PX).asImageBitmap() }.getOrNull()

private fun titleOf(metadata: MediaMetadata) =
    metadata.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE)

private fun isPlaying(state: Int) = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING ||
    state == PlaybackState.STATE_CONNECTING

private fun MediaMetadata.text(vararg keys: String): String =
    keys.firstNotNullOfOrNull { getText(it)?.toString()?.takeIf(String::isNotBlank) }.orEmpty()

/** Dove si sente la musica. Con Spotify Connect e simili non è il tablet, e il nome non si sa. */
private fun outputName(context: Context, audio: AudioManager, controller: MediaController?): String {
    if (controller?.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) return context.getString(R.string.output_other)
    val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    val device = audio.getAudioDevicesForAttributes(media).firstOrNull() ?: return context.getString(R.string.output_tablet)
    return when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> context.getString(R.string.output_tablet)
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> context.getString(R.string.output_headphones)
        else -> device.productName?.toString()?.takeIf(String::isNotBlank) ?: context.getString(R.string.output_other)
    }
}

fun coverSeeds(bitmap: Bitmap): Seeds? {
    val pixels = IntArray(SEED_PX * SEED_PX)
    bitmap.scale(SEED_PX, SEED_PX).getPixels(pixels, 0, SEED_PX, 0, 0, SEED_PX, SEED_PX)
    return extractSeeds(pixels)
}

private fun loadArt(context: Context, metadata: MediaMetadata): Pair<ImageBitmap?, Seeds?> = try {
    val keys = listOf(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    val uris = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
    )
    val bitmap = keys.firstNotNullOfOrNull(metadata::getBitmap)
        // Solo immagini già sul tablet: Cornice non ha il permesso di rete.
        ?: uris.firstNotNullOfOrNull { key ->
            metadata.getString(key)?.let(Uri::parse)?.takeIf { it.scheme == "content" }?.let { uri ->
                Icon.createWithContentUri(uri).loadDrawable(context)?.toBitmap()
            }
        }
    if (bitmap == null) {
        null to null
    } else {
        val fit = minOf(1f, ART_PX.toFloat() / maxOf(bitmap.width, bitmap.height))
        // Nella memoria normale: da quella della GPU i pixel non si leggono.
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val image = if (fit < 1f) {
            soft.scale((soft.width * fit).toInt().coerceAtLeast(1), (soft.height * fit).toInt().coerceAtLeast(1))
        } else {
            soft
        }
        image.asImageBitmap() to coverSeeds(soft)
    }
} catch (e: Exception) {
    Log.w(TAG, "Copertina non letta: ${e.javaClass.simpleName}")
    null to null
}
