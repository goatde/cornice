package dev.cornice.launcher.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Bundle
import android.util.SizeF
import android.util.SparseIntArray
import androidx.compose.ui.res.stringResource
import dev.cornice.launcher.R
import dev.cornice.launcher.widgets.PlacedWidget
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import dev.cornice.launcher.widgets.WidgetView
import dev.cornice.launcher.widgets.isBuiltIn

/** I puntini delle pagine: compaiono mentre scorri e poco dopo si spengono. */
@Composable
fun PageDots(pages: Int, current: Int, scrolling: Boolean, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(scrolling, current) {
        if (scrolling) {
            visible = true
        } else {
            delay(2500)
            visible = false
        }
    }
    val alpha by animateFloatAsState(if (visible && pages > 1) 1f else 0f, label = "dots")
    Column(modifier.alpha(alpha), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(pages) { index ->
            Box(
                Modifier
                    .size(if (index == current) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (index == current) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    ),
            )
        }
    }
}

/** L'ultima pagina: aggiunge un widget al pannello. */
@Composable
fun AddWidgetPage(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        FilledTonalButton(onClick = onAdd) { Text(stringResource(R.string.add_widget)) }
    }
}

/** A tablet bloccato i widget delle app non si vedono: possono mostrare posta o appuntamenti. */
@Composable
fun UnlockPage(onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        FilledTonalButton(onClick = onUnlock) { Text(stringResource(R.string.unlock_for_widgets)) }
    }
}

/** Tra un widget e l'altro: il tempo di qualche fotogramma, e di accorgersi di un dito che scorre. */
private const val BETWEEN_WIDGETS_MS = 80L

/**
 * Le viste dei widget delle app. Crearne una ferma il disegno anche per decimi di secondo: si fa una
 * alla volta e mai mentre si scorre, dalla pagina più vicina, e si tengono finché il pannello è aperto.
 */
@Composable
fun rememberWidgetViews(widgets: PanelWidgets, pager: PagerState, onLoaded: () -> Unit): Map<Int, WidgetView> {
    val views = remember { mutableStateMapOf<Int, WidgetView>() }
    val loaded by rememberUpdatedState(onLoaded)
    LaunchedEffect(widgets.pages, widgets.unlocked) {
        val waiting = widgets.pages.flatMapIndexed { page, tiles ->
            tiles.filterNot { it.isBuiltIn() }.map { it to page + 1 }
        }.toMutableList()
        views.keys.retainAll(waiting.map { it.first.id }.toSet())
        waiting.removeAll { it.first.id in views }
        suspend fun still() {
            delay(BETWEEN_WIDGETS_MS)
            snapshotFlow { pager.isScrollInProgress }.first { !it }
        }
        // Da bloccato non si vedono, quindi non si creano.
        while (widgets.unlocked && waiting.isNotEmpty()) {
            still()
            val next = waiting.minBy { abs(it.second - pager.currentPage) }
            waiting.remove(next)
            widgets.actions.view(next.first)?.let { views[next.first.id] = it }
        }
        still()
        loaded()
    }
    return views
}

private fun sizeOptions(size: SizeF) = Bundle().apply {
    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.width.toInt())
    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.height.toInt())
    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
    putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(size))
}

/**
 * Dice all'app la misura del widget, solo se è cambiata: ogni volta Android riscrive su disco i dati di
 * tutti i widget, e intanto chi ne chiede uno aspetta. Per lo stesso motivo non va fatto dal thread principale.
 */
private fun tellSize(context: Context, id: Int, size: SizeF) {
    val manager = AppWidgetManager.getInstance(context)
    val known = manager.getAppWidgetOptions(id)
    val same = known.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java) == listOf(size) &&
        known.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) == size.width.toInt() &&
        known.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) == size.height.toInt()
    // Non updateAppWidgetSize, che toglierebbe dalla misura il bordo che nel pannello non c'è.
    if (!same) manager.updateAppWidgetOptions(id, sizeOptions(size))
}

/** Il widget di un'app nel pannello, grande quanto lo spazio che gli si dà. */
@Composable
fun WidgetPage(
    widget: PlacedWidget,
    /** null finché non è pronta: al suo posto c'è un riquadro vuoto. */
    view: WidgetView?,
    colors: SparseIntArray?,
    actions: WidgetActions,
    items: List<MenuItem>,
    modifier: Modifier = Modifier,
) {
    if (view == null) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(28.dp)))
        return
    }
    val info = view.appWidgetInfo
    var menu by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier) {
        val size = SizeF(maxWidth.value, maxHeight.value)
        var sized by remember { mutableStateOf(false) }
        LaunchedEffect(view, size) {
            // Mentre i riquadri si muovono la misura cambia a ogni fotogramma: si avvisa l'app alla fine.
            if (sized) delay(150)
            sized = true
            withContext(Dispatchers.IO) { tellSize(view.context, widget.id, size) }
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                factory = {
                    view.apply {
                        // Spostato in un'altra pagina, il widget è ancora dentro quella di prima.
                        (parent as? ViewGroup)?.removeView(this)
                        onLongPress = { menu = true }
                        // Il bordo vuoto che Android mette attorno ai widget: qui i riquadri si toccano già
                        // con la distanza giusta.
                        setPadding(0, 0, 0, 0)
                    }
                },
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)),
                update = { if (colors != null) it.setColorResources(colors) else it.resetColorResources() },
            )
            val settings = info?.configure != null &&
                info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
            TileMenu(
                menu,
                if (settings) listOf(MenuItem(R.string.settings) { actions.reconfigure(widget) }) + items else items,
            ) { menu = false }
        }
    }
}
