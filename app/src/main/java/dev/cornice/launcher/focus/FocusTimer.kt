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
    /** Le sessioni finite nel ciclo in corso. */
    val done: Int = 0,
    /** Quando è finita l'ultima fase, a timer fermo. */
    val endedAt: Long = 0,
    /** Quanto dura una sessione in questo ciclo: chi parte con 25 minuti continua con 25. */
    val study: Int = 0,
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
    private const val EXTRA_MS = 5 * 60_000L

    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()

    private val _todayMinutes = MutableStateFlow(0)
    val todayMinutes: StateFlow<Int> = _todayMinutes.asStateFlow()

    private val _weekMinutes = MutableStateFlow(0)
    val weekMinutes: StateFlow<Int> = _weekMinutes.asStateFlow()

    private val _history = MutableStateFlow(StudyLog())
    val history: StateFlow<StudyLog> = _history.asStateFlow()

    fun restore(context: Context, now: Long = System.currentTimeMillis()) {
        FocusSettingsStore.restore(context)
        val p = prefs(context)
        val saved = FocusState(
            phase = Phase.entries[p.getInt("phase", 0)],
            startedAt = p.getLong("startedAt", 0),
            endsAt = p.getLong("endsAt", 0),
            done = p.getInt("done", 0),
            endedAt = p.getLong("endedAt", 0),
            study = p.getInt("study", 0),
        )
        _state.value = saved
        refreshToday(context)
        when {
            !saved.running -> Unit
            now > saved.endsAt + LATE_ALARM_MS -> finish(context, saved.endsAt)
            // Le sveglie non sopravvivono al riavvio: rimetterla non costa nulla.
            else -> schedule(context, saved.endsAt)
        }
    }

    fun start(context: Context, phase: Phase, minutes: Int, now: Long = System.currentTimeMillis()) {
        if (_state.value.running) stop(context, now)
        val before = _state.value
        val next = FocusState(
            phase, now, now + minutes * 60_000L,
            done = before.doneBy(now),
            study = if (phase == Phase.STUDY) minutes else before.study,
        )
        save(context, next)
        schedule(context, next.endsAt)
    }

    private fun schedule(context: Context, at: Long) =
        context.getSystemService(AlarmManager::class.java)
            .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))

    /** Fermarlo a mano chiude anche il ciclo. */
    fun stop(context: Context, now: Long = System.currentTimeMillis()) {
        cancel(context)
        credit(context, now)
        save(context, FocusState(phase = _state.value.phase))
    }

    /** La fase è arrivata in fondo: accredita i minuti e restituisce quella appena conclusa. */
    fun finish(context: Context, now: Long = System.currentTimeMillis()): Phase {
        val ended = _state.value
        credit(context, now)
        save(context, ended.finished(now, FocusSettingsStore.settings.value.sessions))
        return ended.phase
    }

    /** Passa subito alla fase dopo. */
    fun skip(context: Context, now: Long = System.currentTimeMillis()) {
        if (!_state.value.running) return
        cancel(context)
        finish(context, now)
        val next = _state.value.next(now, FocusSettingsStore.settings.value)
        start(context, next.phase, next.minutes, now)
    }

    /** Altri cinque minuti. */
    fun extend(context: Context) {
        val state = _state.value
        if (!state.running) return
        val longer = state.copy(endsAt = state.endsAt + EXTRA_MS)
        save(context, longer)
        schedule(context, longer.endsAt)
    }

    /** La prossima sessione del ciclo dura quanto dicono le impostazioni. */
    fun forgetLength(context: Context) = save(context, _state.value.copy(study = 0))

    private fun cancel(context: Context) =
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))

    private fun credit(context: Context, now: Long) {
        val ended = _state.value
        val minutes = ended.studiedMinutes(now)
        // Il giorno è quello in cui la sessione è finita, anche se la si chiude il giorno dopo.
        if (minutes > 0) saveLog(context, log(context).add(dayOf(minOf(now, ended.endsAt)), minutes))
        refreshToday(context)
    }

    fun refreshToday(context: Context) {
        val log = log(context)
        val today = LocalDate.now()
        _history.value = log
        _todayMinutes.value = log.on(today)
        _weekMinutes.value = log.week(today)
    }

    /** Tutti i giorni studiati. Fino alla 0.4 si teneva solo l'ultimo, in "day" e "minutes". */
    fun log(context: Context): StudyLog {
        val p = prefs(context)
        p.getString("log", null)?.let { return StudyLog.parse(it) }
        return StudyLog.of(listOf(p.getString("day", null).orEmpty() to p.getInt("minutes", 0)))
    }

    /** Riporta i giorni di un file di configurazione, senza togliere quelli già presenti. */
    fun restoreLog(context: Context, saved: StudyLog) {
        saveLog(context, log(context).merge(saved))
        refreshToday(context)
    }

    private fun saveLog(context: Context, log: StudyLog) = prefs(context).edit { putString("log", log.format()) }

    private fun save(context: Context, state: FocusState) {
        _state.value = state
        prefs(context).edit {
            putInt("phase", state.phase.ordinal)
            putLong("startedAt", state.startedAt)
            putLong("endsAt", state.endsAt)
            putInt("done", state.done)
            putLong("endedAt", state.endedAt)
            putInt("study", state.study)
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("focus", Context.MODE_PRIVATE)

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, FocusReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
