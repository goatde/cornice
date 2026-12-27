package dev.cornice.launcher.ui

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.cornice.launcher.R
import dev.cornice.launcher.config.Language
import dev.cornice.launcher.config.FrameStyle
import dev.cornice.launcher.config.Options
import dev.cornice.launcher.focus.StudyLog
import dev.cornice.launcher.tiling.ShellState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

class SettingsState(
    val open: Boolean,
    val options: Options,
    val study: StudyLog,
    val themedIcons: Boolean,
    val battery: Battery?,
    /** Perché il sensore si è fermato l'ultima volta. */
    val sensorNote: String?,
    /** L'esito dell'ultimo ripristino della configurazione. */
    @param:StringRes val message: Int?,
    /** Se il tablet sa aprire le app in finestre libere. */
    val canTile: Boolean,
    /** Se Cornice può mostrarsi sopra le altre app. */
    val overApps: Boolean,
    /** Se il servizio che preme Home è attivo. */
    val homeKey: Boolean,
    /** Dove sta Shizuku, per le finestre che si spostano. */
    val shell: ShellState,
)

class SettingsActions(
    val toggle: () -> Unit,
    val change: (Options) -> Unit,
    val themedIcons: (Boolean) -> Unit,
    val openWallpapers: () -> Unit,
    val openPanel: () -> Unit,
    /** Apre il selettore di file nella cartella della configurazione. */
    val restoreConfig: () -> Unit,
    /** Apre la pagina di Android con il permesso di stare sopra le altre app. */
    val allowOverApps: () -> Unit,
    /** Apre la pagina di Cornice nelle impostazioni di Android, dove si sbloccano i permessi rifiutati. */
    val openAppInfo: () -> Unit,
    /** Chiede a Shizuku il permesso, con il suo dialogo. */
    val allowShell: () -> Unit,
    /** Apre l'app di Shizuku, da dove l'utente lo avvia. */
    val openShizuku: () -> Unit,
    /** Apre la pagina Accessibilità di Android. */
    val allowHomeKey: () -> Unit,
)

/** Le impostazioni di Cornice, che scendono dal bordo in alto. */
@Composable
fun SettingsPanel(state: SettingsState, today: LocalDate, actions: SettingsActions, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = AttachedShape(Edge.Top), color = MaterialTheme.colorScheme.surfaceContainer) {
        BoxWithConstraints(
            Modifier
                .padding(horizontal = CornerSize + 20.dp)
                .padding(top = 12.dp, bottom = 20.dp),
        ) {
            val wide = maxWidth > 700.dp
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StudyCard(state.study, today)
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                            LookCard(state, actions)
                            BackupCard(state, actions)
                            if (state.canTile) BetaCard(state, actions)
                        }
                        Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                            SensorCard(state, actions)
                            RailCard(state.options, actions)
                            SystemCard(state.battery)
                        }
                    }
                } else {
                    LookCard(state, actions)
                    RailCard(state.options, actions)
                    SensorCard(state, actions)
                    SystemCard(state.battery)
                    BackupCard(state, actions)
                    if (state.canTile) BetaCard(state, actions)
                }
            }
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
internal fun Toggle(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Muted(detail)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun StudyCard(log: StudyLog, today: LocalDate) = Section(stringResource(R.string.study)) {
    StudyHeatmap(log, today)
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Figure(stringResource(R.string.today), minutesText(log.on(today)))
        Figure(stringResource(R.string.last_7_days), minutesText(log.week(today)))
        Figure(stringResource(R.string.in_total), minutesText(log.total))
        Figure(stringResource(R.string.streak), log.streak(today).let { pluralStringResource(R.plurals.days, it, it) })
    }
}

@Composable
private fun Figure(label: String, value: String) = Column {
    Text(value, style = MaterialTheme.typography.titleLarge)
    Muted(label)
}

@Composable
private fun LookCard(state: SettingsState, actions: SettingsActions) = Section(stringResource(R.string.appearance)) {
    val options = state.options
    Toggle(stringResource(R.string.themed_icons), stringResource(R.string.themed_icons_detail), state.themedIcons, actions.themedIcons)
    Toggle(stringResource(R.string.lock_wallpaper), stringResource(R.string.lock_wallpaper_detail), options.lockWallpaper) {
        actions.change(options.copy(lockWallpaper = it))
    }
    Toggle(stringResource(R.string.show_study), stringResource(R.string.show_study_detail), options.showStudy) {
        actions.change(options.copy(showStudy = it))
    }
    FilledTonalButton(onClick = actions.openWallpapers) { Text(stringResource(R.string.choose_wallpaper)) }
    LanguageChoice()
}

/** I tasti in fondo alla barra a sinistra: chi non li usa li toglie. */
@Composable
private fun RailCard(options: Options, actions: SettingsActions) = Section(stringResource(R.string.frame)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FrameStyle.entries.forEach { style ->
            FilterChip(
                selected = options.frame == style,
                onClick = { actions.change(options.copy(frame = style)) },
                label = {
                    Text(
                        stringResource(
                            when (style) {
                                FrameStyle.Full -> R.string.frame_full
                                FrameStyle.NoRail -> R.string.frame_no_rail
                                FrameStyle.None -> R.string.frame_none
                            },
                        ),
                    )
                },
            )
        }
    }
    if (options.frame != FrameStyle.Full) {
        Muted(stringResource(R.string.frame_hint))
        if (options.tiling) Muted(stringResource(R.string.frame_hint_tiling))
    }
    Text(stringResource(R.string.rail), style = MaterialTheme.typography.bodyLarge)
    Toggle(stringResource(R.string.rail_wallpapers), null, options.railWallpapers) {
        actions.change(options.copy(railWallpapers = it))
    }
    Toggle(stringResource(R.string.rail_settings), stringResource(R.string.rail_settings_detail), options.railSettings) {
        actions.change(options.copy(railSettings = it))
    }
    Toggle(stringResource(R.string.rail_panel), null, options.railPanel) {
        actions.change(options.copy(railPanel = it))
    }
    // Il tasto della barra è l'unica altra strada per il pannello.
    if (!options.railPanel) {
        FilledTonalButton(onClick = actions.openPanel) { Text(stringResource(R.string.open_panel)) }
    }
}

/** La lingua di Cornice. La ricorda Android, che la mostra anche nelle sue impostazioni e poi ricrea l'Activity. */
@Composable
private fun LanguageChoice() {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(Language.chosen(context)) }
    // Cambiata nelle impostazioni di Android: se i testi restano gli stessi l'Activity non riparte.
    LifecycleResumeEffect(context) {
        chosen = Language.chosen(context)
        onPauseOrDispose { }
    }
    Text(stringResource(R.string.language), style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Language.entries.forEach { language ->
            FilterChip(
                selected = language == chosen,
                onClick = {
                    chosen = language
                    Language.choose(context, language)
                },
                label = { Text(stringResource(language.label)) },
            )
        }
    }
}

@Composable
private fun BetaCard(state: SettingsState, actions: SettingsActions) = Section(stringResource(R.string.experimental)) {
    val options = state.options
    Toggle(stringResource(R.string.tiling), stringResource(R.string.tiling_detail), options.tiling) {
        actions.change(options.copy(tiling = it, separateWorkspaces = it && options.separateWorkspaces))
    }
    if (options.tiling) Muted(stringResource(R.string.tiling_hint))
    if (options.tiling && (state.shell == ShellState.Ready || state.homeKey)) Muted(stringResource(R.string.dots_hint))
    if (options.tiling && !state.overApps) {
        Muted(stringResource(R.string.over_apps_why))
        FilledTonalButton(onClick = actions.allowOverApps) { Text(stringResource(R.string.allow)) }
        DeniedHelp(actions)
    }
    if (options.tiling) {
        // Acceso solo se Shizuku lavora davvero: dopo un riavvio del tablet è fermo, e l'interruttore lo deve dire.
        val working = options.shizukuWindows && (state.shell == ShellState.Ready || state.shell == ShellState.Starting)
        Toggle(stringResource(R.string.shizuku_windows), stringResource(R.string.shizuku_windows_detail), working) {
            when {
                !it || !options.shizukuWindows -> actions.change(options.copy(shizukuWindows = it))
                state.shell == ShellState.Permission -> actions.allowShell()
                else -> actions.openShizuku()
            }
        }
        if (options.shizukuWindows) ShellStatus(state.shell, actions)
        Toggle(stringResource(R.string.separate_workspaces), stringResource(R.string.separate_workspaces_detail), options.separateWorkspaces) {
            actions.change(options.copy(separateWorkspaces = it))
        }
        if (options.separateWorkspaces && options.shizukuWindows && state.shell == ShellState.Ready) {
            Muted(stringResource(R.string.accessibility_not_needed))
        } else if (options.separateWorkspaces && !state.homeKey) {
            Muted(stringResource(R.string.accessibility_off))
            FilledTonalButton(onClick = actions.allowHomeKey) { Text(stringResource(R.string.open_accessibility)) }
            // Lo sblocco è uno solo: se manca anche l'altro permesso, la spiegazione è già lì sopra.
            if (state.overApps) DeniedHelp(actions)
        }
    }
}

/** Alle app installate da un file Android rifiuta questi permessi, finché non lo si sblocca dalla loro pagina. */
@Composable
private fun DeniedHelp(actions: SettingsActions) {
    Muted(stringResource(R.string.denied_help))
    FilledTonalButton(onClick = actions.openAppInfo) { Text(stringResource(R.string.open_app_info)) }
}

/** Una riga onesta: senza Shizuku attivo le finestre si comportano come prima. */
@Composable
private fun ShellStatus(shell: ShellState, actions: SettingsActions) {
    when (shell) {
        ShellState.Missing -> Muted(stringResource(R.string.shizuku_missing))
        ShellState.Stopped -> {
            Muted(stringResource(R.string.shizuku_stopped))
            FilledTonalButton(onClick = actions.openShizuku) { Text(stringResource(R.string.open_shizuku)) }
        }
        ShellState.Permission -> {
            Muted(stringResource(R.string.shizuku_permission))
            FilledTonalButton(onClick = actions.allowShell) { Text(stringResource(R.string.give_permission)) }
        }
        ShellState.Denied -> Muted(stringResource(R.string.shizuku_denied))
        ShellState.Starting -> Muted(stringResource(R.string.shizuku_starting))
        ShellState.Ready -> Muted(stringResource(R.string.shizuku_ready))
    }
}

@Composable
private fun SensorCard(state: SettingsState, actions: SettingsActions) = Section(stringResource(R.string.presence_sensor)) {
    val options = state.options
    Toggle(stringResource(R.string.sensor_enabled), stringResource(R.string.sensor_enabled_detail), options.presence) {
        actions.change(options.copy(presence = it))
    }
    if (options.presence) {
        Text(stringResource(R.string.sensor_on_battery), style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Options.BATTERY_CHOICES.forEach { minutes ->
                FilterChip(
                    selected = options.batteryMinutes == minutes,
                    onClick = { actions.change(options.copy(batteryMinutes = minutes)) },
                    label = { Text(if (minutes == 0) stringResource(R.string.off) else minutesText(minutes)) },
                )
            }
        }
        Muted(stringResource(R.string.sensor_battery_note))
        state.sensorNote?.let { Muted(stringResource(R.string.last_stop, it)) }
    }
}

private class Usage(val used: Long, val total: Long)

@Composable
private fun SystemCard(battery: Battery?) = Section(stringResource(R.string.system)) {
    val context = LocalContext.current.applicationContext
    val ram by produceState<Usage?>(null) {
        val manager = context.getSystemService(ActivityManager::class.java)
        while (true) {
            val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            value = Usage(info.totalMem - info.availMem, info.totalMem)
            delay(3_000)
        }
    }
    val disk by produceState<Usage?>(null) {
        value = withContext(Dispatchers.IO) {
            StatFs(Environment.getDataDirectory().path).let { Usage(it.totalBytes - it.availableBytes, it.totalBytes) }
        }
    }
    // Anche le unità e la virgola seguono la lingua dei testi.
    val locale = textLocale()
    val localized = remember(context, locale) {
        context.createConfigurationContext(Configuration().apply { setLocale(locale) })
    }
    Meter(stringResource(R.string.ram), ram, localized)
    Meter(stringResource(R.string.storage), disk, localized)
    if (battery != null) {
        Meter(stringResource(R.string.battery), stringResource(if (battery.plugged) R.string.battery_level_charging else R.string.battery_level, battery.percent), battery.percent / 100f)
    }
}

@Composable
private fun Meter(label: String, usage: Usage?, context: Context) {
    if (usage == null) return
    Meter(
        label,
        stringResource(
            R.string.used_of,
            Formatter.formatShortFileSize(context, usage.used),
            Formatter.formatShortFileSize(context, usage.total),
        ),
        usage.used.toFloat() / usage.total,
    )
}

@Composable
private fun Meter(label: String, value: String, fraction: Float) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Muted(value)
    }
    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun BackupCard(state: SettingsState, actions: SettingsActions) = Section(stringResource(R.string.backup)) {
    Muted(stringResource(R.string.backup_detail))
    FilledTonalButton(onClick = actions.restoreConfig) { Text(stringResource(R.string.restore_home)) }
    state.message?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
}
