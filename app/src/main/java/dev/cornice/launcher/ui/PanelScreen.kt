package dev.cornice.launcher.ui

import android.util.SparseIntArray
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.lerp
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import dev.cornice.launcher.widgets.PlacedWidget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.formatMinutes

/**
 * I widget del pannello. Si vedono solo a tablet sbloccato: il pannello sta anche sopra la
 * schermata di blocco, e lì non deve mostrare posta, calendario o altro di personale.
 */
class PanelWidgets(
    val list: List<PlacedWidget>,
    val colors: SparseIntArray?,
    val unlocked: Boolean,
    val pickerOpen: Boolean,
    val choices: List<WidgetChoice>?,
    val actions: WidgetActions,
    val closePicker: () -> Unit,
    /** Apre lo sblocco di sistema (PIN, impronta) restando nel pannello. */
    val unlock: () -> Unit,
)

data class PanelState(
    val now: Long,
    val battery: Battery?,
    val focus: FocusState,
    val todayMinutes: Int,
    val nextAlarm: Long?,
    val sensorAllowed: Boolean,
    val screensaverOn: Boolean,
)

@Composable
fun PanelScreen(
    state: PanelState,
    onEnableSensor: () -> Unit,
    onScreensaver: () -> Unit,
    onExit: () -> Unit,
    widgets: PanelWidgets,
) {
    val bounds = remember { mutableStateMapOf<Int, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val onWidget = { point: Offset -> bounds.values.any { it.contains(point + origin) } }
    // Aperti solo a tablet sbloccato: bloccandolo si richiudono da soli.
    var expanded by rememberSaveable { mutableStateOf(false) }
    var expandAfterUnlock by remember { mutableStateOf(false) }
    LaunchedEffect(widgets.unlocked) {
        if (!widgets.unlocked) expanded = false
        else if (expandAfterUnlock) expanded = true
        expandAfterUnlock = false
    }
    val open = expanded && widgets.unlocked
    val progress by animateFloatAsState(if (open) 1f else 0f, tween(450), label = "widgets")

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .onGloballyPositioned { origin = it.positionInRoot() }
                // Giù per i widget, su per tornare all'orologio. I gesti dentro i widget sono loro.
                .pointerInput(widgets.unlocked) {
                    var start = Offset.Zero
                    var done = false
                    detectVerticalDragGestures(
                        onDragStart = {
                            start = it
                            done = false
                        },
                    ) { _, dy ->
                        if (done || onWidget(start)) return@detectVerticalDragGestures
                        if (dy > 12f && !expanded) {
                            done = true
                            if (widgets.unlocked) expanded = true
                            else {
                                expandAfterUnlock = true
                                widgets.unlock()
                            }
                        } else if (dy < -12f && expanded) {
                            done = true
                            expanded = false
                        }
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onTap = { widgets.closePicker() }) },
        ) {
            val width = maxWidth
            val height = maxHeight
            val landscape = width > height
            val big = minOf(width, height) * if (landscape) 0.72f else 0.8f
            val small = if (landscape) minOf(height * 0.6f, width * 0.36f) else minOf(width * 0.6f, height * 0.36f)
            val clock = lerp(big, small, progress)
            // La metà dell'orologio passa da tutto lo schermo a metà.
            val share = 1f - 0.5f * progress

            val content: @Composable () -> Unit = {
                ClockFace(state.now, clock)
                if (progress < 1f) {
                    Box(Modifier.alpha(1f - progress)) {
                        Details(state, onEnableSensor, onScreensaver, hint = widgets.list.isNotEmpty() || widgets.unlocked)
                    }
                }
            }
            if (landscape) {
                Row(
                    Modifier.fillMaxHeight().fillMaxWidth(share).padding(48.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) { content() }
            } else {
                Column(
                    Modifier.fillMaxWidth().fillMaxHeight(share).padding(48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) { content() }
            }

            if (progress > 0f) {
                val area = if (landscape) {
                    Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.5f).fillMaxHeight()
                        .padding(top = 48.dp, bottom = 48.dp, end = 32.dp)
                } else {
                    Modifier.align(Alignment.BottomCenter).fillMaxHeight(0.5f).fillMaxWidth()
                        .padding(start = 32.dp, end = 16.dp, bottom = 32.dp)
                }
                PanelWidgetPager(
                    widgets.list,
                    widgets.colors,
                    widgets.actions,
                    onBounds = { id, rect -> if (rect == null) bounds.remove(id) else bounds[id] = rect },
                    modifier = area.alpha(progress).graphicsLayer { translationX = (1f - progress) * 120.dp.toPx() },
                )
            }

            AnimatedVisibility(
                visible = widgets.pickerOpen && widgets.unlocked,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                WidgetPicker(
                    widgets.choices,
                    widgets.colors,
                    widgets.actions,
                    modifier = Modifier
                        .widthIn(max = 1000.dp)
                        .fillMaxWidth()
                        .fillMaxHeight(0.82f)
                        .pointerInput(Unit) { detectTapGestures { } },
                )
            }

            IconButton(onClick = onExit, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_home),
                    contentDescription = "Torna alla Home",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ClockFace(now: Long, diameter: Dp) {
    val time = now.toLocalTime()
    Box(
        Modifier
            .size(diameter)
            // Un passo al minuto: la forma gira piano senza tenere sveglia la GPU.
            .background(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialShapes.Cookie12Sided.toShape(startAngle = time.minute * 6),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            time.show("HH:mm"),
            style = TextStyle(
                fontSize = (diameter.value / 4f).sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun Details(
    state: PanelState,
    onEnableSensor: () -> Unit,
    onScreensaver: () -> Unit,
    /** Un accenno al gesto per i widget. */
    hint: Boolean,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column {
            Text(
                state.now.toLocalTime().show("EEEE"),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(state.now.toLocalTime().show("d MMMM"), style = MaterialTheme.typography.headlineMedium)
        }
        if (state.focus.running) FocusRing(state.focus, diameter = 148.dp)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val style = MaterialTheme.typography.titleMedium
            Text("Studio oggi: ${formatMinutes(state.todayMinutes)}", style = style, color = muted)
            state.nextAlarm?.let {
                Text("Sveglia: ${it.toLocalTime().show("EEE HH:mm")}", style = style, color = muted)
            }
            state.battery?.let {
                Text(
                    "Batteria: ${it.percent}%" + if (it.plugged) ", in carica" else "",
                    style = style,
                    color = muted,
                )
            }
        }

        if (hint) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp), tint = muted)
                Text("Scorri giù per i widget", style = MaterialTheme.typography.labelLarge, color = muted)
            }
        }

        if (!state.sensorAllowed) {
            FilledTonalButton(onClick = onEnableSensor) {
                Icon(painterResource(R.drawable.ic_eye), null, Modifier.size(18.dp))
                Text("Spegni quando non c'è nessuno", Modifier.padding(start = 8.dp))
            }
        } else if (state.screensaverOn) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Il salvaschermo di Android impedisce\nal pannello di spegnersi.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                FilledTonalButton(onClick = onScreensaver) { Text("Apri le impostazioni") }
            }
        }
    }
}
