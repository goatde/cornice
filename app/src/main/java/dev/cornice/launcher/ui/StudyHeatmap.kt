package dev.cornice.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.StudyLog
import dev.cornice.launcher.focus.studyLevel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

private val GAP = 3.dp
private val LABELS = 18.dp
private val DAY_LABELS = 30.dp

/** Un solo colore, dal fondo all'accento: più è acceso, più hai studiato. */
private fun levelColor(colors: ColorScheme, level: Int): Color {
    // Anche il giorno vuoto si deve distinguere dal riquadro, o la griglia sparisce.
    val empty = lerp(colors.surfaceContainerHigh, colors.onSurfaceVariant, 0.16f)
    return if (level == 0) empty else lerp(empty, colors.primary, 0.25f * level)
}

/** Un anno di studio come il grafico dei contributi di GitHub: una colonna a settimana, dal lunedì. */
@Composable
fun StudyHeatmap(log: StudyLog, today: LocalDate, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val text = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val locale = textLocale()
    val description = stringResource(R.string.study_heatmap, minutesText(log.on(today)))
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    var picked by remember { mutableStateOf<LocalDate?>(null) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Un anno se ci sta; su uno schermo stretto meno settimane, ma caselle che si toccano bene.
            val weeks = ((maxWidth - DAY_LABELS) / 16.dp).toInt().coerceIn(8, 53)
            val step = (maxWidth - DAY_LABELS) / weeks
            val first = monday.minusWeeks(weeks - 1L)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(LABELS + step * 7)
                    .semantics { contentDescription = description }
                    .pointerInput(first, step) {
                        detectTapGestures { at ->
                            val week = ((at.x - DAY_LABELS.toPx()) / step.toPx()).toInt()
                            val day = ((at.y - LABELS.toPx()) / step.toPx()).toInt()
                            picked = if (at.x < DAY_LABELS.toPx() || at.y < LABELS.toPx() || week >= weeks || day > 6) null
                            else first.plusDays(week * 7L + day).takeIf { it <= today }
                        }
                    },
            ) {
                val cell = step.toPx()
                val side = cell - GAP.toPx()
                val left = DAY_LABELS.toPx()
                val top = LABELS.toPx()
                val corner = CornerRadius(3.dp.toPx())
                for (day in 0..4 step 2) {
                    val label = text.measure(first.plusDays(day.toLong()).show("EEE", locale), labels)
                    drawText(label, topLeft = Offset(0f, top + day * cell + (side - label.size.height) / 2))
                }
                var free = 0f
                for (week in 0 until weeks) {
                    val start = first.plusWeeks(week.toLong())
                    // Il mese sta sopra la settimana che ne contiene il primo giorno.
                    val month = (0L..6L).map(start::plusDays).firstOrNull { it.dayOfMonth == 1 }
                    if (month != null) {
                        val label = text.measure(month.show("MMM", locale), labels)
                        val x = left + week * cell
                        if (x >= free && x + label.size.width <= size.width) {
                            drawText(label, topLeft = Offset(x, 0f))
                            free = x + label.size.width + 6.dp.toPx()
                        }
                    }
                    for (day in 0..6) {
                        val date = start.plusDays(day.toLong())
                        if (date > today) break
                        val at = Offset(left + week * cell, top + day * cell)
                        drawRoundRect(levelColor(colors, studyLevel(log.on(date))), at, Size(side, side), corner)
                        if (date == picked) {
                            drawRoundRect(colors.onSurface, at, Size(side, side), corner, style = Stroke(1.5.dp.toPx()))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val day = picked ?: today
            Text(
                stringResource(
                    R.string.day_total,
                    day.showDate("EEEEdMMMM", locale),
                    if (log.on(day) == 0) stringResource(R.string.no_study) else minutesText(log.on(day)),
                ),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            Text(stringResource(R.string.less), style = labels)
            for (level in 0..4) Box(Modifier.size(12.dp).background(levelColor(colors, level), RoundedCornerShape(3.dp)))
            Text(stringResource(R.string.more), style = labels)
        }
    }
}
