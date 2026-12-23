package dev.cornice.launcher.focus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import dev.cornice.launcher.R

/** Il canale unico di prima che i suoni si potessero scegliere. */
private const val OLD_CHANNEL = "focus"

private fun prefix(ended: Phase) = "focus_${ended.name.lowercase()}_"
private fun name(ended: Phase) = if (ended == Phase.STUDY) R.string.study_ended else R.string.break_ended

/**
 * Il canale per la fine di [ended], con il suo suono. Android non lascia cambiare il suono di un canale già
 * creato: a una scelta nuova corrisponde un canale nuovo, e quello di prima si toglie.
 */
fun focusChannel(context: Context, ended: Phase, settings: FocusSettings): String {
    val manager = context.getSystemService(NotificationManager::class.java)
    val sound = soundOf(context, if (ended == Phase.STUDY) settings.studySound else settings.breakSound)
    val id = prefix(ended) + Integer.toHexString("$sound ${settings.vibrate}".hashCode())
    manager.notificationChannels
        .filter { it.id == OLD_CHANNEL || (it.id.startsWith(prefix(ended)) && it.id != id) }
        .forEach { manager.deleteNotificationChannel(it.id) }
    manager.createNotificationChannel(
        NotificationChannel(id, context.getString(name(ended)), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            enableVibration(settings.vibrate)
        },
    )
    return id
}

/** null è il silenzio. Un suono sparito, o di un altro tablet, lascia il posto a quello di Android. */
private fun soundOf(context: Context, saved: String?): Uri? {
    val standard = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
    if (saved == null) return standard
    if (saved.isEmpty()) return null
    val uri = Uri.parse(saved)
    return try {
        context.contentResolver.openAssetFileDescriptor(uri, "r").use { if (it == null) standard else uri }
    } catch (_: Exception) {
        standard
    }
}

fun renameFocusChannels(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    for (ended in Phase.entries) for (channel in manager.notificationChannels.filter { it.id.startsWith(prefix(ended)) }) {
        channel.name = context.getString(name(ended))
        manager.createNotificationChannel(channel)
    }
}
