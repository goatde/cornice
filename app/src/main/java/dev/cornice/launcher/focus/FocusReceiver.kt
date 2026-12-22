package dev.cornice.launcher.focus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import dev.cornice.launcher.MainActivity
import dev.cornice.launcher.R

const val FOCUS_CHANNEL = "focus"
private const val NOTIFICATION_ID = 1

class FocusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        FocusTimer.restore(context)
        if (!FocusTimer.state.value.running) return
        val ended = FocusTimer.close(context)

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(FOCUS_CHANNEL, context.getString(R.string.study_timer), NotificationManager.IMPORTANCE_HIGH),
        )
        val openHome = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, FOCUS_CHANNEL)
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(context.getString(if (ended == Phase.STUDY) R.string.study_ended else R.string.break_ended))
                .setContentText(
                    if (ended == Phase.STUDY) {
                        context.getString(R.string.study_ended_detail, context.resources.formatMinutes(FocusTimer.todayMinutes.value))
                    } else {
                        context.getString(R.string.break_ended_detail)
                    },
                )
                .setContentIntent(openHome)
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
