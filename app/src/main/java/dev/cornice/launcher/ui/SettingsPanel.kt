package dev.cornice.launcher.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.config.Options
import dev.cornice.launcher.focus.StudyLog
import dev.cornice.launcher.tiling.ShellState
import dev.cornice.launcher.focus.formatMinutes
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
    val message: String?,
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
    /** Apre il selettore di file nella cartella della configurazione. */
    val restoreConfig: () -> Unit,
    /** Apre la pagina di Android con il permesso di stare sopra le altre app. */
    val allowOverApps: () -> Unit,
    /** Chiede a Shizuku il permesso, con il suo dialogo. */
    val allowShell: () -> Unit,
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
                            SystemCard(state.battery)
                        }
                    }
                } else {
                    LookCard(state, actions)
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
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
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
private fun Toggle(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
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
private fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun StudyCard(log: StudyLog, today: LocalDate) = Section("Studio") {
    StudyHeatmap(log, today)
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Figure("Oggi", formatMinutes(log.on(today)))
        Figure("Ultimi 7 giorni", formatMinutes(log.week(today)))
        Figure("In tutto", formatMinutes(log.total))
        Figure("Di fila", log.streak(today).let { if (it == 1) "1 giorno" else "$it giorni" })
    }
}

@Composable
private fun Figure(label: String, value: String) = Column {
    Text(value, style = MaterialTheme.typography.titleLarge)
    Muted(label)
}

@Composable
private fun LookCard(state: SettingsState, actions: SettingsActions) = Section("Aspetto") {
    val options = state.options
    Toggle("Icone a tema", "Con i colori dello sfondo", state.themedIcons, actions.themedIcons)
    Toggle("Sfondo anche sul blocco", "Dal prossimo sfondo che scegli", options.lockWallpaper) {
        actions.change(options.copy(lockWallpaper = it))
    }
    Toggle("Studio nella Home", "La colonna a destra", options.showStudy) {
        actions.change(options.copy(showStudy = it))
    }
    FilledTonalButton(onClick = actions.openWallpapers) { Text("Scegli lo sfondo") }
}

@Composable
private fun BetaCard(state: SettingsState, actions: SettingsActions) = Section("Sperimentale") {
    val options = state.options
    Toggle("App affiancate", "Fino a 3 app per workspace, con i pallini nella barra", options.tiling) {
        actions.change(options.copy(tiling = it, separateWorkspaces = it && options.separateWorkspaces))
    }
    if (options.tiling) Muted("Tieni premuto un pallino per togliere un'app. Alcune app si adattano male alle finestre piccole.")
    if (options.tiling && !state.overApps) {
        Muted("Per aprire l'elenco sopra le app serve il permesso di Android.")
        FilledTonalButton(onClick = actions.allowOverApps) { Text("Consenti") }
    }
    if (options.tiling) {
        Toggle("Finestre con Shizuku", "Riquadri che seguono il numero di app. Cambiando workspace le app di quello che lasci si chiudono, e tornando si riaprono", options.shizukuWindows) {
            actions.change(options.copy(shizukuWindows = it))
        }
        if (options.shizukuWindows) ShellStatus(state.shell, actions)
        Toggle("Workspace separati", "Senza Shizuku: cambiando workspace, le finestre degli altri si riducono", options.separateWorkspaces) {
            actions.change(options.copy(separateWorkspaces = it))
        }
        if (options.separateWorkspaces && options.shizukuWindows && state.shell == ShellState.Ready) {
            Muted("Con Shizuku attivo le app degli altri workspace si chiudono: l'accessibilità non serve.")
        } else if (options.separateWorkspaces && !state.homeKey) {
            Muted("Non ancora attivo: in Accessibilità accendi Cornice. Serve solo a premere il tasto Home.")
            FilledTonalButton(onClick = actions.allowHomeKey) { Text("Apri Accessibilità") }
        }
    }
}

/** Una riga onesta: senza Shizuku attivo le finestre si comportano come prima. */
@Composable
private fun ShellStatus(shell: ShellState, actions: SettingsActions) {
    when (shell) {
        ShellState.Missing -> Muted("Shizuku non è installato: le finestre restano nei posti fissi.")
        ShellState.Stopped -> Muted("Shizuku non è avviato (dopo ogni riavvio va riavviato): le finestre restano nei posti fissi.")
        ShellState.Permission -> {
            Muted("Shizuku è avviato, manca il permesso per Cornice.")
            FilledTonalButton(onClick = actions.allowShell) { Text("Dai il permesso") }
        }
        ShellState.Denied -> Muted("Permesso negato: consentilo a Cornice dall'app Shizuku.")
        ShellState.Starting -> Muted("Shizuku: avvio in corso…")
        ShellState.Ready -> Muted("Shizuku attivo.")
    }
}

@Composable
private fun SensorCard(state: SettingsState, actions: SettingsActions) = Section("Sensore di presenza") {
    val options = state.options
    Toggle("Attivo nel pannello", "Spegne lo schermo se non c'è nessuno e lo riaccende quando torni", options.presence) {
        actions.change(options.copy(presence = it))
    }
    if (options.presence) {
        Text("A batteria, dopo che lo schermo si è spento", style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Options.BATTERY_CHOICES.forEach { minutes ->
                FilterChip(
                    selected = options.batteryMinutes == minutes,
                    onClick = { actions.change(options.copy(batteryMinutes = minutes)) },
                    label = { Text(if (minutes == 0) "Spento" else formatMinutes(minutes)) },
                )
            }
        }
        Muted("In carica resta sempre attivo. A batteria consuma di più.")
        state.sensorNote?.let { Muted("Ultimo stop: $it") }
    }
}

private class Usage(val used: Long, val total: Long)

@Composable
private fun SystemCard(battery: Battery?) = Section("Sistema") {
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
    Meter("RAM", ram, context)
    Meter("Spazio", disk, context)
    if (battery != null) {
        Meter("Batteria", "${battery.percent}%" + if (battery.plugged) ", in carica" else "", battery.percent / 100f)
    }
}

@Composable
private fun Meter(label: String, usage: Usage?, context: Context) {
    if (usage == null) return
    Meter(
        label,
        "${Formatter.formatShortFileSize(context, usage.used)} di ${Formatter.formatShortFileSize(context, usage.total)}",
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
private fun BackupCard(state: SettingsState, actions: SettingsActions) = Section("Copia della Home") {
    Muted("Dock, widget, colori, impostazioni e minuti di studio si salvano da soli in Documenti/Cornice.")
    FilledTonalButton(onClick = actions.restoreConfig) { Text("Ripristina Home") }
    state.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}
