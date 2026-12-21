package dev.cornice.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.round
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import android.util.SparseIntArray
import androidx.compose.ui.platform.LocalDensity
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.tiling.Tile
import dev.cornice.launcher.tiling.holeInsets
import dev.cornice.launcher.widgets.MEDIA_WIDGET
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase

class DrawerState(val open: Boolean, val apps: List<AppEntry>, val dockKeys: List<String>, val query: String)

data class HomeState(
    val now: Long,
    val battery: Battery?,
    val dock: List<AppEntry>,
    val drawer: DrawerState,
    /** L'elenco è in una finestra sopra le app: qui non si disegna. */
    val drawerOverApps: Boolean,
    val focus: FocusState,
    val todayMinutes: Int,
    val isDefaultLauncher: Boolean,
    val wallpapers: WallpaperState,
    val settings: SettingsState,
    /** Null se le finestre affiancate sono spente. */
    val workspaces: WorkspaceState?,
    /** Il foro della cornice attorno alle app affiancate, in pixel dello schermo; null senza. */
    val windowHole: Tile? = null,
    val widgets: List<PlacedWidget>,
    val widgetColors: SparseIntArray?,
    val widgetPickerOpen: Boolean,
    val widgetChoices: List<WidgetChoice>?,
)

class HomeActions(
    val app: AppActions,
    val openDrawer: () -> Unit,
    val toggleDrawer: () -> Unit,
    val closePanels: () -> Unit,
    val query: (String) -> Unit,
    val startFocus: (Phase, Int) -> Unit,
    val stopFocus: () -> Unit,
    val openPanel: () -> Unit,
    val becomeDefault: () -> Unit,
    val wallpapers: WallpaperActions,
    val settings: SettingsActions,
    val widgets: WidgetActions,
    val workspaces: WorkspaceActions,
)

@Composable
fun HomeScreen(state: HomeState, actions: HomeActions) {
    val systemBottom = systemBottom()
    val insets = frameInsets(systemBottom)

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        LocalThemedIcons provides state.wallpapers.themedIcons,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Solo il disegno segue le finestre: widget, dock e pannelli restano dove sono. Il foro è in pixel
            // dello schermo, e la Home non parte sempre da 0: con la barra di stato in vista scende sotto.
            val hole = state.windowHole
            var corner by remember { mutableStateOf<IntRect?>(null) }
            val at = corner
            val drawn = if (hole == null || at == null) insets else {
                with(LocalDensity.current) {
                    holeInsets(hole, Tile(at.left, at.top, at.right, at.bottom)).let { (l, t, r, b) ->
                        FrameInsets(l.toDp(), t.toDp(), r.toDp(), b.toDp())
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { corner = IntRect(it.positionOnScreen().round(), it.size) }
                    .wallpaperFrame(MaterialTheme.colorScheme.surfaceContainer, drawn),
            )
            val panelHeight = (maxHeight - insets.top - insets.bottom) * 0.94f
            val roomy = maxWidth > 900.dp
            val widgetBounds = remember { mutableStateMapOf<Int, Rect>() }
            var origin by remember { mutableStateOf(Offset.Zero) }
            var cardSize by remember { mutableStateOf<IntSize?>(null) }
            var dockSize by remember { mutableStateOf<IntSize?>(null) }
            val showStudy = state.settings.options.showStudy
            val clear = !state.drawer.open && !state.wallpapers.open && !state.widgetPickerOpen && !state.settings.open
            val currentClear by rememberUpdatedState(clear)
            val currentSettings by rememberUpdatedState(state.settings.open)
            val onWidget = { point: Offset -> widgetBounds.values.any { it.contains(point + origin) } }
            Rail(
                now = state.now,
                battery = state.battery,
                onApps = actions.toggleDrawer,
                onWallpapers = actions.wallpapers.toggle,
                onPanel = actions.openPanel,
                onSettings = actions.settings.toggle,
                workspaces = state.workspaces,
                onWorkspace = actions.workspaces,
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

                if (!state.drawerOverApps) {
                    val slide = remember { MutableTransitionState(false) }
                    slide.targetState = state.drawer.open
                    SlidingDrawer(slide, state.drawer, actions, roomy, systemBottom)
                }
            }
        }
    }
}

/**
 * Quanto spazio prendono in basso i tasti di navigazione. Con i gesti la barra non si tocca e la cornice resta
 * spessa come sugli altri lati: la maniglia si disegna sopra. La tastiera non conta: la Home non si deforma.
 */
@Composable
fun systemBottom(): Dp = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()

fun frameInsets(systemBottom: Dp) = FrameInsets(bottom = maxOf(EdgeWidth, systemBottom))

/**
 * L'elenco che sale dal bordo in basso, uguale nella Home e sopra le app. Con la tastiera aperta sale sopra di
 * lei, e solo lui: [systemBottom] è già tolto dal riquadro che lo contiene.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.SlidingDrawer(
    slide: MutableTransitionState<Boolean>,
    state: DrawerState,
    actions: HomeActions,
    roomy: Boolean,
    systemBottom: Dp,
) {
    AnimatedVisibility(
        visibleState = slide,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        val typing = WindowInsets.isImeVisible
        Drawer(
            apps = state.apps,
            dockKeys = state.dockKeys,
            query = state.query,
            onQuery = actions.query,
            actions = actions.app,
            modifier = Modifier
                .consumeWindowInsets(PaddingValues(bottom = systemBottom))
                .imePadding()
                .widthIn(max = if (roomy) 820.dp else 700.dp)
                .fillMaxWidth()
                .fillMaxHeight(if (typing) 1f else 0.82f)
                .pointerInput(Unit) { detectTapGestures { } },
        )
    }
}
