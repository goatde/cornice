package dev.cornice.launcher.focus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

enum class Phase { STUDY, BREAK }

data class FocusState(
    val phase: Phase = Phase.STUDY,
    val startedAt: Long = 0,
    val endsAt: Long = 0,
) {
    val running: Boolean get() = endsAt > 0

    fun remaining(now: Long): Long = (endsAt - now).coerceAtLeast(0)

    fun progress(now: Long): Float =
        if (!running) 0f else ((now - startedAt).toFloat() / (endsAt - startedAt)).coerceIn(0f, 1f)

    /** Minuti di studio da accreditare se la sessione si chiude adesso. */
    fun studiedMinutes(now: Long): Int =
        if (!running || phase != Phase.STUDY) 0
        else ((minOf(now, endsAt) - startedAt) / 60_000).toInt().coerceAtLeast(0)
}

/**
 * Timer unico per tutto il processo. Lo stato sta nelle SharedPreferences, così sopravvive
 * se Android uccide il launcher; la fine è affidata ad AlarmManager e arriva a [FocusReceiver].
 */
object FocusTimer {

    private const val LATE_ALARM_MS = 60_000L

    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()

    private val _todayMinutes = MutableStateFlow(0)
    val todayMinutes: StateFlow<Int> = _todayMinutes.asStateFlow()

    fun restore(context: Context, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        val saved = FocusState(
            phase = Phase.entries[p.getInt("phase", 0)],
            startedAt = p.getLong("startedAt", 0),
            endsAt = p.getLong("endsAt", 0),
        )
        _state.value = saved
        refreshToday(context)
        when {
            !saved.running -> Unit
            now > saved.endsAt + LATE_ALARM_MS -> close(context, now)
            // Le sveglie non sopravvivono al riavvio: rimetterla non costa nulla.
            else -> schedule(context, saved.endsAt)
        }
    }

    fun start(context: Context, phase: Phase, minutes: Int, now: Long = System.currentTimeMillis()) {
        if (_state.value.running) stop(context, now)
        val next = FocusState(phase, now, now + minutes * 60_000L)
        save(context, next)
        schedule(context, next.endsAt)
    }

    private fun schedule(context: Context, at: Long) =
        context.getSystemService(AlarmManager::class.java)
            .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))

    fun stop(context: Context, now: Long = System.currentTimeMillis()) {
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))
        close(context, now)
    }

    /** Accredita i minuti, azzera il timer e restituisce la fase appena conclusa. */
    fun close(context: Context, now: Long = System.currentTimeMillis()): Phase {
        val ended = _state.value
        val minutes = ended.studiedMinutes(now)
        if (minutes > 0) {
            val p = prefs(context)
            val today = LocalDate.now().toString()
            val before = if (p.getString("day", null) == today) p.getInt("minutes", 0) else 0
            p.edit { putString("day", today).putInt("minutes", before + minutes) }
        }
        refreshToday(context)
        save(context, FocusState(phase = ended.phase))
        return ended.phase
    }

    fun refreshToday(context: Context) {
        val p = prefs(context)
        _todayMinutes.value =
            if (p.getString("day", null) == LocalDate.now().toString()) p.getInt("minutes", 0) else 0
    }

    private fun save(context: Context, state: FocusState) {
        _state.value = state
        prefs(context).edit {
            putInt("phase", state.phase.ordinal)
            putLong("startedAt", state.startedAt)
            putLong("endsAt", state.endsAt)
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("focus", Context.MODE_PRIVATE)

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, FocusReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
