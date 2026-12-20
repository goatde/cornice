package dev.cornice.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.heightIn
import kotlin.math.abs
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import android.util.SparseIntArray
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.widgets.MEDIA_WIDGET
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase

data class HomeState(
    val now: Long,
    val battery: Battery?,
    val apps: List<AppEntry>,
    val dock: List<AppEntry>,
    val dockKeys: List<String>,
    val drawerOpen: Boolean,
    val query: String,
    val focus: FocusState,
    val todayMinutes: Int,
    val isDefaultLauncher: Boolean,
    val wallpapers: WallpaperState,
    val settings: SettingsState,
    val widgets: List<PlacedWidget>,
    val widgetColors: SparseIntArray?,
    val widgetPickerOpen: Boolean,
    val widgetChoices: List<WidgetChoice>?,
)

class HomeActions(
    val app: AppActions,
    val openDrawer: () -> Unit,
    val closePanels: () -> Unit,
    val query: (String) -> Unit,
    val startFocus: (Phase, Int) -> Unit,
    val stopFocus: () -> Unit,
    val openPanel: () -> Unit,
    val becomeDefault: () -> Unit,
    val wallpapers: WallpaperActions,
    val settings: SettingsActions,
    val widgets: WidgetActions,
)

@Composable
fun HomeScreen(state: HomeState, actions: HomeActions) {
    val systemBottom = WindowInsets.navigationBars.union(WindowInsets.ime).asPaddingValues().calculateBottomPadding()
    val insets = FrameInsets(bottom = maxOf(EdgeWidth, systemBottom))

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        LocalThemedIcons provides state.wallpapers.themedIcons,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .wallpaperFrame(MaterialTheme.colorScheme.surfaceContainer, insets),
        ) {
            val panelHeight = (maxHeight - insets.top - insets.bottom) * 0.94f
            val roomy = maxWidth > 900.dp
            val widgetBounds = remember { mutableStateMapOf<Int, Rect>() }
            var origin by remember { mutableStateOf(Offset.Zero) }
            var cardSize by remember { mutableStateOf<IntSize?>(null) }
            var dockSize by remember { mutableStateOf<IntSize?>(null) }
            val showStudy = state.settings.options.showStudy
            val clear = !state.drawerOpen && !state.wallpapers.open && !state.widgetPickerOpen && !state.settings.open
            val currentClear by rememberUpdatedState(clear)
            val currentSettings by rememberUpdatedState(state.settings.open)
            val onWidget = { point: Offset -> widgetBounds.values.any { it.contains(point + origin) } }
            Rail(
                now = state.now,
                battery = state.battery,
                onApps = { if (state.drawerOpen) actions.closePanels() else actions.openDrawer() },
                onWallpapers = actions.wallpapers.toggle,
                onPanel = actions.openPanel,
                onSettings = actions.settings.toggle,
                modifier = Modifier.padding(bottom = insets.bottom),
            )

            Box(
                Modifier
                    .fillMaxSize()
                    .padding(insets.asPadding())
                    .clipToBounds()
                    .onGloballyPositioned { origin = it.positionInRoot() }
                    .pointerInput(Unit) {
                        var start = Offset.Zero
                        // Un gesto fa una cosa sola: chiudere un pannello non apre subito il prossimo.
                        var done = false
                        detectVerticalDragGestures(onDragStart = { start = it; done = false }) { _, dy ->
                            if (done || onWidget(start) || abs(dy) <= 12f) return@detectVerticalDragGestures
                            done = true
                            when {
                                currentSettings -> if (dy < 0) actions.closePanels()
                                dy < 0 -> actions.openDrawer()
                                currentClear -> actions.settings.toggle()
                                else -> actions.closePanels()
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { if (!onWidget(it)) actions.closePanels() },
                            onLongPress = { if (!onWidget(it)) actions.widgets.openPicker() },
                        )
                    },
            ) {
                WidgetArea(
                    state.widgets,
                    state.widgetColors,
                    actions.widgets,
                    onBounds = { id, bounds -> if (bounds == null) widgetBounds.remove(id) else widgetBounds[id] = bounds },
                    side = if (roomy) 240.dp else 0.dp,
                    // I posti sopra e sotto lo studio, e ai lati del dock, sono liberi come gli altri.
                    keep = remember(cardSize, dockSize, showStudy) {
                        val dock = dockSize
                        val card = cardSize
                        if (dock == null || (showStudy && card == null)) null
                        else listOfNotNull(
                            Keep(dock, Alignment.BottomCenter),
                            card?.takeIf { showStudy }?.let { Keep(it, Alignment.CenterEnd) },
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                AnimatedVisibility(
                    visible = clear && showStudy,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    enter = slideInHorizontally { it },
                    exit = slideOutHorizontally { it },
                ) {
                    FocusCard(
                        state = state.focus,
                        todayMinutes = state.todayMinutes,
                        onStart = actions.startFocus,
                        onStop = actions.stopFocus,
                        modifier = Modifier.onSizeChanged { cardSize = it },
                    )
                }

                if (!state.isDefaultLauncher) {
                    Button(
                        onClick = actions.becomeDefault,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
                    ) { Text("Usa Cornice come schermata Home") }
                }

                AnimatedVisibility(
                    visible = clear,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                ) {
                    Dock(
                        state.dock,
                        actions.app,
                        onApps = actions.openDrawer,
                        modifier = Modifier.onSizeChanged { dockSize = it },
                    )
                }

                AnimatedVisibility(
                    visible = state.widgetPickerOpen,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                ) {
                    WidgetPicker(
                        state.widgetChoices,
                        state.widgetColors,
                        actions.widgets,
                        modifier = Modifier
                            .widthIn(max = 1000.dp)
                            .fillMaxWidth()
                            .fillMaxHeight(0.82f)
                            .pointerInput(Unit) { detectTapGestures { } },
                        onClose = actions.closePanels,
                        // Il timer no: nella Home c'è già la colonna dello studio.
                        builtIn = listOf(MEDIA_WIDGET),
                    )
                }

                AnimatedVisibility(
                    visible = state.wallpapers.open,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                ) {
                    WallpaperPicker(
                        state.wallpapers,
                        actions.wallpapers,
                        modifier = Modifier
                            .widthIn(max = 1000.dp)
                            .fillMaxWidth()
                            .pointerInput(Unit) { detectTapGestures { } },
                    )
                }

                AnimatedVisibility(
                    visible = state.settings.open,
                    modifier = Modifier.align(Alignment.TopCenter),
                    enter = slideInVertically { -it },
                    exit = slideOutVertically { -it },
                ) {
                    SettingsPanel(
                        state.settings,
                        state.now.toLocalTime().toLocalDate(),
                        actions.settings,
                        modifier = Modifier
                            .widthIn(max = 1060.dp)
                            .fillMaxWidth()
                            .heightIn(max = panelHeight)
                            .pointerInput(Unit) { detectTapGestures { } },
                    )
                }

                AnimatedVisibility(
                    visible = state.drawerOpen,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                ) {
                    Drawer(
                        apps = state.apps,
                        dockKeys = state.dockKeys,
                        query = state.query,
                        onQuery = actions.query,
                        actions = actions.app,
                        modifier = Modifier
                            .widthIn(max = if (roomy) 820.dp else 700.dp)
                            .fillMaxWidth()
                            .fillMaxHeight(if (systemBottom > 200.dp) 1f else 0.82f)
                            .pointerInput(Unit) { detectTapGestures { } },
                    )
                }
            }
        }
    }
}
