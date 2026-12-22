package dev.cornice.launcher.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.MediaRouter2
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cornice.launcher.R
import dev.cornice.launcher.media.MediaAccess
import dev.cornice.launcher.media.MediaStatus
import dev.cornice.launcher.media.Playhead
import dev.cornice.launcher.media.Track
import dev.cornice.launcher.media.nowPlaying
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

private const val WAVE_PERIOD_MS = 1_600L
/** Come l'anello del timer: circa 30 disegni al secondo bastano. */
private const val WAVE_PAUSE_MS = 24L

/** Vero quando le finestre delle app coprono la Home: un'animazione che non si vede toglie CPU a loro. */
val LocalCovered = compositionLocalOf { false }

/** Cosa sta suonando, con la copertina a tutto riquadro, come il lettore di Android. */
@Composable
fun NowPlayingTile(unlocked: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val updates = remember(context) { nowPlaying(context) }
    val status by updates.collectAsStateWithLifecycle(null)
    Box(
        modifier.clip(RoundedCornerShape(CornerSize)).background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        when (val now = status) {
            null -> Unit
            MediaStatus.NoAccess -> Notice(stringResource(R.string.media_access_why)) { small ->
                if (unlocked) FilledTonalButton(onClick = { openAccess(context) }) {
                    Text(if (small) stringResource(R.string.allow) else stringResource(R.string.allow_access))
                } else {
                    Text(stringResource(R.string.unlock_to_allow), style = MaterialTheme.typography.bodyMedium)
                }
            }
            MediaStatus.Silent -> Silence()
            is MediaStatus.Active -> Player(now.track, unlocked)
        }
    }
}

private fun openAccess(context: Context) {
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, MediaAccess.component(context).flattenToString(),
    )
    try {
        context.startActivity(detail)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}

/** Nei riquadri piccoli della Home l'icona lascia il posto al tasto, che deve restare intero. */
@Composable
private fun Notice(text: String, action: (@Composable (Boolean) -> Unit)? = null) = BoxWithConstraints(
    contentAlignment = Alignment.Center,
) {
    val small = maxWidth < 300.dp || maxHeight < 260.dp
    Column(
        Modifier.padding(if (small) 12.dp else 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (small) 8.dp else 12.dp),
    ) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        if (!small || action == null) Icon(painterResource(R.drawable.ic_music), null, Modifier.size(32.dp), tint = muted)
        Text(
            text,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.run { if (small) bodySmall else bodyLarge },
            color = muted,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
        action?.invoke(small)
    }
}

/** Solo finché non si è mai ascoltato niente. */
@Composable
private fun Silence() = Box(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer),
    contentAlignment = Alignment.Center,
) {
    Column(
        Modifier.padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val color = MaterialTheme.colorScheme.onPrimaryContainer
        Icon(painterResource(R.drawable.ic_music), null, Modifier.size(40.dp), tint = color)
        Text(stringResource(R.string.start_music), style = MaterialTheme.typography.titleMedium, color = color, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Player(track: Track, unlocked: Boolean) {
    val context = LocalContext.current
    // I tasti prendono i colori dalla copertina, non dallo sfondo.
    val fallback = MaterialTheme.colorScheme
    val colors = remember(track.seeds, fallback) { track.seeds?.let { colorScheme(it, dark = true) } ?: fallback }
    if (track.art != null) {
        Image(track.art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
        // Senza copertina un colore del tema, non un riquadro nero.
        Box(Modifier.fillMaxSize().background(colors.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_music), null, Modifier.size(96.dp), tint = colors.primary.copy(alpha = 0.5f))
        }
    }
    // Il testo bianco si deve leggere anche su una copertina chiara.
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.4f to Color.Black.copy(alpha = 0.4f), 1f to Color.Black.copy(alpha = 0.8f)),
        ),
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Due celle della Home sono larghe ma basse: lì le misure grandi non ci stanno.
        val wide = maxWidth > 420.dp && maxHeight >= 260.dp
        val narrow = maxWidth < 260.dp
        val lines = if (maxHeight < 220.dp) 1 else 2
        Column(Modifier.fillMaxSize().padding(if (wide) 24.dp else 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .clickable(enabled = unlocked, onClickLabel = stringResource(R.string.open_app, track.app), onClick = track::open),
                ) {
                    track.appGlyph?.let { Icon(BitmapPainter(it), track.app, Modifier.fillMaxSize(), tint = colors.onPrimary) }
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier
                        .padding(start = 8.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .clickable(enabled = unlocked, onClickLabel = stringResource(R.string.change_output)) {
                            runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_tablet), track.output.takeIf { narrow }, Modifier.size(18.dp), tint = colors.onPrimary)
                    if (!narrow) Text(
                        track.output,
                        Modifier.widthIn(max = 160.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.run { if (wide) headlineSmall else titleMedium },
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = lines,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track.artist,
                        style = MaterialTheme.typography.run { if (wide) titleMedium else bodyMedium },
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // In pausa il tasto si arrotonda, come in Android.
                val corner by animateDpAsState(if (track.playhead.playing) 22.dp else 34.dp, label = "corner")
                Box(
                    Modifier
                        .size(width = if (wide) 92.dp else 68.dp, height = if (wide) 68.dp else 56.dp)
                        .clip(RoundedCornerShape(corner))
                        .background(colors.primary)
                        .clickable(onClick = track::toggle),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(if (track.playhead.playing) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (track.playhead.playing) stringResource(R.string.pause) else stringResource(R.string.resume),
                        Modifier.size(28.dp),
                        tint = colors.onPrimary,
                    )
                }
            }
            Spacer(Modifier.height(if (wide) 16.dp else 4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val first = track.extras.firstOrNull()
                if (first != null) RoundButton(BitmapPainter(first.icon), first.name, first.run)
                if (track.canPrevious && (wide || first == null)) {
                    RoundButton(painterResource(R.drawable.ic_previous), stringResource(R.string.previous), track::previous)
                }
                WavyProgress(track.playhead, track.canSeek, track::seek, Modifier.weight(1f).padding(horizontal = 8.dp))
                if (track.canNext) RoundButton(painterResource(R.drawable.ic_next), stringResource(R.string.next), track::next)
                track.extras.drop(1).take(if (wide) 3 else 0).forEach { RoundButton(BitmapPainter(it.icon), it.name, it.run) }
            }
        }
    }
}

@Composable
private fun RoundButton(painter: Painter, name: String, onClick: () -> Unit) =
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Icon(painter, contentDescription = name, Modifier.size(26.dp), tint = Color.White)
    }

/** La barra del brano: ondulata e in movimento fin dove si è ascoltato, dritta per il resto. */
@Composable
private fun WavyProgress(playhead: Playhead, canSeek: Boolean, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val current by rememberUpdatedState(playhead)
    val seek by rememberUpdatedState(onSeek)
    var dragged by remember { mutableStateOf<Float?>(null) }
    var phase by remember { mutableFloatStateOf(0f) }
    val height by animateFloatAsState(if (playhead.playing) 1f else 0f, label = "wave")
    val covered = LocalCovered.current
    LaunchedEffect(playhead.playing, covered) {
        if (!playhead.playing || covered) return@LaunchedEffect
        while (true) {
            withFrameMillis { phase = (it % WAVE_PERIOD_MS).toFloat() / WAVE_PERIOD_MS }
            delay(WAVE_PAUSE_MS)
        }
    }
    val path = remember { Path() }
    val cache = remember { WaveCache() }
    val layer = rememberGraphicsLayer()
    val input = if (!canSeek || playhead.duration <= 0) Modifier else Modifier
        .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { dragged = (it.x / size.width).coerceIn(0f, 1f) },
                onDragEnd = {
                    dragged?.let(seek)
                    dragged = null
                },
                onDragCancel = { dragged = null },
            ) { change, _ ->
                change.consume()
                dragged = (change.position.x / size.width).coerceIn(0f, 1f)
            }
        }
    val description = stringResource(R.string.track_progress)
    // Un livello suo: l'onda in movimento non fa ridisegnare il resto della Home.
    Canvas(modifier.height(44.dp).fillMaxWidth().then(input).graphicsLayer().semantics { contentDescription = description }) {
        val line = 3.5.dp.toPx()
        val length = 28.dp.toPx()
        val amplitude = 3.dp.toPx()
        val middle = size.height / 2
        val end = size.width * (dragged ?: current.progress(SystemClock.elapsedRealtime()))
        val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(Color.White.copy(alpha = 0.35f), Offset(end, middle), Offset(size.width, middle), line, StrokeCap.Round)
        if (height == 1f && end > length) {
            // A onda piena il tratto centrale è sempre la stessa onda, spostata: sta in un livello disegnato una
            // volta sola, largo un'onda in più, e a ogni fotogramma si sposta soltanto.
            if (cache.size != size) {
                cache.size = size
                cache.wave.rewind()
                var x = 0f
                cache.wave.moveTo(x, middle)
                while (x < size.width + length * 2) {
                    x += 2f
                    cache.wave.lineTo(x, middle + amplitude * sin(x / length * 2 * PI.toFloat()))
                }
                layer.compositingStrategy = CompositingStrategy.Offscreen
                layer.record(IntSize(ceil(size.width + length * 2).toInt(), ceil(size.height).toInt())) {
                    drawPath(cache.wave, Color.White, style = stroke)
                }
            }
            val half = length / 2
            clipRect(left = half, right = end - half) {
                translate(left = phase * length - length) { drawLayer(layer) }
            }
            // I due capi, dove l'onda nasce e muore, cambiano con il brano: quelli sì a ogni fotogramma.
            path.rewind()
            path.taper(0f, half, end, length, middle, amplitude, phase)
            path.taper(end - half, end, end, length, middle, amplitude, phase)
            drawPath(path, Color.White, style = stroke)
        } else {
            path.rewind()
            path.taper(0f, end, end, length, middle, amplitude * height, phase)
            drawPath(path, Color.White, style = stroke)
        }
    }
}

/** L'onda intera della barra, a fase zero e spostata di un'onda: cambia solo con la dimensione. */
private class WaveCache {
    var size = Size.Zero
    val wave = Path()
}

/**
 * Il tratto da [from] a [to] della barra ondulata che finisce a [end]. L'onda nasce e muore piano, così si
 * attacca alla linea dritta senza scalini. Su tutta la barra è il disegno di sempre, un punto ogni 2 px.
 */
private fun Path.taper(from: Float, to: Float, end: Float, length: Float, middle: Float, amplitude: Float, phase: Float) {
    fun y(x: Float): Float {
        val edge = minOf(x, end - x, length / 2) / (length / 2)
        return middle + amplitude * edge * sin((x / length - phase) * 2 * PI.toFloat())
    }
    moveTo(from, y(from))
    var x = from
    while (x < to) {
        x = minOf(x + 2f, to)
        lineTo(x, y(x))
    }
}

/** Il disegno per l'elenco dei widget. */
@Composable
fun NowPlayingPreview() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(colors.primaryContainer, RoundedCornerShape(20.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(R.drawable.ic_music), null, Modifier.size(22.dp), tint = colors.onPrimaryContainer)
        Text(stringResource(R.string.track_title), style = MaterialTheme.typography.titleSmall, color = colors.onPrimaryContainer)
        Box(Modifier.fillMaxWidth().height(3.dp).background(colors.primary, CircleShape))
    }
}
