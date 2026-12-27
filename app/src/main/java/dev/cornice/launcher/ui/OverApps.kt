package dev.cornice.launcher.ui

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.config.FrameStyle
import kotlinx.coroutines.delay

/**
 * Quanto può restare senza focus prima di considerarla nascosta. A piccoli passi: se Cornice è
 * bloccata mentre si aprono le app, l'avviso del focus è in coda e non deve scadere il tempo.
 */
private const val HIDDEN_STEPS = 10
/** Mai vista: di solito davanti c'è un'app che nasconde gli overlay, e l'utente aspetta l'elenco. */
private const val NEVER_SEEN_STEPS = 5
private const val HIDDEN_STEP = 200L

/** I menu sono finestre a parte: quando il focus è loro, Cornice si vede ancora. */
private val LocalMenuFocus = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/** Da mettere dentro ogni menu che si può aprire sopra le app. */
@Composable
fun ReportMenuFocus() {
    val report = LocalMenuFocus.current
    val focused = LocalWindowInfo.current.isWindowFocused
    DisposableEffect(focused) {
        report(focused)
        onDispose { report(false) }
    }
}

/** Il menu di un pallino. [anchor] è il pallino in pixel dello schermo: sta nella finestra della Home. */
class DotMenu(val index: Int, val apps: List<AppEntry>, val anchor: IntRect)

/** Quello che Cornice mostra sopra le altre app: l'elenco, il menu di un pallino, le impostazioni, gli sfondi o la scelta dei widget. */
@Composable
fun OverApps(
    drawer: DrawerState,
    settings: SettingsState,
    wallpapers: WallpaperState,
    widgets: WidgetPickerState,
    menu: DotMenu?,
    /** La barra nascosta, richiamata sopra le finestre. */
    railOut: Boolean,
    rail: RailState,
    /** Da che altezza parte la Home: se c'è la barra di stato sta più in basso, e la cornice deve combaciare. */
    homeTop: Int,
    actions: HomeActions,
    /** Il pannello sta rientrando: non deve più prendere tocchi. */
    onClosing: () -> Unit,
    onClosed: () -> Unit,
    /** Impostazioni e finestre dei permessi nascondono gli overlay. Vero se non si è mai vista. */
    onHidden: (Boolean) -> Unit,
) {
    val slide = remember { MutableTransitionState(false) }
    slide.targetState = drawer.open
    val settingsSlide = remember { MutableTransitionState(false) }
    settingsSlide.targetState = settings.open
    val wallpaperSlide = remember { MutableTransitionState(false) }
    wallpaperSlide.targetState = wallpapers.open
    val pickerSlide = remember { MutableTransitionState(false) }
    pickerSlide.targetState = widgets.open
    val open = widgets.open || drawer.open || menu != null || railOut || settings.open || wallpapers.open
    val style = rail.options.frame
    val systemBottom = systemBottom()
    // Parte da nascosta: appena aperta la finestra, la barra deve scorrere dentro e non comparire di colpo.
    var out by remember { mutableStateOf(false) }
    LaunchedEffect(railOut) { out = railOut }
    val edges = rememberFrameEdges(style, railOut = out, shown = open, systemBottom = systemBottom)
    val railIn by remember(edges, style) { derivedStateOf { style == FrameStyle.Full || edges.insets.left <= EdgeWidth } }
    val gone = !open && railIn && listOf(slide, settingsSlide, wallpaperSlide, pickerSlide).all { it.isIdle && !it.currentState }
    // Le impostazioni pendono dall'alto: si chiudono in su, come nella Home. Il resto in giù.
    val closesUp by rememberUpdatedState(settings.open)
    LaunchedEffect(open) { if (!open) onClosing() }
    LaunchedEffect(gone) { if (gone) onClosed() }

    // Android non avvisa quando nasconde la finestra, ma allora il focus non c'è.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var menuFocused by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(false) }
    val focused = windowFocused || menuFocused
    LaunchedEffect(open, focused) {
        if (focused) {
            seen = true
        } else if (open) {
            repeat(if (seen) HIDDEN_STEPS else NEVER_SEEN_STEPS) { delay(HIDDEN_STEP) }
            onHidden(!seen)
        }
    }

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        LocalThemedIcons provides wallpapers.themedIcons,
        LocalMenuFocus provides { menuFocused = it },
    ) {
        var origin by remember { mutableStateOf<IntOffset?>(null) }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { origin = it.positionOnScreen().round() }
                // Scorrere non è toccare: in su l'elenco resta aperto, in giù si chiude come nella Home.
                .pointerInput(Unit) {
                    var moved = 0f
                    detectVerticalDragGestures(onDragStart = { moved = 0f }) { _, dy ->
                        val before = moved
                        moved += if (closesUp) -dy else dy
                        if (before <= SwipeDistance.toPx() && moved > SwipeDistance.toPx()) actions.closePanels()
                    }
                }
                .pointerInput(Unit) { detectTapGestures { actions.closePanels() } },
        ) {
            val roomy = maxWidth > 900.dp
            val above = with(LocalDensity.current) { (homeTop - (origin?.y ?: 0)).coerceAtLeast(0).toDp() }
            val panelHeight = (maxHeight - above - EdgeWidth - maxOf(EdgeWidth, systemBottom)) * 0.94f
            // Con la barra ferma la cornice è quella della Home, che si vede dietro: qui coprirebbe i suoi tasti.
            if (style != FrameStyle.Full && (railOut || !railIn)) {
                // Con una tastiera i tasti andrebbero alla barra invece che alla ricerca, e lo spazio la premerebbe.
                Box(Modifier.fillMaxSize().padding(top = above).focusProperties { canFocus = !drawer.open }) {
                    FrameWithRail(edges, rail, actions, systemBottom)
                }
            }
            Box(Modifier.fillMaxSize().insideFrame(edges).clipToBounds()) {
                SlidingDrawer(slide, drawer, actions, roomy, systemBottom)
            }
            Box(Modifier.fillMaxSize().padding(top = above).insideFrame(edges).clipToBounds()) {
                SlidingWidgetPicker(pickerSlide, widgets, actions)
                SlidingWallpapers(wallpaperSlide, wallpapers, actions.wallpapers)
                SlidingSettings(settingsSlide, settings, rail.now, actions.settings, panelHeight)
            }
            val corner = origin
            if (menu != null && corner != null) {
                with(LocalDensity.current) {
                    Box(
                        Modifier
                            .offset { menu.anchor.topLeft - corner }
                            .size(menu.anchor.width.toDp(), menu.anchor.height.toDp()),
                    ) {
                        DropdownMenu(true, onDismissRequest = actions.closePanels) {
                            ReportMenuFocus()
                            DotMenuItems(menu.index, menu.apps, actions.workspaces)
                        }
                    }
                }
            }
        }
    }
}
