package dev.cornice.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.formatMinutes

data class PanelState(
    val now: Long,
    val battery: Battery?,
    val focus: FocusState,
    val todayMinutes: Int,
    val nextAlarm: Long?,
    val sensorAllowed: Boolean,
    val screensaverOn: Boolean,
)

@Composable
fun PanelScreen(
    state: PanelState,
    onEnableSensor: () -> Unit,
    onScreensaver: () -> Unit,
    onExit: () -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            val landscape = maxWidth > maxHeight
            val clockSize = minOf(maxWidth, maxHeight) * (if (landscape) 0.72f else 0.8f)

            if (landscape) {
                Row(
                    Modifier.fillMaxSize().padding(48.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ClockFace(state.now, clockSize)
                    Details(state, onEnableSensor, onScreensaver)
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    ClockFace(state.now, clockSize)
                    Details(state, onEnableSensor, onScreensaver)
                }
            }

            IconButton(onClick = onExit, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(48.dp)) {
                Icon(
                    painterResource(R.drawable.ic_home),
                    contentDescription = "Torna alla Home",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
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
            time.show("HH:mm"),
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
private fun Details(state: PanelState, onEnableSensor: () -> Unit, onScreensaver: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column {
            Text(
                state.now.toLocalTime().show("EEEE"),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(state.now.toLocalTime().show("d MMMM"), style = MaterialTheme.typography.headlineMedium)
        }
        if (state.focus.running) FocusRing(state.focus, diameter = 148.dp)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val style = MaterialTheme.typography.titleMedium
            Text("Studio oggi: ${formatMinutes(state.todayMinutes)}", style = style, color = muted)
            state.nextAlarm?.let {
                Text("Sveglia: ${it.toLocalTime().show("EEE HH:mm")}", style = style, color = muted)
            }
            state.battery?.let {
                Text(
                    "Batteria: ${it.percent}%" + if (it.plugged) ", in carica" else "",
                    style = style,
                    color = muted,
                )
            }
        }

        if (!state.sensorAllowed) {
            FilledTonalButton(onClick = onEnableSensor) {
                Icon(painterResource(R.drawable.ic_eye), null, Modifier.size(18.dp))
                Text("Spegni quando non c'è nessuno", Modifier.padding(start = 8.dp))
            }
        } else if (state.screensaverOn) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Il salvaschermo di Android impedisce\nal pannello di spegnersi.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                FilledTonalButton(onClick = onScreensaver) { Text("Apri le impostazioni") }
            }
        }
    }
}
