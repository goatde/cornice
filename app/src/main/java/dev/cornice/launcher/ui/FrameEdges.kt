package dev.cornice.launcher.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.cornice.launcher.R
import dev.cornice.launcher.config.FrameStyle

/** La cornice mentre si muove. Si legge solo disegnando e misurando: l'animazione non ricompone la Home. */
@Stable
class FrameEdges(left: State<Dp>, edge: State<Dp>, corner: State<Dp>, private val systemBottom: Dp) {
    private val left by left
    private val edge by edge
    val corner by corner
    val insets get() = FrameInsets(left, edge, edge, maxOf(edge, systemBottom))
}

/** [railOut]: la barra è stata richiamata. [shown]: c'è qualcosa attaccato ai bordi, quindi la cornice serve. */
@Composable
fun rememberFrameEdges(style: FrameStyle, railOut: Boolean, shown: Boolean, systemBottom: Dp): FrameEdges {
    val visible = style != FrameStyle.None || railOut || shown
    val rest = if (visible) EdgeWidth else 0.dp
    val left = animateDpAsState(if (style == FrameStyle.Full || railOut) RailWidth else rest, label = "frameLeft")
    val edge = animateDpAsState(rest, label = "frameEdge")
    val corner = animateDpAsState(if (visible) CornerSize else 0.dp, label = "frameCorner")
    return remember(left, edge, corner, systemBottom) { FrameEdges(left, edge, corner, systemBottom) }
}

/** Come padding, ma segue l'animazione rifacendo solo le misure. */
fun Modifier.insideFrame(edges: FrameEdges): Modifier = layout { measurable, constraints ->
    val insets = edges.insets
    val left = insets.left.roundToPx()
    val top = insets.top.roundToPx()
    val width = left + insets.right.roundToPx()
    val height = top + insets.bottom.roundToPx()
    val placeable = measurable.measure(constraints.offset(-width, -height))
    layout(constraints.constrainWidth(placeable.width + width), constraints.constrainHeight(placeable.height + height)) {
        placeable.place(left, top)
    }
}

/** La cornice e la barra che ci scorre dentro. Vanno sopra i widget, che restano fermi al loro posto. */
@Composable
fun FrameWithRail(edges: FrameEdges, rail: RailState, actions: HomeActions, systemBottom: Dp) {
    Box(Modifier.fillMaxSize().wallpaperFrame(MaterialTheme.colorScheme.surfaceContainer, edges))
    val visible by remember(edges) { derivedStateOf { edges.insets.left > EdgeWidth } }
    if (visible) {
        Rail(
            rail,
            actions,
            Modifier
                .offset { IntOffset((edges.insets.left - RailWidth).roundToPx(), 0) }
                .pointerInput(rail.options.frame) {
                    if (rail.options.frame == FrameStyle.Full) return@pointerInput
                    var moved = 0f
                    detectHorizontalDragGestures(onDragStart = { moved = 0f }) { _, dx ->
                        moved += dx
                        if (moved < -SwipeDistance.toPx()) actions.showRail(false)
                    }
                }
                // I tocchi a vuoto sulla barra non sono per lo sfondo che ha dietro.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(bottom = maxOf(EdgeWidth, systemBottom)),
        )
    }
}

/** Quanto spazio prende la linguetta per farsi toccare. Oltre i 200dp Android tiene per sé il gesto "indietro". */
val HandleWidth = 36.dp
val HandleHeight = 200.dp

/** Quanto basta tirarla, molto meno di un gesto sulla Home: chi la tocca vuole la barra. */
private val HandlePull = 4.dp

/**
 * La linguetta sul bordo sinistro, da cui si richiama la barra con le finestre aperte. Sotto il dito si allarga e
 * lo segue, poi torna sottile. Si apre tirandola o con un tocco.
 */
@Composable
fun RailHandle(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.show_rail)
    val open by rememberUpdatedState(onOpen)
    var held by remember { mutableStateOf(false) }
    var born by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { born = true }
    val spring = spring<Dp>(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)
    val width = animateDpAsState(if (!born) 0.dp else if (held) 26.dp else 8.dp, spring, label = "handleWidth")
    val height = animateDpAsState(if (held) 150.dp else 104.dp, spring, label = "handleHeight")
    val arrow by animateFloatAsState(if (held) 1f else 0f, label = "handleArrow")
    val color = MaterialTheme.colorScheme.primary
    val onColor = MaterialTheme.colorScheme.onPrimary
    Box(
        modifier
            .size(HandleWidth, HandleHeight)
            .systemGestureExclusion()
            .semantics {
                contentDescription = label
                onClick { open(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    held = true
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            val pulled = change.position.x - down.position.x > HandlePull.toPx()
                            if (pulled || !change.pressed) {
                                open()
                                break
                            }
                        }
                    } finally {
                        held = false
                    }
                }
            }
            .drawBehind {
                val size = Size(width.value.coerceAtLeast(0.dp).toPx(), height.value.toPx())
                val top = (this.size.height - size.height) / 2
                val round = CornerRadius(minOf(size.width, 14.dp.toPx()))
                val shape = RoundRect(Rect(Offset(0f, top), size), topRight = round, bottomRight = round)
                drawPath(Path().apply { addRoundRect(shape) }, color)
                if (arrow > 0f) {
                    val center = Offset(size.width / 2, this.size.height / 2)
                    val half = 5.dp.toPx()
                    val line = Path().apply {
                        moveTo(center.x - half / 2, center.y - half)
                        lineTo(center.x + half / 2, center.y)
                        lineTo(center.x - half / 2, center.y + half)
                    }
                    drawPath(line, onColor, arrow, Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            },
    )
}
