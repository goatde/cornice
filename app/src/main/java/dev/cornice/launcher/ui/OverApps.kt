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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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

/** Quello che Cornice mostra sopra le altre app: l'elenco oppure il menu di un pallino. */
@Composable
fun OverApps(
    drawer: DrawerState,
    themedIcons: Boolean,
    menu: DotMenu?,
    actions: HomeActions,
    /** Il pannello sta rientrando: non deve più prendere tocchi. */
    onClosing: () -> Unit,
    onClosed: () -> Unit,
    /** Impostazioni e finestre dei permessi nascondono gli overlay. Vero se non si è mai vista. */
    onHidden: (Boolean) -> Unit,
) {
    val slide = remember { MutableTransitionState(false) }
    slide.targetState = drawer.open
    val open = drawer.open || menu != null
    val gone = !open && slide.isIdle && !slide.currentState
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
        LocalThemedIcons provides themedIcons,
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
                        moved += dy
                        if (before <= SwipeDistance.toPx() && moved > SwipeDistance.toPx()) actions.closePanels()
                    }
                }
                .pointerInput(Unit) { detectTapGestures { actions.closePanels() } },
        ) {
            val roomy = maxWidth > 900.dp
            val systemBottom = systemBottom()
            Box(Modifier.fillMaxSize().padding(frameInsets(systemBottom).asPadding()).clipToBounds()) {
                SlidingDrawer(slide, drawer, actions, roomy, systemBottom)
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
