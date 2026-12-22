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

/** Il widget di un'app nel pannello, grande quanto lo spazio che gli si dà. */
@Composable
fun WidgetPage(
    widget: PlacedWidget,
    colors: SparseIntArray?,
    actions: WidgetActions,
    items: List<MenuItem>,
    modifier: Modifier = Modifier,
) {
    val view = remember(widget.id) { actions.view(widget) } ?: return
    val info = view.appWidgetInfo
    var menu by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier) {
        val size = SizeF(maxWidth.value, maxHeight.value)
        var sized by remember { mutableStateOf(false) }
        LaunchedEffect(view, size) {
            // Mentre i riquadri si muovono la misura cambia a ogni fotogramma: si avvisa l'app alla fine.
            if (sized) delay(150)
            sized = true
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.width.toInt())
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.height.toInt())
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
                putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(size))
            }
            // Non updateAppWidgetSize, che toglierebbe dalla misura il bordo tolto qui sotto.
            view.updateAppWidgetOptions(options)
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                factory = {
                    view.apply {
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
