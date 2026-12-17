package dev.cornice.launcher.ui

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.widget.RemoteViews
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.SizeF
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.WidgetSize
import dev.cornice.launcher.widgets.WidgetView
import dev.cornice.launcher.widgets.naturalSize
import dev.cornice.launcher.widgets.sizeFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.util.SparseIntArray

/** Un widget disponibile, con quello che serve per mostrarlo nell'elenco. */
@Immutable
data class WidgetChoice(val info: AppWidgetProviderInfo, val label: String, val app: String)

class WidgetActions(
    val openPicker: () -> Unit,
    val add: (WidgetChoice) -> Unit,
    val remove: (PlacedWidget) -> Unit,
    val resize: (PlacedWidget, WidgetSize) -> Unit,
    val reconfigure: (PlacedWidget) -> Unit,
    /** null se il widget non esiste più, per esempio dopo aver disinstallato l'app. */
    val view: (PlacedWidget) -> WidgetView?,
    val preview: suspend (WidgetChoice) -> Drawable?,
)

/** I widget sopra lo sfondo, in colonne che partono dall'angolo in alto a sinistra. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetArea(
    widgets: List<PlacedWidget>,
    colors: SparseIntArray?,
    actions: WidgetActions,
    /** La posizione di ogni widget sullo schermo, null quando sparisce. */
    onBounds: (Int, Rect?) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowColumn(
        modifier = modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        widgets.forEach { widget ->
            androidx.compose.runtime.key(widget.id) { HostedWidget(widget, colors, actions, onBounds) }
        }
    }
}

@Composable
private fun HostedWidget(
    widget: PlacedWidget,
    colors: SparseIntArray?,
    actions: WidgetActions,
    onBounds: (Int, Rect?) -> Unit,
) {
    DisposableEffect(widget.id) { onDispose { onBounds(widget.id, null) } }
    val view = remember(widget.id) { actions.view(widget) } ?: return
    val info = view.appWidgetInfo
    var menu by remember { mutableStateOf(false) }
    val density = LocalDensity.current.density
    val size = info?.sizeFor(widget.size, density) ?: SizeF(300f, 200f)
    val width = size.width.dp
    val height = size.height.dp

    LaunchedEffect(view, size) {
        // Anche i valori vecchi (min e max), che molti widget leggono ancora per scegliere il layout.
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.width.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.height.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
        }
        view.updateAppWidgetSize(options, listOf(size))
    }
    // La Home ignora i gesti che partono qui: scorrere dentro un widget non apre l'elenco app.
    Box(
        Modifier.onGloballyPositioned { onBounds(widget.id, it.boundsInRoot()) },
    ) {
        AndroidView(
            factory = { view.apply { onLongPress = { menu = true } } },
            modifier = Modifier
                .size(width, height)
                // Lo sfondo lo disegna il widget: qui solo gli angoli, come nel resto della Home.
                .clip(RoundedCornerShape(28.dp)),
            update = { if (colors != null) it.setColorResources(colors) else it.resetColorResources() },
        )
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            WidgetSize.entries.forEach { size ->
                DropdownMenuItem(
                    text = { Text(if (size == widget.size) "${size.label} ✓" else size.label) },
                    onClick = {
                        menu = false
                        actions.resize(widget, size)
                    },
                )
            }
            HorizontalDivider()
            if (info?.widgetFeatures?.and(AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE) != 0 &&
                info?.configure != null
            ) {
                DropdownMenuItem(text = { Text("Impostazioni") }, onClick = {
                    menu = false
                    actions.reconfigure(widget)
                })
            }
            DropdownMenuItem(text = { Text("Rimuovi") }, onClick = {
                menu = false
                actions.remove(widget)
            })
        }
    }
}

/** L'elenco dei widget installati, raggruppati per app. */
@Composable
fun WidgetPicker(
    choices: List<WidgetChoice>?,
    colors: SparseIntArray?,
    actions: WidgetActions,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = AttachedShape(Edge.Bottom),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = CornerSize + 20.dp).padding(top = 20.dp)) {
            Text("Widget", style = MaterialTheme.typography.headlineSmall)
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
                items(choices, key = { it.info.provider.flattenToString() }) { choice ->
                    ChoiceTile(choice, colors, actions)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChoiceTile(choice: WidgetChoice, colors: SparseIntArray?, actions: WidgetActions) {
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
                if (choice.info.previewLayout != 0) {
                    LivePreview(choice.info, colors, maxWidth, maxHeight)
                } else {
                    ImagePreview(choice, actions)
                }
            }
            Row { Text(choice.app, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            Text(
                choice.label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        // Sopra l'anteprima: i tocchi aggiungono il widget invece di arrivare ai suoi pulsanti.
        Box(Modifier.matchParentSize().combinedClickable(onClickLabel = "Aggiungi") { actions.add(choice) })
    }
}

private val PREVIEW_HEIGHT = 140.dp

/**
 * L'anteprima che il widget disegna da sé (Android 12 e successivi): resa alla sua misura vera e
 * rimpicciolita per stare nella casella, senza cambiarne le proporzioni.
 */
@Composable
private fun LivePreview(info: AppWidgetProviderInfo, colors: SparseIntArray?, boxWidth: Dp, boxHeight: Dp) {
    val size = info.naturalSize(LocalDensity.current.density)
    val scale = minOf(boxWidth.value / size.width, boxHeight.value / size.height, 1f)
    AndroidView(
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
