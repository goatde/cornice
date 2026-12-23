package dev.cornice.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.BREAK_COLORS
import dev.cornice.launcher.focus.FocusSettings
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.focus.StudyLog
import dev.cornice.launcher.focus.doneBy
import dev.cornice.launcher.focus.next
import java.time.LocalDate

class TimerScreenState(
    val now: Long,
    val focus: FocusState,
    val settings: FocusSettings,
    val study: StudyLog,
    /** I nomi dei suoni scelti, per la fine dello studio e della pausa. */
    val studySound: String,
    val breakSound: String,
    /** Se il tablet vibra. */
    val vibrates: Boolean,
    /** Se il pannello può aprirsi da solo sopra le altre app. */
    val opensAlone: Boolean,
)

class TimerScreenActions(
    val start: (Phase, Int) -> Unit,
    val stop: () -> Unit,
    val skip: () -> Unit,
    val extend: () -> Unit,
    val openPanel: () -> Unit,
    val change: (FocusSettings) -> Unit,
    /** Apre l'elenco dei suoni di Android per la fine di questa fase. */
    val pickSound: (Phase) -> Unit,
)

/** L'app del timer. In largo l'anello sta fermo a sinistra e le scelte scorrono a destra. */
@Composable
fun TimerScreen(state: TimerScreenState, actions: TimerScreenActions) {
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.surfaceContainer).safeDrawingPadding()) {
            if (maxWidth > 700.dp) {
                val ring = minOf(maxWidth * 0.34f, maxHeight * 0.55f)
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxHeight().weight(0.45f), contentAlignment = Alignment.Center) { Session(state, actions, ring) }
                    Column(
                        Modifier.fillMaxHeight().weight(0.55f).verticalScroll(rememberScrollState()).padding(top = 24.dp, bottom = 24.dp, end = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { Choices(state, actions) }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Session(state, actions, minOf(this@BoxWithConstraints.maxWidth * 0.7f, 300.dp))
                    Choices(state, actions)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Session(state: TimerScreenState, actions: TimerScreenActions, ring: Dp) = Column(
    Modifier.padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(20.dp),
) {
    val focus = state.focus
    val settings = state.settings
    val next = focus.next(state.now, settings)
    val studying = if (focus.running) focus.phase == Phase.STUDY else next.phase == Phase.STUDY
    val done = focus.doneBy(state.now)
    if (focus.running) TimerRing(state.now, ring, focus, hollow = 1f)
    else RestingRing(next.minutes, stringResource(if (studying) R.string.phase_study else R.string.phase_break), ring)

    Text(
        when {
            studying -> stringResource(R.string.session_of, done + 1, maxOf(settings.sessions, done + 1))
            done >= settings.sessions -> stringResource(R.string.long_break)
            else -> stringResource(R.string.short_break)
        },
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (focus.running) {
            StopButton(actions.stop)
            FilledTonalButton(actions.extend) { Text(stringResource(R.string.five_more)) }
            FilledTonalButton(actions.skip) { Text(stringResource(if (studying) R.string.to_break else R.string.skip_break)) }
        } else {
            Button({ actions.start(next.phase, next.minutes) }) {
                Text(stringResource(if (studying) R.string.start_study_session else R.string.start_break, next.minutes))
            }
            // A pausa proposta si può anche tirare dritto.
            if (!studying) FilledTonalButton({ actions.start(Phase.STUDY, if (focus.study > 0) focus.study else settings.study) }) {
                Text(stringResource(R.string.skip_break))
            }
        }
        FilledTonalButton(actions.openPanel) { Text(stringResource(R.string.open_panel)) }
    }
}

@Composable
private fun Choices(state: TimerScreenState, actions: TimerScreenActions) {
    val settings = state.settings
    val change = actions.change
    Section(stringResource(R.string.durations)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((study, short, long) in PRESETS) FilterChip(
                selected = settings.study == study && settings.shortBreak == short && settings.longBreak == long,
                onClick = { change(settings.copy(study = study, shortBreak = short, longBreak = long)) },
                label = { Text("$study / $short / $long") },
            )
        }
        val minutes = @Composable { value: Int -> minutesText(value) }
        Stepper(stringResource(R.string.study), settings.study, FocusSettings.STUDY, 5, minutes) { change(settings.copy(study = it)) }
        Stepper(stringResource(R.string.short_break), settings.shortBreak, FocusSettings.SHORT, 1, minutes) { change(settings.copy(shortBreak = it)) }
        Stepper(stringResource(R.string.long_break), settings.longBreak, FocusSettings.LONG, 5, minutes) { change(settings.copy(longBreak = it)) }
        Stepper(stringResource(R.string.long_break_after), settings.sessions, FocusSettings.SESSIONS, 1, { it.toString() }) { change(settings.copy(sessions = it)) }
    }
    Section(stringResource(R.string.automatic)) {
        Toggle(stringResource(R.string.auto_break), null, settings.autoBreak) { change(settings.copy(autoBreak = it)) }
        Toggle(stringResource(R.string.auto_study), stringResource(R.string.auto_study_detail), settings.autoStudy) { change(settings.copy(autoStudy = it)) }
    }
    Section(stringResource(R.string.during_break)) {
        Toggle(stringResource(R.string.break_panel), stringResource(R.string.break_panel_detail), settings.breakPanel) { change(settings.copy(breakPanel = it)) }
        if (settings.breakPanel && !state.opensAlone) Muted(stringResource(R.string.break_panel_blocked))
        Text(stringResource(R.string.break_color), style = MaterialTheme.typography.bodyLarge)
        Swatches(settings.breakColor) { change(settings.copy(breakColor = it)) }
    }
    Section(stringResource(R.string.sounds)) {
        SoundRow(stringResource(R.string.study_ended), state.studySound) { actions.pickSound(Phase.STUDY) }
        SoundRow(stringResource(R.string.break_ended), state.breakSound) { actions.pickSound(Phase.BREAK) }
        if (state.vibrates) Toggle(stringResource(R.string.vibrate), null, settings.vibrate) { change(settings.copy(vibrate = it)) }
    }
    StudyCard(state.study, LocalDate.now())
}

private val PRESETS = listOf(Triple(25, 5, 15), Triple(50, 10, 20), Triple(90, 20, 30))

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, step: Int, text: @Composable (Int) -> String, onChange: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    val less = stringResource(R.string.less)
    val more = stringResource(R.string.more)
    FilledTonalIconButton({ onChange((value - step).coerceIn(range)) }, Modifier.semantics { contentDescription = "$label: $less" }, enabled = value > range.first) {
        Text("−", style = MaterialTheme.typography.titleLarge)
    }
    Text(text(value), Modifier.widthIn(min = 88.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    FilledTonalIconButton({ onChange((value + step).coerceIn(range)) }, Modifier.semantics { contentDescription = "$label: $more" }, enabled = value < range.last) {
        Text("+", style = MaterialTheme.typography.titleLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(chosen: Int, onChoose: (Int) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    val names = listOf(
        R.string.color_green, R.string.color_cyan, R.string.color_blue, R.string.color_violet,
        R.string.color_pink, R.string.color_red, R.string.color_orange, R.string.color_yellow,
    )
    BREAK_COLORS.forEachIndexed { index, color ->
        val name = stringResource(names[index])
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .selectable(color == chosen, role = Role.RadioButton) { onChoose(color) }
                .semantics { contentDescription = name }
                .border(3.dp, if (color == chosen) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                .padding(7.dp)
                .background(Color(color), CircleShape),
        )
    }
}

@Composable
private fun SoundRow(label: String, sound: String, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Muted(sound)
    }
    FilledTonalButton(onPick) { Text(stringResource(R.string.change)) }
}
