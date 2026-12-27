package dev.cornice.launcher.ui

import android.util.SparseIntArray
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.lerp
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.BUILT_IN
import dev.cornice.launcher.widgets.TIMER_WIDGET
import dev.cornice.launcher.widgets.isBuiltIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FocusSettings
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase

/**
 * I widget del pannello. Si vedono solo a tablet sbloccato: il pannello sta anche sopra la
 * schermata di blocco, e lì non deve mostrare posta, calendario o altro di personale.
 */
class PanelWidgets(
    val pages: List<List<PlacedWidget>>,
    val colors: SparseIntArray?,
    val unlocked: Boolean,
    val pickerOpen: Boolean,
    val choices: List<WidgetChoice>?,
    val actions: WidgetActions,
    val closePicker: () -> Unit,
    /** Apre lo sblocco di sistema (PIN, impronta) restando nel pannello. */
    val unlock: () -> Unit,
    /** Il widget appena aggiunto, di cui mostrare la pagina. */
    val added: Int?,
    val addedSeen: () -> Unit,
    /** Apre l'elenco per aggiungere un widget a una pagina che c'è già. */
    val addTo: (Int) -> Unit,
    val swap: (Int, Int) -> Unit,
    val separate: (Int) -> Unit,
    val join: (Int) -> Unit,
    val startTimer: (Phase, Int) -> Unit,
    val stopTimer: () -> Unit,
) {
    /** Gli stessi, ma avvisando di quale widget cambia pagina, per scorrere fin lì con lui. */
    fun following(onMove: (Int) -> Unit) = PanelWidgets(
        pages, colors, unlocked, pickerOpen, choices, actions, closePicker, unlock, added, addedSeen, addTo,
        swap,
        separate = {
            onMove(it)
            separate(it)
        },
        join = {
            onMove(it)
            join(it)
        },
        startTimer, stopTimer,
    )
}

data class PanelState(
    val now: Long,
    val battery: Battery?,
    val focus: FocusState,
    val todayMinutes: Int,
    val weekMinutes: Int,
    val nextAlarm: Long?,
    val sensorAllowed: Boolean,
    val screensaverOn: Boolean,
    /** Le scelte del timer. */
    val timer: FocusSettings = FocusSettings(),
    /** Aperto per il timer: l'anello ha la sua pagina anche se il widget non c'è. Cresce a ogni apertura, 0 se no. */
    val timerOpened: Int = 0,
)

@Composable
fun PanelScreen(
    state: PanelState,
    onEnableSensor: () -> Unit,
    onScreensaver: () -> Unit,
    onExit: () -> Unit,
    widgets: PanelWidgets,
    onSkip: () -> Unit,
    onExtend: () -> Unit,
    /** I widget sono pronti e il pannello è fermo: può partire il lavoro meno urgente. */
    onLoaded: () -> Unit,
) {
    // Come i reel: la prima pagina è il pannello, poi le pagine dei widget e in fondo "Aggiungi".
    // Da bloccato si vedono solo i widget di Cornice, timer e musica, come fa Android nella sua
    // schermata di blocco; poi una pagina che chiede lo sblocco. Se non ce ne sono c'è la prima
    // pagina, e scorrere chiede subito lo sblocco.
    val guest = state.timerOpened > 0 && widgets.pages.none { page -> page.any { it.id == TIMER_WIDGET } }
    val all = if (guest) widgets.pages + listOf(listOf(PlacedWidget(TIMER_WIDGET, null))) else widgets.pages
    val shown = if (widgets.unlocked) all
    else all.map { page -> page.filter { it.isBuiltIn() } }.filter { it.isNotEmpty() }
    val pages = if (widgets.unlocked || shown.isNotEmpty()) shown.size + 2 else 1
    val timerPage = shown.indexOfFirst { page -> page.any { it.id == TIMER_WIDGET } } + 1
    val count by rememberUpdatedState(pages)
    val pager = rememberPagerState { count }
    val views = rememberWidgetViews(widgets, pager, onLoaded)
    // Le altre pagine si preparano fuori dallo schermo, ma solo dopo che la prima si è vista.
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        opened = true
    }
    var openAfterUnlock by remember { mutableStateOf(false) }
    LaunchedEffect(widgets.unlocked) {
        if (!widgets.unlocked) {
            // Se stai studiando, al risveglio c'è l'anello e non il pannello.
            pager.scrollToPage(if (state.focus.running) timerPage else 0)
        } else if (openAfterUnlock) {
            val target = shown.indexOfFirst { page -> page.any { !it.isBuiltIn() } }
            pager.animateScrollToPage(if (target < 0) 1 else target + 1)
        }
        openAfterUnlock = false
    }
    LaunchedEffect(state.timerOpened) {
        if (state.timerOpened > 0 && timerPage > 0) pager.scrollToPage(timerPage)
    }
    // Un widget appena aggiunto o spostato si segue nella sua pagina, invece di restare dov'era.
    val places = widgets.pages.flatMapIndexed { page, tiles -> tiles.map { it.id to page } }.toMap()
    var follow by remember { mutableStateOf<Int?>(null) }
    // Quello aggiunto lo ricorda il controller: l'Activity può essere stata ricreata nel frattempo.
    LaunchedEffect(places, widgets.unlocked) {
        val target = places[widgets.added ?: follow]
        if (target != null && widgets.unlocked) {
            follow = null
            widgets.addedSeen()
            pager.animateScrollToPage(target + 1)
        }
    }
    // Sempre lo stesso oggetto: a ogni fotogramma dello scorrimento le pagine non vanno ricalcolate.
    val moved = remember(widgets) { widgets.following { follow = it } }
    // 0 sul pannello, 1 da metà del primo widget in poi: guida orologio e dettagli.
    val position = pager.currentPage + pager.currentPageOffsetFraction
    val progress = position.coerceIn(0f, 1f)

    // Con il timer tra i widget, l'orologio diventa il suo anello: [hollow] va da 0 (pieno) a 1
    // (vuoto, con il bordo che avanza), [centered] da 0 (nella sua metà) a 1 (in mezzo allo schermo).
    // Sulla prima pagina restano entrambi a 0, e sulle pagine degli altri widget l'anello si fa da parte.
    // Con altri widget in pagina non va al centro: resta nella sua metà, e l'altra è per loro.
    val alone = shown.getOrNull(timerPage - 1)?.size == 1
    val morph by animateFloatAsState(
        if (state.focus.running && timerPage > 0) 1f else 0f,
        tween(700),
        label = "timer",
    )
    val hollow = morph * progress
    val centered = if (!alone) 0f else morph * (1f - abs(position - timerPage)).coerceIn(0f, 1f)

    val background by animateColorAsState(MaterialTheme.colorScheme.surfaceContainerLowest, tween(700), label = "background")
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(background) }
                .pointerInput(pages) {
                    if (pages > 1) return@pointerInput
                    var done = false
                    var moved = 0f
                    detectVerticalDragGestures(onDragStart = { done = false; moved = 0f }) { _, dy ->
                        moved += dy
                        if (!done && moved < -SwipeDistance.toPx()) {
                            done = true
                            openAfterUnlock = true
                            widgets.unlock()
                        }
                    }
                },
        ) {
            val landscape = maxWidth > maxHeight
            val big = minOf(maxWidth, maxHeight) * if (landscape) 0.72f else 0.8f
            val small = if (landscape) minOf(maxHeight * 0.6f, maxWidth * 0.36f) else minOf(maxWidth * 0.6f, maxHeight * 0.36f)
            val clock = lerp(lerp(big, small, progress), big, centered)
            // Lo spazio dell'orologio passa da tutto lo schermo a metà, e torna intero per il timer.
            val share = 1f - 0.5f * progress * (1f - centered)
            val details: @Composable (Modifier, (() -> Unit)?) -> Unit = { mod, onStop ->
                Box(mod) { Details(state, onEnableSensor, onScreensaver, onStop, hint = true) }
            }
            // "Ferma" sporge dai dettagli: un livello a parte, come con alpha(), lo taglierebbe.
            val fading = Modifier.graphicsLayer {
                alpha = 1f - progress
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            val stopHere = { if (progress < 0.5f) widgets.stopTimer() }
            // Il posto di "Ferma" lo dice l'orologio stesso, così il tasto non può staccarsi dall'anello.
            var stopAt by remember { mutableStateOf(Offset.Zero) }
            val clockPlace = Modifier.onGloballyPositioned {
                stopAt = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height * STOP_HEIGHT)
            }

            // L'orologio resta sotto le pagine e non scorre con loro. Accanto ha una copia invisibile
            // dei dettagli, che si stringe a zero: così parte dallo stesso posto della prima pagina
            // e arriva al centro della sua metà senza scatti.
            val ghost = Modifier.squeeze(1f - progress, landscape).alpha(0f).clearAndSetSemantics { }
            if (landscape) {
                Row(
                    Modifier.fillMaxHeight().fillMaxWidth(share).padding(48.dp),
                    horizontalArrangement = ClockArrangement(centered),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelClock(state.now, clock, state.focus, hollow, clockPlace)
                    details(ghost, null)
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().fillMaxHeight(share).padding(48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = ClockArrangement(centered),
                ) {
                    PanelClock(state.now, clock, state.focus, hollow, clockPlace)
                    details(ghost, null)
                }
            }

            VerticalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = pages > 1,
                beyondViewportPageCount = if (opened) pages else 0,
                // Basta un quarto di pagina per passare alla successiva, come nei reel.
                flingBehavior = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = 0.25f),
                // Il primo id in ordine di grandezza, così uno scambio non cambia pagina.
                key = { if (it in 1..shown.size) shown[it - 1].minOf { tile -> tile.id } else -it - 1 },
            ) { page ->
                val half = if (landscape) {
                    Modifier.fillMaxHeight().fillMaxWidth(0.5f).padding(top = 64.dp, bottom = 64.dp, end = 40.dp)
                } else {
                    Modifier.fillMaxWidth().fillMaxHeight(0.5f).padding(start = 32.dp, end = 40.dp, bottom = 32.dp)
                }
                // Una pagina che non si vede resta pronta, ma le sue animazioni si fermano.
                val hidden by remember(page) { derivedStateOf { pager.layoutInfo.visiblePagesInfo.none { it.index == page } } }
                CompositionLocalProvider(LocalCovered provides hidden) {
                Box(Modifier.fillMaxSize(), contentAlignment = if (landscape) Alignment.CenterEnd else Alignment.BottomCenter) {
                    when {
                        // La prima pagina è il pannello di sempre: al posto dell'orologio uno spazio vuoto.
                        page == 0 -> if (landscape) {
                            Row(
                                Modifier.fillMaxSize().padding(48.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Spacer(Modifier.size(big))
                                details(fading, stopHere)
                            }
                        } else {
                            Column(
                                Modifier.fillMaxSize().padding(48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                Spacer(Modifier.size(big))
                                details(fading, stopHere)
                            }
                        }
                        page <= shown.size -> {
                            val tiles = shown[page - 1]
                            if (page == timerPage && alone) {
                                TimerPage(
                                    state, morph, big, widgets.startTimer,
                                    pageMenu(tiles.single(), page - 1, moved) { }, half,
                                )
                            } else {
                                WidgetTiles(tiles, page - 1, state, morph, moved, views, half)
                            }
                        }
                        !widgets.unlocked -> UnlockPage(
                            onUnlock = {
                                openAfterUnlock = true
                                widgets.unlock()
                            },
                            half,
                        )
                        else -> AddWidgetPage(widgets.actions.openPicker, half)
                    }
                }
                }
            }

            // Uno solo per tutte le pagine, sopra di loro perché sotto i tocchi non arriverebbero.
            // Con il timer fermato se ne va a metà passaggio, per non coprire le durate che tornano.
            if (hollow > if (state.focus.running) 0f else 0.5f) {
                RingStop(
                    pager,
                    at = { stopAt },
                    // Compare insieme ai numeri dell'anello, quando quello della prima pagina è quasi sparito.
                    visible = (hollow * 2f - 1f).coerceAtLeast(0f),
                    onStop = { if (state.focus.running) widgets.stopTimer() },
                )
            }

            // Solo dove sotto l'orologio c'è posto: sulla prima pagina e su quella del timer da solo.
            val room = pager.currentPage == 0 || (pager.currentPage == timerPage && alone)
            AnimatedVisibility(
                visible = state.focus.running && state.focus.phase == Phase.BREAK && room && !pager.isScrollInProgress,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(Modifier.padding(bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onExtend) { Text(stringResource(R.string.five_more)) }
                    FilledTonalButton(onSkip) { Text(stringResource(R.string.skip_break)) }
                }
            }

            PageDots(
                pages = count,
                current = pager.currentPage,
                scrolling = pager.isScrollInProgress,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
            )

            // Sopra le pagine: fuori dall'elenco un tocco lo chiude, invece di arrivare ai widget.
            if (widgets.pickerOpen && widgets.unlocked) {
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { widgets.closePicker() } })
            }

            AnimatedVisibility(
                visible = widgets.pickerOpen && widgets.unlocked,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                WidgetPicker(
                    widgets.choices,
                    widgets.colors,
                    widgets.actions,
                    modifier = Modifier
                        .widthIn(max = 1000.dp)
                        .fillMaxWidth()
                        .fillMaxHeight(0.82f)
                        .pointerInput(Unit) { detectTapGestures { } },
                    onClose = widgets.closePicker,
                    // Il timer è uno solo, la musica si può mettere più volte.
                    builtIn = BUILT_IN.keys.filter { it != TIMER_WIDGET || it !in places },
                )
            }

            IconButton(onClick = onExit, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_home),
                    contentDescription = stringResource(R.string.back_home),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * L'orologio e i dettagli: a 0 sono distribuiti come con SpaceEvenly, a 1 l'orologio sta esattamente
 * in mezzo. SpaceEvenly da solo conterebbe anche lo spazio dei dettagli ristretti a zero.
 */
private class ClockArrangement(private val centered: Float) : Arrangement.HorizontalOrVertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val gap = (totalSize - sizes.sum()) / 3f
        var position = gap * (1f + centered / 2f)
        sizes.forEachIndexed { i, size ->
            outPositions[i] = position.roundToInt()
            position += size + gap
        }
    }

    override fun Density.arrange(
        totalSize: Int,
        sizes: IntArray,
        layoutDirection: LayoutDirection,
        outPositions: IntArray,
    ) = arrange(totalSize, sizes, outPositions)
}

/** Restringe un elemento lungo un asse, lasciandolo disegnato com'è. */
private fun Modifier.squeeze(fraction: Float, horizontal: Boolean) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val w = if (horizontal) (placeable.width * fraction).toInt() else placeable.width
    val h = if (horizontal) placeable.height else (placeable.height * fraction).toInt()
    layout(w, h) { placeable.place(0, 0) }
}

@Composable
private fun PanelClock(now: Long, diameter: Dp, focus: FocusState, hollow: Float, modifier: Modifier) = Box(modifier) {
    if (hollow == 0f) ClockFace(now, diameter) else TimerRing(now, diameter, focus, hollow)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ClockFace(now: Long, diameter: Dp) {
    val time = now.toLocalTime()
    Box(
        Modifier
            .size(diameter)
            // Un passo al minuto: la forma gira piano senza tenere sveglia la GPU.
            .background(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialShapes.Cookie12Sided.toShape(startAngle = time.minute * 6),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            time.show("HH:mm", textLocale()),
            style = TextStyle(
                fontSize = (diameter.value / 4f).sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun Details(
    state: PanelState,
    onEnableSensor: () -> Unit,
    onScreensaver: () -> Unit,
    /** Null nella copia invisibile, che serve solo per lo spazio e non deve rispondere. */
    onStop: (() -> Unit)?,
    /** Un accenno al gesto per i widget. */
    hint: Boolean,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val locale = textLocale()
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column {
            Text(
                state.now.toLocalTime().show("EEEE", locale),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(state.now.toLocalTime().showDate("dMMMM", locale), style = MaterialTheme.typography.headlineMedium)
        }
        if (state.focus.running) {
            Box {
                FocusRing(state.focus, diameter = 148.dp)
                // Accanto all'anello ma senza occupare spazio: la pagina resta disposta com'era.
                if (onStop != null) StopButton(
                    onStop,
                    Modifier.align(Alignment.CenterEnd).layout { measurable, constraints ->
                        val button = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                        layout(0, button.height) { button.place(12.dp.roundToPx(), 0) }
                    },
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val style = MaterialTheme.typography.titleMedium
            Text(stringResource(R.string.study_today, minutesText(state.todayMinutes)), style = style, color = muted)
            state.nextAlarm?.let {
                Text(stringResource(R.string.next_alarm, it.toLocalTime().show("EEE HH:mm", locale)), style = style, color = muted)
            }
            state.battery?.let {
                Text(
                    stringResource(if (it.plugged) R.string.battery_detail_charging else R.string.battery_detail, it.percent),
                    style = style,
                    color = muted,
                )
            }
        }

        if (hint) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp).rotate(180f), tint = muted)
                Text(stringResource(R.string.swipe_for_widgets), style = MaterialTheme.typography.labelLarge, color = muted)
            }
        }

        if (!state.sensorAllowed) {
            FilledTonalButton(onClick = onEnableSensor) {
                Icon(painterResource(R.drawable.ic_eye), null, Modifier.size(18.dp))
                Text(stringResource(R.string.enable_sensor), Modifier.padding(start = 8.dp))
            }
        } else if (state.screensaverOn) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.screensaver_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                FilledTonalButton(onClick = onScreensaver) { Text(stringResource(R.string.open_settings)) }
            }
        }
    }
}
