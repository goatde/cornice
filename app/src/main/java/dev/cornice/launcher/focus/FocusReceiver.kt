package dev.cornice.launcher.focus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.cornice.launcher.MainActivity
import dev.cornice.launcher.R

private const val CHANNEL = "focus"
private const val NOTIFICATION_ID = 1

class FocusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        FocusTimer.restore(context)
        if (!FocusTimer.state.value.running) return
        val ended = FocusTimer.close(context)

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Timer di studio", NotificationManager.IMPORTANCE_HIGH),
        )
        val openHome = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(if (ended == Phase.STUDY) "Sessione finita" else "Pausa finita")
                .setContentText(
                    if (ended == Phase.STUDY) "Oggi: ${formatMinutes(FocusTimer.todayMinutes.value)}. Fai pausa."
                    else "Si ricomincia.",
                )
                .setContentIntent(openHome)
                .setAutoCancel(true)
                .build(),
        )
    }
}

fun formatMinutes(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}
