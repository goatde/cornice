package dev.cornice.launcher.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.cornice.launcher.R
import dev.cornice.launcher.widgets.PAGE_LIMIT
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.WidgetView
import dev.cornice.launcher.widgets.Slot
import dev.cornice.launcher.widgets.TIMER_WIDGET
import dev.cornice.launcher.widgets.isMedia
import dev.cornice.launcher.widgets.slots

class MenuItem(@param:StringRes val label: Int, val onClick: () -> Unit)

/** Il menu di un widget del pannello. */
@Composable
fun TileMenu(expanded: Boolean, items: List<MenuItem>, onDismiss: () -> Unit) = DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(20.dp),
    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    items.forEach { item ->
        DropdownMenuItem(text = { Text(stringResource(item.label)) }, onClick = {
            onDismiss()
            item.onClick()
        })
    }
}

/** Le voci per sistemare un widget tra le pagine. Vuote a tablet bloccato, dove non si tocca nulla. */
fun pageMenu(widget: PlacedWidget, page: Int, widgets: PanelWidgets, onArrange: () -> Unit): List<MenuItem> {
    if (!widgets.unlocked) return emptyList()
    val tiles = widgets.pages.getOrNull(page) ?: return emptyList()
    return buildList {
        if (tiles.size < PAGE_LIMIT) add(MenuItem(R.string.add_beside) { widgets.addTo(page) })
        if (tiles.size > 1) {
            add(MenuItem(R.string.move, onArrange))
            add(MenuItem(R.string.separate_page) { widgets.separate(widget.id) })
        }
        if (page > 0 && widgets.pages[page - 1].size < PAGE_LIMIT) {
            add(MenuItem(R.string.join_page) { widgets.join(widget.id) })
        }
        add(MenuItem(R.string.remove) { widgets.actions.remove(widget) })
    }
}

/**
 * Fino a quattro widget che si dividono la loro metà dello schermo. Con il timer in corso i suoi
 * tasti non servono, perché c'è l'anello accanto: gli altri si prendono il suo spazio.
 */
@Composable
fun WidgetTiles(
    tiles: List<PlacedWidget>,
    page: Int,
    state: PanelState,
    /** 0 con il timer fermo, 1 con l'anello formato. */
    morph: Float,
    widgets: PanelWidgets,
    views: Map<Int, WidgetView>,
    modifier: Modifier = Modifier,
) {
    var arranging by remember { mutableStateOf(false) }
    val moving = arranging && tiles.size > 1 && widgets.unlocked
    BoxWithConstraints(modifier) {
        val shown = if (state.focus.running) tiles.filter { it.id != TIMER_WIDGET } else tiles
        val places = slots(shown.size, maxWidth.value, maxHeight.value)
        val resting = slots(tiles.size, maxWidth.value, maxHeight.value)
        tiles.forEachIndexed { index, widget ->
            key(widget.id) {
                val place = places.getOrNull(shown.indexOfFirst { it.id == widget.id })
                if (place != null || morph < 0.5f) Tile(
                    slot = place ?: resting[index],
                    faded = if (widget.id == TIMER_WIDGET) (1f - morph * 2f).coerceIn(0f, 1f) else 1f,
                    moving = moving,
                    onDone = { arranging = false },
                    onDrop = { x, y ->
                        places.indexOfFirst { it.contains(x, y) }.let(shown::getOrNull)
                            ?.takeIf { it.id != widget.id }?.let { widgets.swap(widget.id, it.id) }
                    },
                ) {
                    val menu = pageMenu(widget, page, widgets) { arranging = true }
                    when {
                        widget.id == TIMER_WIDGET -> WithMenu(menu) {
                            TimerControls(state, widgets.startTimer, Modifier.fillMaxSize(), fill = true)
                        }
                        widget.isMedia() -> WithMenu(menu) { NowPlayingTile(widgets.unlocked, Modifier.fillMaxSize()) }
                        else -> WidgetPage(widget, views[widget.id], widgets.colors, widgets.actions, menu, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/** La pressione lunga sui widget disegnati da Cornice. */
@Composable
fun WithMenu(items: List<MenuItem>, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val input = if (items.isEmpty()) Modifier else Modifier.longPress {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        open = true
    }
    Box(modifier.then(input), contentAlignment = Alignment.Center) {
        content()
        TileMenu(open, items) { open = false }
    }
}

/**
 * La pressione lunga anche sopra i pulsanti, come fa WidgetView per i widget delle app: si guarda il
 * gesto prima di loro, e quando scatta il resto è nostro e loro ricevono l'annullamento.
 */
fun Modifier.longPress(onLongPress: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            do {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id }
                val still = change != null && change.pressed &&
                    (change.position - down.position).getDistance() <= viewConfiguration.touchSlop
            } while (still)
            true
        }
        if (ended == null) {
            onLongPress()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

@Composable
private fun Tile(
    slot: Slot,
    faded: Float,
    /** Durante lo scambio i widget non rispondono: si trascinano e basta, un tocco finisce. */
    moving: Boolean,
    onDone: () -> Unit,
    /** Dove si è lasciato il centro del riquadro, in dp dentro la pagina. */
    onDrop: (Float, Float) -> Unit,
    content: @Composable () -> Unit,
) {
    val motion = tween<androidx.compose.ui.unit.Dp>(450)
    val x by animateDpAsState(slot.x.dp, motion, label = "x")
    val y by animateDpAsState(slot.y.dp, motion, label = "y")
    val width by animateDpAsState(slot.width.dp, motion, label = "width")
    val height by animateDpAsState(slot.height.dp, motion, label = "height")
    var drag by remember { mutableStateOf(Offset.Zero) }
    val home by rememberUpdatedState(slot)
    val drop by rememberUpdatedState(onDrop)
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier
            .offset(x, y)
            .size(width, height)
            .zIndex(if (drag != Offset.Zero) 1f else 0f)
            .graphicsLayer {
                translationX = drag.x
                translationY = drag.y
            }
            .alpha(faded),
    ) {
        content()
        if (moving) {
            val shape = RoundedCornerShape(CornerSize)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), shape)
                    .border(3.dp, MaterialTheme.colorScheme.primary, shape)
                    .pointerInput(Unit) { detectTapGestures { done() } }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = {
                                drop(
                                    home.x + home.width / 2 + drag.x / density,
                                    home.y + home.height / 2 + drag.y / density,
                                )
                                drag = Offset.Zero
                            },
                            onDragCancel = { drag = Offset.Zero },
                        ) { change, amount ->
                            change.consume()
                            drag += amount
                        }
                    },
            )
        }
    }
}
