package dev.cornice.launcher.ui

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.SparseIntArray
import android.widget.RemoteViews
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import dev.cornice.launcher.R
import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.SpanLimits
import dev.cornice.launcher.widgets.TIMER_WIDGET
import dev.cornice.launcher.widgets.WidgetGrid
import dev.cornice.launcher.widgets.WidgetView
import dev.cornice.launcher.widgets.builtInKind
import dev.cornice.launcher.widgets.isMedia
import dev.cornice.launcher.widgets.naturalSize
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Un widget disponibile, con quello che serve per mostrarlo nell'elenco. */
@Immutable
data class WidgetChoice(val info: AppWidgetProviderInfo, val label: String, val app: String)

class WidgetActions(
    val openPicker: () -> Unit,
    val add: (WidgetChoice) -> Unit,
    /** Un widget di Cornice, del tipo dato. */
    val addBuiltIn: (Int) -> Unit,
    val remove: (PlacedWidget) -> Unit,
    /** Sposta o ridimensiona: le nuove celle sono già controllate, libere e dentro la griglia. */
    val move: (Int, Cells) -> Unit,
    val reconfigure: (PlacedWidget) -> Unit,
    /** null se il widget non esiste più, per esempio dopo aver disinstallato l'app. */
    val info: (Int) -> AppWidgetProviderInfo?,
    val view: (PlacedWidget) -> WidgetView?,
    val preview: suspend (WidgetChoice) -> Drawable?,
)

private val Gap = WidgetGrid.GAP.dp

/** Il bordo libero tra la cornice e i widget della Home. */
private val Margin = 20.dp

/** Un pannello della Home attaccato a un bordo, sotto cui i widget non devono finire. */
@Immutable
data class Keep(val size: IntSize, val alignment: Alignment)

/**
 * I widget su una griglia invisibile che riempie l'area. Dal menu di un widget si entra nella
 * modifica: lo si trascina per spostarlo e si tirano le maniglie sui lati per ridimensionarlo,
 * sempre a celle intere, come nelle Home di Android.
 */
@Composable
fun WidgetArea(
    widgets: List<PlacedWidget>,
    colors: SparseIntArray?,
    actions: WidgetActions,
    /** La posizione di ogni widget sullo schermo, null quando sparisce. */
    onBounds: (Int, Rect?) -> Unit,
    /** La larghezza della colonna dello studio, zero se lo schermo è stretto. */
    side: Dp,
    /** I pannelli da non coprire, null finché non se ne conosce la misura. */
    keep: List<Keep>?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.padding(Margin)) {
        val grid = remember(maxWidth, maxHeight, side) {
            if (side > 0.dp) WidgetGrid.beside(maxWidth.value, maxHeight.value, side.value)
            else WidgetGrid.fit(maxWidth.value, maxHeight.value)
        }
        val density = LocalDensity.current.density
        val blocked = remember(grid, keep, density) {
            val margin = Margin.value
            val area = IntSize(
                ((maxWidth + Margin * 2).value * density).roundToInt(),
                ((maxHeight + Margin * 2).value * density).roundToInt(),
            )
            keep.orEmpty().mapNotNull {
                val at = it.alignment.align(it.size, area, LayoutDirection.Ltr)
                grid.covered(
                    at.x / density - margin,
                    at.y / density - margin,
                    (at.x + it.size.width) / density - margin,
                    (at.y + it.size.height) / density - margin,
                )
            }
        }
        var editing by remember { mutableStateOf<Int?>(null) }
        // Le celle in cui ogni widget si vede: di solito quelle salvate.
        val shown = remember(widgets, grid, blocked) {
            val saved = widgets.mapNotNull { widget -> widget.cells?.let { widget.id to it } }.toMap()
            grid.arrange(saved, blocked) { id ->
                val limits = if (builtInKind(id) != null) grid.mediaLimits()
                else actions.info(id)?.let { grid.limits(it, density) }
                limits?.let { it.cols.first to it.rows.first } ?: (1 to 1)
            }
        }

        // I widget appena aggiunti, o ripristinati senza posizione, vanno nel primo posto libero.
        LaunchedEffect(widgets, shown) {
            if (keep == null) return@LaunchedEffect
            val taken = (blocked + shown.values).toMutableList()
            widgets.filter { it.cells == null }.forEach { widget ->
                val limits = if (widget.isMedia()) grid.mediaLimits()
                else grid.limits(actions.info(widget.id) ?: return@forEach, density)
                val spot = grid.firstFree(limits.defaultCols, limits.defaultRows, taken)
                    ?: grid.firstFree(limits.cols.first, limits.rows.first, taken)
                    ?: Cells(0, 0, limits.cols.first, limits.rows.first)
                taken += spot
                actions.move(widget.id, spot)
            }
        }

        // In modifica, un tocco fuori dal widget la chiude.
        if (editing != null) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { editing = null } })
        }

        widgets.forEach { widget ->
            val cells = shown[widget.id] ?: return@forEach
            key(widget.id) {
                HostedWidget(
                    widget = widget,
                    cells = cells,
                    grid = grid,
                    others = blocked + (shown - widget.id).values,
                    editing = editing == widget.id,
                    onEdit = { editing = if (it) widget.id else null },
                    colors = colors,
                    actions = actions,
                    onBounds = onBounds,
                )
            }
        }
    }
}

/** Di quanto, in pixel, sono stati tirati i quattro lati durante un ridimensionamento. */
private data class Edges(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

@Composable
private fun BoxScope.HostedWidget(
    widget: PlacedWidget,
    cells: Cells,
    grid: WidgetGrid,
    others: List<Cells>,
    editing: Boolean,
    onEdit: (Boolean) -> Unit,
    colors: SparseIntArray?,
    actions: WidgetActions,
    onBounds: (Int, Rect?) -> Unit,
) {
    DisposableEffect(widget.id) { onDispose { onBounds(widget.id, null) } }
    // Il lettore lo disegna Cornice: non ha una vista di Android né le informazioni di un'app.
    val media = widget.isMedia()
    val view = remember(widget.id) { if (media) null else actions.view(widget) }
    if (view == null && !media) return
    val info = view?.appWidgetInfo
    val density = LocalDensity.current
    val limits = remember(info, grid) {
        if (media) grid.mediaLimits()
        else info?.let { grid.limits(it, density.density) } ?: SpanLimits(cells.cols, cells.rows, 1..grid.columns, 1..grid.rows)
    }
    var menu by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var edges by remember { mutableStateOf(Edges()) }
    val stepX = with(density) { (grid.cellWidth.dp + Gap).toPx() }
    val stepY = with(density) { (grid.cellHeight.dp + Gap).toPx() }

    // Le celle in cui finirebbe il widget lasciandolo adesso.
    val target = if (drag != Offset.Zero) {
        cells.copy(col = cells.col + (drag.x / stepX).roundToInt(), row = cells.row + (drag.y / stepY).roundToInt())
    } else {
        resized(cells, edges, stepX, stepY, limits)
    }
    val valid = grid.fits(target) && others.none(target::overlaps)
    // I gesti restano attivi tra un disegno e l'altro: al rilascio deve valere la posizione di adesso.
    val commit by rememberUpdatedState {
        if (valid && target != cells) actions.move(widget.id, target)
        drag = Offset.Zero
        edges = Edges()
    }

    val size = grid.size(cells.cols, cells.rows)
    if (view != null) LaunchedEffect(view, size) {
        // Anche i valori vecchi (min e max), che molti widget leggono ancora per scegliere il layout.
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.width.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.height.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
        }
        view.updateAppWidgetSize(options, listOf(size))
    }

    // Dove finirà: il contorno compare durante il trascinamento, rosso se lo spazio è occupato.
    if (editing && target != cells) {
        val ghost = grid.size(target.cols, target.rows)
        Box(
            Modifier
                .offset(cellX(grid, target.col), cellY(grid, target.row))
                .size(ghost.width.dp, ghost.height.dp)
                .border(
                    2.dp,
                    if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    RoundedCornerShape(28.dp),
                ),
        )
    }

    // La Home ignora i gesti che partono qui: scorrere dentro un widget non apre l'elenco app.
    Box(
        Modifier
            .offset(cellX(grid, cells.col), cellY(grid, cells.row))
            .size(size.width.dp, size.height.dp)
            .graphicsLayer {
                translationX = drag.x
                translationY = drag.y
            }
            .onGloballyPositioned { onBounds(widget.id, it.boundsInRoot()) },
    ) {
        if (view == null) {
            val haptics = LocalHapticFeedback.current
            val hold = Modifier.longPress {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menu = true
            }
            NowPlayingTile(unlocked = true, hold.fillMaxSize())
        } else AndroidView(
            factory = { view.apply { onLongPress = { menu = true } } },
            modifier = Modifier
                .fillMaxSize()
                // Lo sfondo lo disegna il widget: qui solo gli angoli, come nel resto della Home.
                .clip(RoundedCornerShape(28.dp)),
            update = { if (colors != null) it.setColorResources(colors) else it.resetColorResources() },
        )
        if (editing) {
            // Sopra il widget: in modifica i tocchi spostano, non arrivano ai suoi pulsanti.
            Box(
                Modifier
                    .fillMaxSize()
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(28.dp))
                    .pointerInput(Unit) {
                        detectDragGestures(onDragEnd = { commit() }, onDragCancel = { drag = Offset.Zero }) { change, amount ->
                            change.consume()
                            drag += amount
                        }
                    },
            )
            val cancel = { edges = Edges() }
            // Solo sui lati che il widget lascia cambiare.
            if (limits.cols.first != limits.cols.last) {
                Handle(Alignment.CenterStart, { commit() }, cancel) { edges = edges.copy(left = edges.left + it.x) }
                Handle(Alignment.CenterEnd, { commit() }, cancel) { edges = edges.copy(right = edges.right + it.x) }
            }
            if (limits.rows.first != limits.rows.last) {
                Handle(Alignment.TopCenter, { commit() }, cancel) { edges = edges.copy(top = edges.top + it.y) }
                Handle(Alignment.BottomCenter, { commit() }, cancel) { edges = edges.copy(bottom = edges.bottom + it.y) }
            }
        }
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            DropdownMenuItem(text = { Text(stringResource(R.string.move_and_resize)) }, onClick = {
                menu = false
                onEdit(true)
            })
            if (info?.widgetFeatures?.and(AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE) != 0 &&
                info?.configure != null
            ) {
                DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = {
                    menu = false
                    actions.reconfigure(widget)
                })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.remove)) }, onClick = {
                menu = false
                onEdit(false)
                actions.remove(widget)
            })
        }
    }
}
/** Una maniglia sul bordo del widget in modifica: tirandola si sposta quel lato. */
@Composable
private fun BoxScope.Handle(alignment: Alignment, onEnd: () -> Unit, onCancel: () -> Unit, onDrag: (Offset) -> Unit) {
    val end by rememberUpdatedState(onEnd)
    Box(
        Modifier
            .align(alignment)
            .size(44.dp)
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = { end() }, onDragCancel = onCancel) { change, amount ->
                    change.consume()
                    onDrag(amount)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .border(3.dp, MaterialTheme.colorScheme.onPrimary, CircleShape),
        )
    }
}

/**
 * Le celle dopo aver tirato i lati di [edges] pixel, arrotondate alla cella più vicina e tenute
 * nei limiti del widget: se un lato supera il limite, si ferma lui e non l'altro.
 */
private fun resized(cells: Cells, edges: Edges, stepX: Float, stepY: Float, limits: SpanLimits): Cells {
    var left = cells.col + (edges.left / stepX).roundToInt()
    var right = cells.right + (edges.right / stepX).roundToInt()
    var top = cells.row + (edges.top / stepY).roundToInt()
    var bottom = cells.bottom + (edges.bottom / stepY).roundToInt()
    if (edges.left != 0f) left = right - (right - left).coerceIn(limits.cols) else right = left + (right - left).coerceIn(limits.cols)
    if (edges.top != 0f) top = bottom - (bottom - top).coerceIn(limits.rows) else bottom = top + (bottom - top).coerceIn(limits.rows)
    return Cells(left, top, right - left, bottom - top)
}

private fun cellX(grid: WidgetGrid, col: Int): Dp = (col * (grid.cellWidth + WidgetGrid.GAP)).dp

private fun cellY(grid: WidgetGrid, row: Int): Dp = (row * (grid.cellHeight + WidgetGrid.GAP)).dp

/** L'elenco dei widget installati, raggruppati per app. */
@Composable
fun WidgetPicker(
    choices: List<WidgetChoice>?,
    colors: SparseIntArray?,
    actions: WidgetActions,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    /** I tipi di widget di Cornice che si possono aggiungere qui. */
    builtIn: List<Int>,
) {
    Surface(
        modifier = modifier,
        shape = AttachedShape(Edge.Bottom),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = CornerSize + 20.dp).padding(top = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.widgets), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close)) }
            }
            if (choices == null) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(220.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(builtIn, key = { it }) { kind -> BuiltInTile(kind) { actions.addBuiltIn(kind) } }
                items(choices, key = { it.info.provider.flattenToString() }) { choice ->
                    ChoiceTile(choice, colors, actions)
                }
            }
        }
    }
}

@Composable
private fun BuiltInTile(kind: Int, onAdd: () -> Unit) =
    Tile(stringResource(R.string.app_name), if (kind == TIMER_WIDGET) stringResource(R.string.study_timer) else stringResource(R.string.now_playing), onAdd) { _, _ ->
        if (kind == TIMER_WIDGET) TimerPreview() else NowPlayingPreview()
    }

@Composable
private fun ChoiceTile(choice: WidgetChoice, colors: SparseIntArray?, actions: WidgetActions) =
    Tile(choice.app, choice.label, onAdd = { actions.add(choice) }) { width, height ->
        if (choice.info.previewLayout != 0) LivePreview(choice.info, colors, width, height)
        else ImagePreview(choice, actions)
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(app: String, label: String, onAdd: () -> Unit, preview: @Composable (Dp, Dp) -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).clipToBounds(),
                contentAlignment = Alignment.Center,
            ) {
                preview(maxWidth, maxHeight)
            }
            Row { Text(app, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        // Sopra l'anteprima: i tocchi aggiungono il widget invece di arrivare ai suoi pulsanti.
        // Copre anche i testi, quindi il nome per chi usa un lettore di schermo sta qui.
        Box(
            Modifier
                .matchParentSize()
                .semantics { contentDescription = "$label, $app" }
                .combinedClickable(onClickLabel = stringResource(R.string.add)) { onAdd() },
        )
    }
}

private val PREVIEW_HEIGHT = 140.dp
/** Quanto resta in vista una casella prima di disegnarla: scorrendo veloci si saltano. */
private const val PREVIEW_WAIT_MS = 150L
/** Un'anteprima alla volta: caricano il codice delle loro app, e tutte insieme bloccano la schermata. */
private val previewTurn = Mutex()

/**
 * L'anteprima che il widget disegna da sé (Android 12 e successivi): resa alla sua misura vera e
 * rimpicciolita per stare nella casella, senza cambiarne le proporzioni.
 */
@Composable
private fun LivePreview(info: AppWidgetProviderInfo, colors: SparseIntArray?, boxWidth: Dp, boxHeight: Dp) {
    val size = info.naturalSize(LocalDensity.current.density)
    val scale = minOf(boxWidth.value / size.width, boxHeight.value / size.height, 1f)
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(PREVIEW_WAIT_MS)
        previewTurn.withLock {
            ready = true
            // Il primo fotogramma la disegna; con il secondo è finita, e tocca alla prossima.
            repeat(2) { withFrameNanos { } }
        }
    }
    if (ready) AndroidView(
        factory = { context ->
            AppWidgetHostView(context).apply {
                setAppWidget(-1, info)
                if (colors != null) setColorResources(colors)
                try {
                    updateAppWidget(RemoteViews(info.provider.packageName, info.previewLayout))
                } catch (_: RuntimeException) {
                    // Un layout che non si lascia disegnare fuori dalla sua app: resta la casella vuota.
                }
            }
        },
        modifier = Modifier
            .requiredSize(size.width.dp, size.height.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    )
}

/** L'immagine d'anteprima, o l'icona dell'app, con le sue proporzioni. */
@Composable
private fun ImagePreview(choice: WidgetChoice, actions: WidgetActions) {
    val preview by produceState<ImageBitmap?>(null, choice) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = actions.preview(choice) ?: return@runCatching null
                val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 192
                val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 192
                val fit = minOf(1f, 480f / maxOf(w, h))
                drawable.toBitmap((w * fit).toInt().coerceAtLeast(1), (h * fit).toInt().coerceAtLeast(1)).asImageBitmap()
            }.getOrNull()
        }
    }
    preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
}
