package dev.cornice.launcher.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.focus.breakMinutes
import dev.cornice.launcher.focus.otherStudy
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Le onde dell'anello, tante quante le punte dell'orologio da cui nasce. */
private const val WAVES = 12
private const val WAVE_DEGREES = 360f / WAVES
/** Altezza dell'onda rispetto al raggio: con questa l'anello ricalca la forma dell'orologio. */
private const val WAVE_HEIGHT = 0.045f
/** Quanto ci mette un'onda a prendere il posto della successiva. */
private const val WAVE_MS = 6_000L
/** Circa 30 disegni al secondo: l'onda è lenta, e il pannello resta acceso per ore. */
private const val FRAME_PAUSE_MS = 24L

/** Il punto del bordo ondulato a [degrees] gradi contati dall'alto in senso orario. */
private fun wavePoint(center: Offset, radius: Float, rotation: Float, degrees: Float): Offset {
    val r = radius * (1f - WAVE_HEIGHT + WAVE_HEIGHT * cos((degrees - rotation) * WAVES * PI.toFloat() / 180f))
    val angle = (degrees - 90f) * PI.toFloat() / 180f
    return Offset(center.x + r * cos(angle), center.y + r * sin(angle))
}

/** Un tratto del bordo ondulato, da [from] a [to] gradi contati dall'alto in senso orario. */
private fun Path.wave(center: Offset, radius: Float, rotation: Float, from: Float = 0f, to: Float = 360f) {
    val steps = ((to - from) * 1.25f).toInt().coerceAtLeast(2)
    for (i in 0..steps) {
        val point = wavePoint(center, radius, rotation, from + (to - from) * i / steps)
        if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
    }
}

/** Ogni quanti gradi l'arco cambia il pezzo che sta in memoria: il resto lo fanno i due capi. */
private const val CELL = 5f

/**
 * L'anello fermo, per le ore in cui il timer va: bordo e arco stanno in due livelli disegnati una volta
 * sola, che a ogni fotogramma si girano soltanto. Si ridisegnano i due capi dell'arco, pochi gradi l'uno.
 */
private class RingCache {
    var size = Size.Zero
    var colors = Color.Unspecified to Color.Unspecified
    /** Il pezzo d'arco nel livello, in gradi del bordo fermo; null se è da ridisegnare. */
    var cells: Pair<Float, Float>? = null
    val path = Path()
}

/**
 * L'orologio che diventa timer: il foro si allarga dal centro finché resta solo il bordo ondulato,
 * che si completa dall'alto in senso orario e si chiude quando il tempo finisce.
 */
@Composable
fun TimerRing(now: Long, diameter: Dp, focus: FocusState, hollow: Float, modifier: Modifier = Modifier) {
    // Dopo lo stop l'anello torna orologio: intanto mostra ancora l'ultima sessione.
    val last = remember { mutableStateOf(focus) }
    if (focus.running) last.value = focus
    val session = last.value
    val seconds by rememberNow(1_000)
    // Il tempo si ferma con la sessione, così durante il ritorno il numero non continua a scendere.
    val time = if (focus.running) seconds else remember(focus) { System.currentTimeMillis() }

    var travel by remember { mutableFloatStateOf(0f) }
    val settled = hollow == 1f
    LaunchedEffect(settled) {
        if (!settled) return@LaunchedEffect
        val start = withFrameMillis { it } - (travel / WAVE_DEGREES * WAVE_MS).toLong()
        while (true) {
            withFrameMillis { travel = (it - start) % WAVE_MS * WAVE_DEGREES / WAVE_MS }
            delay(FRAME_PAUSE_MS)
        }
    }

    val colors = MaterialTheme.colorScheme
    val minute = now.toLocalTime().minute
    val fill = remember { Path() }
    val arc = remember { Path() }
    val cache = remember { RingCache() }
    val ringLayer = rememberGraphicsLayer()
    val arcLayer = rememberGraphicsLayer()
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        // Un livello suo: a ogni fotogramma si ridisegna solo l'anello, non il resto della pagina.
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            // A foro chiuso combacia con l'orologio, che gira di 6 gradi al minuto.
            val rotation = minute * 6f + travel * hollow
            val width = size.minDimension * 0.032f * hollow
            val radius = (size.minDimension - width) / 2f
            val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val sweep = 360f * session.progress(if (focus.running) System.currentTimeMillis() else time)
            // Angoli dell'arco sul bordo fermo, e il pezzo intero di celle che sta tra i due.
            val from = ceil(-rotation / CELL) * CELL
            val to = floor((sweep - rotation) / CELL) * CELL
            val layered = hollow == 1f && sweep > 0f && to > from
            if (hollow == 1f) {
                val pair = colors.primaryContainer to colors.primary
                if (cache.size != size || cache.colors != pair) {
                    cache.size = size
                    cache.colors = pair
                    cache.cells = null
                    cache.path.rewind()
                    cache.path.wave(center, radius, 0f)
                    cache.path.close()
                    ringLayer.compositingStrategy = CompositingStrategy.Offscreen
                    ringLayer.record { drawPath(cache.path, pair.first, style = stroke) }
                }
                rotate(rotation, center) { drawLayer(ringLayer) }
            } else {
                drawFace(fill, radius, rotation, hollow, colors.primaryContainer)
                fill.rewind()
                fill.wave(center, radius, rotation)
                fill.close()
                drawPath(fill, colors.primaryContainer, style = stroke)
            }
            if (layered) {
                if (cache.cells != from to to) {
                    cache.cells = from to to
                    arc.rewind()
                    arc.wave(center, radius, 0f, from, to)
                    arcLayer.compositingStrategy = CompositingStrategy.Offscreen
                    arcLayer.record { drawPath(arc, colors.primary, style = stroke) }
                }
                rotate(rotation, center) { drawLayer(arcLayer) }
                // I due capi, dall'alto al primo pezzo e dall'ultimo alla fine del tempo.
                arc.rewind()
                arc.wave(center, radius, rotation, 0f, from + rotation)
                arc.wave(center, radius, rotation, to + rotation, sweep)
                drawPath(arc, colors.primary, style = stroke)
            } else if (sweep > 0f) {
                arc.rewind()
                arc.wave(center, radius, rotation, to = sweep)
                drawPath(arc, colors.primary, alpha = hollow, style = stroke)
            }
        }
        Text(
            now.toLocalTime().show("HH:mm", textLocale()),
            Modifier.alpha((1f - hollow * 2f).coerceAtLeast(0f)),
            style = digits(diameter),
            color = colors.onPrimaryContainer,
        )
        Column(
            Modifier.alpha((hollow * 2f - 1f).coerceAtLeast(0f)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(formatRemaining(session.remaining(time)), style = digits(diameter), color = colors.onSurface)
            Text(
                (if (session.phase == Phase.STUDY) stringResource(R.string.phase_study) else stringResource(R.string.phase_break)) + "  ·  " + now.toLocalTime().show("HH:mm", textLocale()),
                style = TextStyle(fontSize = (diameter.value / 20f).sp, fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Il pieno dell'orologio, con il foro largo [hollow] volte la forma. */
private fun DrawScope.drawFace(
    path: Path,
    radius: Float,
    rotation: Float,
    hollow: Float,
    color: Color,
) {
    if (hollow >= 1f) return
    path.rewind()
    path.wave(center, radius, rotation)
    path.close()
    path.wave(center, radius * hollow, rotation)
    path.close()
    path.fillType = PathFillType.EvenOdd
    drawPath(path, color)
}

private fun digits(diameter: Dp) = TextStyle(
    fontSize = (diameter.value / 4f).sp,
    fontWeight = FontWeight.SemiBold,
    fontFeatureSettings = "tnum",
)

/**
 * La pagina del timer da solo. Ferma mostra le durate accanto all'orologio; in corso lascia il
 * posto all'anello in mezzo allo schermo, che sta sotto le pagine, e tiene solo la pressione lunga.
 */
@Composable
fun TimerPage(
    state: PanelState,
    /** 0 con il timer fermo, 1 con l'anello al centro. */
    morph: Float,
    ring: Dp,
    onStart: (Phase, Int) -> Unit,
    menu: List<MenuItem>,
    half: Modifier,
) {
    // Durante il passaggio si vedono tutti e due, ma risponde solo quello che vale adesso.
    if (morph < 0.5f) {
        WithMenu(menu, half.alpha(1f - morph * 2f)) {
            TimerControls(state, onStart, Modifier.widthIn(max = 360.dp).fillMaxWidth(), fill = false)
        }
    }
    if (state.focus.running || morph > 0f) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { WithMenu(menu, Modifier.size(ring)) { } }
    }
}

/** A che altezza dell'anello sta il centro di "Ferma", sotto i numeri. */
const val STOP_HEIGHT = 0.79f

@Composable
fun StopButton(onStop: () -> Unit, modifier: Modifier = Modifier) = FilledTonalButton(onStop, modifier) {
    Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(18.dp))
    Text(stringResource(R.string.stop), Modifier.padding(start = 8.dp))
}

/** Il tasto dell'anello: resta fermo mentre le pagine scorrono, e occupa solo lo spazio che si vede. */
@Composable
fun RingStop(
    pager: PagerState,
    /** Il centro del tasto, rispetto alla finestra. */
    at: () -> Offset,
    visible: Float,
    onStop: () -> Unit,
) {
    val quick = with(LocalDensity.current) { 400.dp.toPx() }
    val fling = remember(pager, quick) { PageFling(pager, quick) }
    StopButton(
        // Mentre compare o sparisce non risponde.
        onStop = { if (visible > 0.5f) onStop() },
        modifier = Modifier
            .layout { measurable, constraints ->
                val button = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(button.width, button.height) {
                    val place = at() - (coordinates?.positionInRoot() ?: Offset.Zero)
                    button.place(
                        (place.x - button.width / 2f).roundToInt(),
                        (place.y - button.height / 2f).roundToInt(),
                    )
                }
            }
            .graphicsLayer { alpha = visible }
            // Sta sopra le pagine e ne ferma i gesti: uno scorrimento che parte da qui lo passa a loro.
            .scrollable(pager, Orientation.Vertical, reverseDirection = true, flingBehavior = fling),
    )
}

/**
 * Porta a una pagina intera lo scorrimento partito dal tasto. Quello del pager non va bene: decide
 * la direzione dai tocchi che ha visto lui, e questi non li vede.
 */
private class PageFling(private val pager: PagerState, private val quick: Float) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val position = pager.currentPage + pager.currentPageOffsetFraction
        val moved = position - pager.settledPage
        val target = when {
            initialVelocity > quick -> floor(position) + 1f
            initialVelocity < -quick -> ceil(position) - 1f
            moved > 0.25f -> ceil(position)
            moved < -0.25f -> floor(position)
            else -> pager.settledPage.toFloat()
        }.coerceIn(0f, (pager.pageCount - 1).coerceAtLeast(0).toFloat())
        val distance = (target - position) * pager.layoutInfo.pageSize
        var done = 0f
        animate(0f, distance, initialVelocity, spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
            // Un colpo forte non deve oltrepassare la pagina e tornare indietro.
            val next = value.coerceIn(minOf(0f, distance), maxOf(0f, distance))
            scrollBy(next - done)
            done = next
        }
        return 0f
    }
}

/** Le durate e i minuti fatti. Con [fill] riempie il riquadro, e se è basso si stringe. */
@Composable
fun TimerControls(state: PanelState, onStart: (Phase, Int) -> Unit, modifier: Modifier, fill: Boolean) {
    val study = state.timer.study
    val other = state.timer.otherStudy()
    val pause = state.focus.breakMinutes(state.now, state.timer)
    val start = { phase: Phase, minutes: Int -> if (!state.focus.running) onStart(phase, minutes) }
    BoxWithConstraints(
        modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(CornerSize)),
        contentAlignment = Alignment.Center,
    ) {
        val tight = fill && maxHeight < 310.dp * LocalDensity.current.fontScale
        Column(
            Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(if (tight) 16.dp else if (fill) 20.dp else 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (tight) 4.dp else if (fill) 8.dp else 14.dp),
        ) {
            if (!tight) Text(stringResource(R.string.study), style = MaterialTheme.typography.headlineMedium)
            Button(onClick = { start(Phase.STUDY, study) }, Modifier.fillMaxWidth()) { Text(pluralStringResource(R.plurals.minutes, study, study)) }
            FilledTonalButton(onClick = { start(Phase.STUDY, other) }, Modifier.fillMaxWidth()) { Text(pluralStringResource(R.plurals.minutes, other, other)) }
            FilledTonalButton(onClick = { start(Phase.BREAK, pause) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.start_break, pause)) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val style = MaterialTheme.typography.bodyLarge
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(stringResource(R.string.today_total, minutesText(state.todayMinutes)), style = style, color = muted)
                if (!tight) Text(stringResource(R.string.week_total, minutesText(state.weekMinutes)), style = style, color = muted)
            }
        }
    }
}

/** L'anello pieno a timer fermo, con la durata che si può far partire. */
@Composable
fun RestingRing(minutes: Int, label: String, diameter: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = size.minDimension * 0.032f
            val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(Path().apply { wave(center, (size.minDimension - width) / 2f, 0f); close() }, colors.primaryContainer, style = stroke)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(formatRemaining(minutes * 60_000L), style = digits(diameter), color = colors.onSurface)
            Text(label, style = TextStyle(fontSize = (diameter.value / 20f).sp), color = colors.onSurfaceVariant)
        }
    }
}

/** L'anello fermo, per l'elenco dei widget. */
@Composable
fun TimerPreview() {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 5.dp.toPx()
            val radius = (size.minDimension - width) / 2f
            val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(Path().apply { wave(center, radius, 0f); close() }, colors.primaryContainer, style = stroke)
            drawPath(Path().apply { wave(center, radius, 0f, to = 90f) }, colors.primary, style = stroke)
        }
        Text("18:56", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
    }
}
