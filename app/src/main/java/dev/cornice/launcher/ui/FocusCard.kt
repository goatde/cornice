package dev.cornice.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FocusSettings
import dev.cornice.launcher.focus.FocusState
import dev.cornice.launcher.focus.Phase
import dev.cornice.launcher.focus.breakMinutes
import dev.cornice.launcher.focus.otherStudy

fun formatRemaining(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
fun FocusCard(
    state: FocusState,
    todayMinutes: Int,
    settings: FocusSettings,
    onStart: (Phase, Int) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = AttachedShape(Edge.Right),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .width(232.dp)
                .padding(horizontal = 20.dp)
                .padding(vertical = CornerSize + 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.running) {
                FocusRing(state, diameter = 168.dp)
                FilledTonalButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(18.dp))
                    Text(stringResource(R.string.stop), Modifier.padding(start = 8.dp))
                }
            } else {
                Text(stringResource(R.string.study), style = MaterialTheme.typography.headlineSmall)
                Button(onClick = { onStart(Phase.STUDY, settings.study) }, modifier = Modifier.fillMaxWidth()) {
                    Text(pluralStringResource(R.plurals.minutes, settings.study, settings.study))
                }
                FilledTonalButton(
                    onClick = { onStart(Phase.STUDY, settings.otherStudy()) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(pluralStringResource(R.plurals.minutes, settings.otherStudy(), settings.otherStudy())) }
                val pause = state.breakMinutes(System.currentTimeMillis(), settings)
                FilledTonalButton(
                    onClick = { onStart(Phase.BREAK, pause) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.start_break, pause)) }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.today),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    minutesText(todayMinutes),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** Legge l'orologio da sé, così ogni secondo si ridisegna solo l'anello. */
@Composable
fun FocusRing(state: FocusState, diameter: Dp, modifier: Modifier = Modifier) {
    val now by rememberNow(1_000)
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = { 1f - state.progress(now) },
            modifier = Modifier.size(diameter),
            strokeWidth = diameter / 16,
            strokeCap = StrokeCap.Round,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                formatRemaining(state.remaining(now)),
                style = TextStyle(
                    fontSize = (diameter.value / 4.4f).sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
            )
            Text(
                if (state.phase == Phase.STUDY) stringResource(R.string.phase_study) else stringResource(R.string.phase_break),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
