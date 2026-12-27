package dev.cornice.launcher.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** La linguetta sul bordo sinistro: con le finestre aperte è l'unico punto libero da cui richiamare la barra. */
@Composable
fun RailHandle(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.show_rail)
    Box(
        modifier
            .size(width = 24.dp, height = 140.dp)
            .systemGestureExclusion()
            .semantics {
                contentDescription = label
                onClick { onOpen(); true }
            }
            .pointerInput(Unit) {
                var moved = 0f
                detectHorizontalDragGestures(onDragStart = { moved = 0f }) { _, dx ->
                    moved += dx
                    if (moved > SwipeDistance.toPx()) onOpen()
                }
            }
            .pointerInput(Unit) { detectTapGestures { onOpen() } },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(start = 4.dp)
                .size(width = 4.dp, height = 56.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
        )
    }
}
