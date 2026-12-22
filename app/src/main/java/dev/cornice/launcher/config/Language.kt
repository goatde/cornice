package dev.cornice.launcher.config

import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Context
import android.content.res.Resources
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.edit
import dev.cornice.launcher.R
import dev.cornice.launcher.focus.FOCUS_CHANNEL
import dev.cornice.launcher.panel.PRESENCE_CHANNEL
import java.util.Locale

private const val TAG = "Language"
private const val RESTART_MS = 500L

/** Le lingue di Cornice, da tenere uguali a res/xml/locales_config.xml. La scelta la conserva Android. */
enum class Language(private val tag: String, @param:StringRes val label: Int) {
    SYSTEM("", R.string.language_system),
    ENGLISH("en", R.string.language_english),
    ITALIAN("it", R.string.language_italian);

    companion object {
        private fun manager(context: Context) = context.getSystemService(LocaleManager::class.java)

        fun chosen(context: Context): Language {
            val language = manager(context).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language
            return entries.find { it.tag == language } ?: SYSTEM
        }

        private fun prefs(context: Context) = context.getSharedPreferences("language", Context.MODE_PRIVATE)

        /**
         * Android rifiuta il cambio, con un'eccezione, se nello stesso processo Cornice ha già cambiato lingua da
         * app normale e ora è la Home, o al contrario. Con un processo nuovo funziona: la scelta aspetta lì, e
         * Android riapre subito la Home.
         */
        fun choose(context: Context, language: Language) {
            try {
                set(context, language)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Lingua rifiutata: riavvio Cornice", e)
                prefs(context).edit(commit = true) { putString("pending", language.name) }
                // Il tempo di scrivere le preferenze cambiate da poco.
                Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, RESTART_MS)
            }
        }

        private fun set(context: Context, language: Language) {
            manager(context).applicationLocales = LocaleList.forLanguageTags(language.tag)
        }

        /** La scelta rimasta in attesa di un processo nuovo. Vero se c'era: le impostazioni erano aperte. */
        fun applyPending(context: Context): Boolean {
            val name = prefs(context).getString("pending", null) ?: return false
            prefs(context).edit(commit = true) { remove("pending") }
            try {
                entries.find { it.name == name }?.let { set(context, it) }
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Lingua rifiutata di nuovo", e)
            }
            return true
        }
    }
}

/** La lingua dei testi, per le date. Con il tablet in una lingua che Cornice non ha, i testi sono in inglese. */
fun Resources.textLocale(): Locale = textLocale(configuration.locales[0], getString(R.string.language_code))

/** Se la lingua è la stessa resta la variante del tablet, come l'inglese britannico. */
fun textLocale(current: Locale, language: String): Locale =
    if (current.language == language) current else Locale.forLanguageTag(language)

/** I canali di notifica già creati tengono il nome nella lingua di prima, finché non li si riscrive. */
fun renameChannels(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    for ((id, name) in listOf(FOCUS_CHANNEL to R.string.study_timer, PRESENCE_CHANNEL to R.string.presence_sensor)) {
        val channel = manager.getNotificationChannel(id) ?: continue
        channel.name = context.getString(name)
        manager.createNotificationChannel(channel)
    }
}
