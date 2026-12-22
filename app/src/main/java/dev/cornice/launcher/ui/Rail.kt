package dev.cornice.launcher.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cornice.launcher.R
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

fun Long.toLocalTime(): ZonedDateTime = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())

fun TemporalAccessor.show(pattern: String, locale: Locale): String =
    DateTimeFormatter.ofPattern(pattern, locale).format(this)

/** Come [show], ma l'ordine di giorno e mese lo decide la lingua: "21 dicembre", "December 21". */
fun TemporalAccessor.showDate(fields: String, locale: Locale): String =
    show(DateFormat.getBestDateTimePattern(locale, fields), locale)

/** La barra dentro il lato sinistro della cornice. */
@Composable
fun Rail(
    now: Long,
    battery: Battery?,
    onApps: () -> Unit,
    onWallpapers: () -> Unit,
    onPanel: () -> Unit,
    onSettings: () -> Unit,
    workspaces: WorkspaceState?,
    onWorkspace: WorkspaceActions,
    modifier: Modifier = Modifier,
) {
    val time = now.toLocalTime()
    val locale = textLocale()
    // Tre posti indipendenti: l'ora sta a metà dello sfondo, quanti che siano i tasti in fondo.
    Box(modifier.width(RailWidth).fillMaxHeight().padding(top = EdgeWidth)) {
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FilledIconButton(onClick = onApps, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_apps), contentDescription = stringResource(R.string.all_apps))
            }
            if (workspaces != null) WorkspaceDots(workspaces, onWorkspace, Modifier.padding(top = 16.dp))
        }

        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                time.show("HH", locale),
                fontSize = 30.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                time.show("mm", locale),
                fontSize = 30.sp,
                lineHeight = 32.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                time.show("EEE", locale),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                time.show("d", locale),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (battery != null) {
                BatteryLabel(battery)
                Spacer(Modifier.height(8.dp))
            }
            IconButton(onClick = onWallpapers, modifier = Modifier.size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_palette),
                    contentDescription = stringResource(R.string.wallpapers_and_colors),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_settings),
                    contentDescription = stringResource(R.string.cornice_settings),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onPanel, modifier = Modifier.size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_panel),
                    contentDescription = stringResource(R.string.open_panel),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BatteryLabel(battery: Battery) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (battery.plugged) {
            Icon(
                painterResource(R.drawable.ic_bolt),
                contentDescription = stringResource(R.string.charging),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            stringResource(R.string.battery_level, battery.percent),
            style = MaterialTheme.typography.labelLarge,
            color = if (battery.percent <= 15 && !battery.plugged) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
