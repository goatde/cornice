package dev.cornice.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.focus.formatMinutes
import dev.cornice.launcher.widgets.PlacedWidget
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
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

/** Un tratto del bordo ondulato, da [from] a [to] gradi contati dall'alto in senso orario. */
private fun Path.wave(center: Offset, radius: Float, rotation: Float, from: Float = 0f, to: Float = 360f) {
    val steps = ((to - from) * 1.25f).toInt().coerceAtLeast(2)
    for (i in 0..steps) {
        val degrees = from + (to - from) * i / steps
        val r = radius * (1f - WAVE_HEIGHT + WAVE_HEIGHT * cos((degrees - rotation) * WAVES * PI.toFloat() / 180f))
        val angle = (degrees - 90f) * PI.toFloat() / 180f
        val x = center.x + r * cos(angle)
        val y = center.y + r * sin(angle)
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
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
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            // A foro chiuso combacia con l'orologio, che gira di 6 gradi al minuto.
            val rotation = minute * 6f + travel * hollow
            val width = size.minDimension * 0.032f * hollow
            val radius = (size.minDimension - width) / 2f
            drawFace(fill, radius, rotation, hollow, colors.primaryContainer)
            fill.rewind()
            fill.wave(center, radius, rotation)
            fill.close()
            val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(fill, colors.primaryContainer, style = stroke)
            val sweep = 360f * session.progress(if (focus.running) System.currentTimeMillis() else time)
            if (sweep > 0f) {
                arc.rewind()
                arc.wave(center, radius, rotation, to = sweep)
                drawPath(arc, colors.primary, alpha = hollow, style = stroke)
            }
        }
        Text(
            now.toLocalTime().show("HH:mm"),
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
                (if (session.phase == Phase.STUDY) "studio" else "pausa") + "  ·  " + now.toLocalTime().show("HH:mm"),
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
 * La pagina del timer. Ferma mostra le durate accanto all'orologio; in corso lascia il posto
 * all'anello, che sta sotto le pagine, e tiene solo il tasto per fermarlo.
 */
@Composable
fun TimerPage(
    state: PanelState,
    /** 0 con il timer fermo, 1 con l'anello al centro. */
    morph: Float,
    ring: Dp,
    onStart: (Phase, Int) -> Unit,
    onStop: () -> Unit,
    actions: WidgetActions,
    widget: PlacedWidget,
    half: Modifier,
    /** A tablet bloccato il timer funziona, ma i widget non si toccano. */
    editable: Boolean,
) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val running = state.focus.running
    val onMenu = if (!editable) Modifier else Modifier.pointerInput(Unit) {
        detectTapGestures(onLongPress = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            menu = true
        })
    }

    @Composable
    fun Menu() = DropdownMenu(
        expanded = menu,
        onDismissRequest = { menu = false },
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        DropdownMenuItem(text = { Text("Aggiungi un widget") }, onClick = {
            menu = false
            actions.openPicker()
        })
        DropdownMenuItem(text = { Text("Rimuovi") }, onClick = {
            menu = false
            actions.remove(widget)
        })
    }

    // Durante il passaggio si vedono tutti e due, ma risponde solo quello che vale adesso.
    val start = { phase: Phase, minutes: Int -> if (!running) onStart(phase, minutes) }
    if (morph < 0.5f) {
        Box(half.then(onMenu).alpha(1f - morph * 2f), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(CornerSize))
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Studio", style = MaterialTheme.typography.headlineMedium)
                Button(onClick = { start(Phase.STUDY, 50) }, Modifier.fillMaxWidth()) { Text("50 minuti") }
                FilledTonalButton(onClick = { start(Phase.STUDY, 25) }, Modifier.fillMaxWidth()) { Text("25 minuti") }
                FilledTonalButton(onClick = { start(Phase.BREAK, 10) }, Modifier.fillMaxWidth()) { Text("Pausa da 10") }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val style = MaterialTheme.typography.bodyLarge
                    val muted = MaterialTheme.colorScheme.onSurfaceVariant
                    Text("Oggi: ${formatMinutes(state.todayMinutes)}", style = style, color = muted)
                    Text("Ultimi 7 giorni: ${formatMinutes(state.weekMinutes)}", style = style, color = muted)
                }
            }
            Menu()
        }
    }
    if (running || morph > 0f) {
        // L'anello è di un altro livello: qui c'è solo lo spazio che occupa, con il tasto dentro.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(ring).then(onMenu), contentAlignment = Alignment.Center) {
                FilledTonalButton(onClick = { if (running) onStop() }, modifier = Modifier.offset(y = ring * 0.29f).alpha(morph)) {
                    Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(18.dp))
                    Text("Ferma", Modifier.padding(start = 8.dp))
                }
                Menu()
            }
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
