package dev.cornice.launcher.focus

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import dev.cornice.launcher.R
import dev.cornice.launcher.panel.PanelActivity

private const val NOTIFICATION_ID = 1
/** Una sveglia arrivata prima del tempo è di prima dei cinque minuti in più: ce n'è già un'altra. */
private const val EARLY_MS = 2_000L

class FocusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        FocusTimer.restore(context)
        val now = System.currentTimeMillis()
        val running = FocusTimer.state.value
        if (!running.running || running.endsAt - now > EARLY_MS) return
        val settings = FocusSettingsStore.settings.value
        val ended = FocusTimer.finish(context, now)
        val started = FocusTimer.state.value.automatic(now, settings)
        if (started != null) FocusTimer.start(context, started.phase, started.minutes, now)
        notify(context, ended, started, settings)
        if (started?.phase == Phase.BREAK && settings.breakPanel) PanelActivity.openTimer(context, alone = true)
    }

    private fun notify(context: Context, ended: Phase, started: NextPhase?, settings: FocusSettings) {
        val today = context.resources.formatMinutes(FocusTimer.todayMinutes.value)
        val detail = when {
            started?.phase == Phase.BREAK -> context.getString(R.string.break_started_detail, today, started.minutes)
            started != null -> context.getString(R.string.study_started_detail, FocusTimer.state.value.done + 1, settings.sessions)
            ended == Phase.STUDY -> context.getString(R.string.study_ended_detail, today)
            FocusTimer.state.value.done == 0 -> context.getString(R.string.cycle_ended_detail, today)
            else -> context.getString(R.string.break_ended_detail)
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, FocusActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            Notification.Builder(context, focusChannel(context, ended, settings))
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(context.getString(if (ended == Phase.STUDY) R.string.study_ended else R.string.break_ended))
                .setContentText(detail)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}

fun Resources.formatMinutes(minutes: Int): String = formatMinutes(minutes) { format, numbers -> getString(format, *numbers) }

/** [text] legge il formato dalle risorse, che nei test non ci sono. */
fun formatMinutes(minutes: Int, text: (Int, Array<Any>) -> String): String = when {
    minutes < 60 -> text(R.string.duration_minutes, arrayOf(minutes))
    minutes % 60 == 0 -> text(R.string.duration_hours, arrayOf(minutes / 60))
    else -> text(R.string.duration_hours_minutes, arrayOf(minutes / 60, minutes % 60))
}
