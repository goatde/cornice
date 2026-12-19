package dev.cornice.launcher.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Bundle
import android.util.SizeF
import android.util.SparseIntArray
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.cornice.launcher.widgets.PlacedWidget
import kotlinx.coroutines.delay

/**
 * I widget del pannello, uno per pagina, grandi quanto la loro metà di schermo. Si scorre in alto
 * e in basso; i puntini compaiono mentre scorri, per dire che ci sono altre pagine. L'ultima
 * pagina serve ad aggiungerne uno.
 */
@Composable
fun PanelWidgetPager(
    list: List<PlacedWidget>,
    colors: SparseIntArray?,
    actions: WidgetActions,
    onBounds: (Int, Rect?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = list.size + 1
    // Il numero di pagine cambia aggiungendo e togliendo widget: il pager deve leggerlo sempre.
    val count by rememberUpdatedState(pages)
    val pager = rememberPagerState { count }
    // Un widget appena aggiunto si mostra subito, invece di restare sulla pagina "Aggiungi".
    var known by remember { mutableStateOf(list.size) }
    LaunchedEffect(list.size) {
        if (list.size > known) pager.animateScrollToPage(list.size - 1)
        known = list.size
    }
    var dotsVisible by remember { mutableStateOf(true) }
    LaunchedEffect(pager.isScrollInProgress, pager.currentPage) {
        if (pager.isScrollInProgress) {
            dotsVisible = true
        } else {
            delay(2500)
            dotsVisible = false
        }
    }
    val dotsAlpha by animateFloatAsState(if (dotsVisible && pages > 1) 1f else 0f, label = "dots")

    Box(modifier) {
        VerticalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().padding(end = 28.dp),
            pageSpacing = 24.dp,
            key = { if (it < list.size) list[it].id else -1 },
        ) { page ->
            if (page < list.size) {
                WidgetPage(list[page], colors, actions, onBounds)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    FilledTonalButton(onClick = actions.openPicker) { Text("Aggiungi un widget") }
                }
            }
        }
        Column(
            Modifier.align(Alignment.CenterEnd).alpha(dotsAlpha),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(pages) { index ->
                Box(
                    Modifier
                        .size(if (index == pager.currentPage) 10.dp else 8.dp)
                        .clip(CircleShape)
                        .background(
                            if (index == pager.currentPage) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        ),
                )
            }
        }
    }
}

@Composable
private fun WidgetPage(
    widget: PlacedWidget,
    colors: SparseIntArray?,
    actions: WidgetActions,
    onBounds: (Int, Rect?) -> Unit,
) {
    DisposableEffect(widget.id) { onDispose { onBounds(widget.id, null) } }
    val view = remember(widget.id) { actions.view(widget) } ?: return
    val info = view.appWidgetInfo
    var menu by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val size = SizeF(maxWidth.value, maxHeight.value)
        LaunchedEffect(view, size) {
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.width.toInt())
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.height.toInt())
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
            }
            view.updateAppWidgetSize(options, listOf(size))
        }
        Box(Modifier.fillMaxSize().onGloballyPositioned { onBounds(widget.id, it.boundsInRoot()) }) {
            AndroidView(
                factory = { view.apply { onLongPress = { menu = true } } },
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)),
                update = { if (colors != null) it.setColorResources(colors) else it.resetColorResources() },
            )
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                shape = RoundedCornerShape(20.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                if (info?.widgetFeatures?.and(AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE) != 0 &&
                    info?.configure != null
                ) {
                    DropdownMenuItem(text = { Text("Impostazioni") }, onClick = {
                        menu = false
                        actions.reconfigure(widget)
                    })
                }
                DropdownMenuItem(text = { Text("Aggiungi un widget") }, onClick = {
                    menu = false
                    actions.openPicker()
                })
                DropdownMenuItem(text = { Text("Rimuovi") }, onClick = {
                    menu = false
                    actions.remove(widget)
                })
            }
        }
    }
}
