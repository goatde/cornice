package dev.cornice.launcher.ui

import android.util.SparseIntArray
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.R
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.config.FrameStyle
import dev.cornice.launcher.focus.FocusSettings
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.tiling.ShellState
import dev.cornice.launcher.widgets.MEDIA_WIDGET
import dev.cornice.launcher.widgets.PlacedWidget
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

class DrawerState(val open: Boolean, val apps: List<AppEntry>, val dockKeys: List<String>, val query: String)

data class HomeState(
    val now: Long,
    val battery: Battery?,
    val dock: List<AppEntry>,
    val drawer: DrawerState,
    /** C'è la finestra sopra le app: elenco, impostazioni e sfondi si disegnano lì, e qui no. */
    val overApps: Boolean,
    val focus: FocusState,
    val todayMinutes: Int,
    val timer: FocusSettings,
    val isDefaultLauncher: Boolean,
    val wallpapers: WallpaperState,
    val settings: SettingsState,
    /** La barra nascosta è stata richiamata: qui, oppure in una finestra sopra le app. */
    val railOut: Boolean,
    /** Falso quando la finestra attiva è di un'altra app. */
    val onTop: Boolean,
    /** Null se le finestre affiancate sono spente. */
    val workspaces: WorkspaceState?,
    val widgets: List<PlacedWidget>,
    val picker: WidgetPickerState,
)

class WidgetPickerState(
    val open: Boolean,
    /** null mentre si caricano. */
    val choices: List<WidgetChoice>?,
    val colors: SparseIntArray?,
)

class HomeActions(
    val app: AppActions,
    val openDrawer: () -> Unit,
    val toggleDrawer: () -> Unit,
    val closePanels: () -> Unit,
    val showRail: (Boolean) -> Unit,
    /** Da che altezza dello schermo parte la Home. */
    val placed: (Int) -> Unit,
    /** Se serve la linguetta: ha una finestra sua, sopra le app. */
    val handle: (Boolean) -> Unit,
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

/** Per quanto resta in vista il suggerimento del dock vuoto: appena si apre la Home, e dopo l'elenco. */
private const val FirstHintTime = 8_000L
private const val HintTime = 2_500L

/** Quanto deve scorrere il dito, dopo il primo movimento, perché sia un gesto. */
internal val SwipeDistance = 12.dp

@Composable
fun HomeScreen(state: HomeState, actions: HomeActions) {
    val systemBottom = systemBottom()
    val options = state.settings.options
    val hasTiles = state.workspaces?.let { it.apps[it.current].isNotEmpty() } == true
    // Senza il permesso la barra non può tornare sopra le finestre: finché ce ne sono resta in vista.
    val style = if (hasTiles && !state.settings.overApps) FrameStyle.Full else options.frame
    val clear = !state.drawer.open && !state.wallpapers.open && !state.picker.open && !state.settings.open
    val edges = rememberFrameEdges(
        style,
        railOut = state.railOut && !state.overApps,
        shown = !clear || state.railOut,
        systemBottom = systemBottom,
    )
    val handle = hasTiles && clear && style != FrameStyle.Full && !state.railOut
    LaunchedEffect(handle) { actions.handle(handle) }
    // I widget non seguono la barra che va e viene: ognuno si dovrebbe ridisegnare a ogni passo.
    val still = FrameInsets(
        left = if (options.frame == FrameStyle.Full) RailWidth else EdgeWidth,
        bottom = maxOf(EdgeWidth, systemBottom),
    )

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        LocalThemedIcons provides state.wallpapers.themedIcons,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val panelHeight = (maxHeight - still.top - still.bottom) * 0.94f
            val roomy = maxWidth > 900.dp
            val widgetBounds = remember { mutableStateMapOf<Int, Rect>() }
            var origin by remember { mutableStateOf(Offset.Zero) }
            var cardSize by remember { mutableStateOf<IntSize?>(null) }
            var dockSize by remember { mutableStateOf<IntSize?>(null) }
            val showStudy = options.showStudy
            val currentClear by rememberUpdatedState(clear)
            val currentStyle by rememberUpdatedState(style)
            val currentSettings by rememberUpdatedState(state.settings.open)
            // Con Shizuku Cornice sa quali finestre sono aperte; senza, potrebbe averle chiuse l'utente: allora conta
            // se la finestra attiva è sua, e toccando la Home il dock torna.
            val underWindows = hasTiles && (state.settings.shell == ShellState.Ready || !state.onTop)
            // Il dock vuoto è solo un suggerimento: si fa leggere all'inizio e dopo l'elenco, poi lascia lo sfondo.
            var hint by remember { mutableStateOf(true) }
            var hintTime by remember { mutableStateOf(FirstHintTime) }
            LaunchedEffect(state.drawer.open) {
                hint = true
                if (state.drawer.open) {
                    hintTime = HintTime
                } else {
                    delay(hintTime)
                    hint = false
                }
            }
            val dockUseful = !underWindows && (state.dock.isNotEmpty() || hint)
            val onWidget = { point: Offset -> widgetBounds.values.any { it.contains(point + origin) } }
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned {
                        origin = it.positionInRoot()
                        actions.placed(it.positionOnScreen().y.roundToInt())
                    }
                    .pointerInput(Unit) {
                        var start = Offset.Zero
                        // Un gesto fa una cosa sola: chiudere un pannello non apre subito il prossimo.
                        var done = false
                        // Conta la strada fatta in tutto: tra un evento e l'altro, con il dito lento o a 120 Hz, è poca.
                        var moved = 0f
                        var across = 0f
                        detectDragGestures(onDragStart = { start = it; done = false; moved = 0f; across = 0f }) { _, by ->
                            moved += by.y
                            across += by.x
                            if (done || onWidget(start)) return@detectDragGestures
                            if (currentStyle != FrameStyle.Full && abs(across) > abs(moved)) {
                                if (abs(across) > SwipeDistance.toPx()) {
                                    done = true
                                    actions.showRail(across > 0)
                                }
                                return@detectDragGestures
                            }
                            if (abs(moved) <= SwipeDistance.toPx()) return@detectDragGestures
                            done = true
                            when {
                                currentSettings -> if (moved < 0) actions.closePanels()
                                moved < 0 -> actions.openDrawer()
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
                // Con Shizuku Cornice sa quali finestre sono aperte; senza, potrebbe averle chiuse l'utente.
                val covered = state.settings.shell == ShellState.Ready && !state.settings.open &&
                    hasTiles
                CompositionLocalProvider(LocalCovered provides covered) {
                    WidgetArea(
                        state.widgets,
                        state.picker.colors,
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
                        modifier = Modifier.fillMaxSize().padding(still.asPadding()).clipToBounds(),
                    )
                }

                FrameWithRail(
                    edges,
                    RailState(state.now, state.battery, options, state.workspaces),
                    actions,
                    systemBottom,
                )

                // Tutto quello che è attaccato alla cornice la segue mentre si muove.
                Box(Modifier.fillMaxSize().insideFrame(edges).clipToBounds()) {
                    AnimatedVisibility(
                        visible = clear && showStudy,
                        modifier = Modifier.align(Alignment.CenterEnd),
                        enter = slideInHorizontally { it },
                        exit = slideOutHorizontally { it },
                    ) {
                        FocusCard(
                            state = state.focus,
                            todayMinutes = state.todayMinutes,
                            settings = state.timer,
                            onStart = actions.startFocus,
                            onStop = actions.stopFocus,
                            modifier = Modifier.onSizeChanged { cardSize = it },
                        )
                    }

                    if (!state.isDefaultLauncher) {
                        Button(
                            onClick = actions.becomeDefault,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
                        ) { Text(stringResource(R.string.become_default)) }
                    }

                    AnimatedVisibility(
                        // La prima volta si mostra comunque: i widget aspettano di sapere quanto posto prende.
                        visible = clear && (dockUseful || dockSize == null),
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter = slideInVertically { it },
                        exit = slideOutVertically { it },
                    ) {
                        Dock(
                            state.dock,
                            actions.app,
                            onApps = actions.openDrawer,
                            below = if (style == FrameStyle.None) EdgeWidth else 0.dp,
                            modifier = Modifier.onSizeChanged { dockSize = it },
                        )
                    }

                    if (!state.overApps) {
                        val picker = remember { MutableTransitionState(false) }
                        picker.targetState = state.picker.open
                        SlidingWidgetPicker(picker, state.picker, actions)

                        val wallpapers = remember { MutableTransitionState(false) }
                        wallpapers.targetState = state.wallpapers.open
                        SlidingWallpapers(wallpapers, state.wallpapers, actions.wallpapers)

                        val settings = remember { MutableTransitionState(false) }
                        settings.targetState = state.settings.open
                        SlidingSettings(settings, state.settings, state.now, actions.settings, panelHeight)

                        val slide = remember { MutableTransitionState(false) }
                        slide.targetState = state.drawer.open
                        SlidingDrawer(slide, state.drawer, actions, roomy, systemBottom)
                    }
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

/** La scelta dei widget che sale dal bordo in basso, uguale nella Home e sopra le app. */
@Composable
fun BoxScope.SlidingWidgetPicker(slide: MutableTransitionState<Boolean>, state: WidgetPickerState, actions: HomeActions) {
    AnimatedVisibility(
        visibleState = slide,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        WidgetPicker(
            state.choices,
            state.colors,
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
}

/** Gli sfondi che salgono dal bordo in basso, uguali nella Home e sopra le app. */
@Composable
fun BoxScope.SlidingWallpapers(slide: MutableTransitionState<Boolean>, state: WallpaperState, actions: WallpaperActions) {
    AnimatedVisibility(
        visibleState = slide,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        WallpaperPicker(
            state,
            actions,
            modifier = Modifier.widthIn(max = 1000.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } },
        )
    }
}

/** Le impostazioni che scendono dal bordo in alto, uguali nella Home e sopra le app. */
@Composable
fun BoxScope.SlidingSettings(
    slide: MutableTransitionState<Boolean>,
    state: SettingsState,
    now: Long,
    actions: SettingsActions,
    maxHeight: Dp,
) {
    AnimatedVisibility(
        visibleState = slide,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = slideInVertically { -it },
        exit = slideOutVertically { -it },
    ) {
        SettingsPanel(
            state,
            now.toLocalTime().toLocalDate(),
            actions,
            modifier = Modifier
                .widthIn(max = 1060.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .pointerInput(Unit) { detectTapGestures { } },
        )
    }
}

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
