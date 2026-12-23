package dev.cornice.launcher.focus

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** I colori tra cui scegliere per la pausa. Il primo è quello di partenza. */
val BREAK_COLORS = listOf(
    0xFF00E676, 0xFF00E5FF, 0xFF2979FF, 0xFF7C4DFF, 0xFFFF4081, 0xFFFF5252, 0xFFFF9100, 0xFFFFD600,
).map { it.toInt() }

/** Dopo quest'ora di nulla una sessione nuova non continua il ciclo di prima. */
private const val CYCLE_GAP_MS = 60 * 60_000L

/** Le scelte del timer. Durate in minuti. */
data class FocusSettings(
    val study: Int = 50,
    val shortBreak: Int = 10,
    val longBreak: Int = 20,
    /** Dopo quante sessioni arriva la pausa lunga, che chiude il ciclo. */
    val sessions: Int = 4,
    val autoBreak: Boolean = false,
    val autoStudy: Boolean = false,
    /** La pausa apre il pannello a tutto schermo. */
    val breakPanel: Boolean = true,
    val breakColor: Int = BREAK_COLORS.first(),
    /** null è il suono di Android, vuoto è nessun suono. */
    val studySound: String? = null,
    val breakSound: String? = null,
    val vibrate: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("study", study)
        .put("shortBreak", shortBreak)
        .put("longBreak", longBreak)
        .put("sessions", sessions)
        .put("autoBreak", autoBreak)
        .put("autoStudy", autoStudy)
        .put("breakPanel", breakPanel)
        .put("breakColor", breakColor)
        .put("vibrate", vibrate)
        // Con null la chiave non c'è.
        .putOpt("studySound", studySound)
        .putOpt("breakSound", breakSound)

    companion object {
        val STUDY = 5..120
        val SHORT = 1..30
        val LONG = 5..60
        val SESSIONS = 2..8

        /** Un valore fuori misura in un file toccato a mano non deve bloccare il timer. */
        fun fromJson(json: JSONObject): FocusSettings {
            val base = FocusSettings()
            return FocusSettings(
                study = json.optInt("study", base.study).coerceIn(STUDY),
                shortBreak = json.optInt("shortBreak", base.shortBreak).coerceIn(SHORT),
                longBreak = json.optInt("longBreak", base.longBreak).coerceIn(LONG),
                sessions = json.optInt("sessions", base.sessions).coerceIn(SESSIONS),
                autoBreak = json.optBoolean("autoBreak", base.autoBreak),
                autoStudy = json.optBoolean("autoStudy", base.autoStudy),
                breakPanel = json.optBoolean("breakPanel", base.breakPanel),
                breakColor = json.optInt("breakColor", base.breakColor).takeIf { it in BREAK_COLORS } ?: base.breakColor,
                studySound = if (json.has("studySound")) json.getString("studySound") else null,
                breakSound = if (json.has("breakSound")) json.getString("breakSound") else null,
                vibrate = json.optBoolean("vibrate", base.vibrate),
            )
        }
    }
}

/** Una copia per tutto il processo, come le altre impostazioni. */
object FocusSettingsStore {
    private val _settings = MutableStateFlow(FocusSettings())
    val settings: StateFlow<FocusSettings> = _settings.asStateFlow()

    private fun prefs(context: Context) = context.getSharedPreferences("focus_settings", Context.MODE_PRIVATE)

    fun restore(context: Context) {
        prefs(context).getString("values", null)?.let {
            _settings.value = runCatching { FocusSettings.fromJson(JSONObject(it)) }.getOrDefault(FocusSettings())
        }
    }

    fun save(context: Context, settings: FocusSettings) {
        val before = _settings.value
        _settings.value = settings
        prefs(context).edit { putString("values", settings.toJson().toString()) }
        // Una durata scelta adesso vale già dalla prossima sessione del ciclo.
        if (settings.study != before.study) FocusTimer.forgetLength(context)
    }
}

/** Cosa viene dopo. */
data class NextPhase(val phase: Phase, val minutes: Int, val long: Boolean = false)

/** Le sessioni già fatte nel ciclo; zero se dall'ultima è passato troppo tempo. */
fun FocusState.doneBy(now: Long): Int = if (!running && now - endedAt > CYCLE_GAP_MS) 0 else done

/** Lo stato a riposo quando una fase arriva in fondo (o si salta). Dopo la pausa lunga il ciclo riparte da zero. */
fun FocusState.finished(now: Long, sessions: Int): FocusState = FocusState(
    phase = phase,
    done = when {
        phase == Phase.STUDY -> done + 1
        done >= sessions -> 0
        else -> done
    },
    endedAt = now,
    study = study,
)

/** La fase da proporre a timer fermo. */
fun FocusState.next(now: Long, settings: FocusSettings): NextPhase {
    val done = doneBy(now)
    return when {
        done == 0 -> NextPhase(Phase.STUDY, settings.study)
        phase == Phase.STUDY && done >= settings.sessions -> NextPhase(Phase.BREAK, settings.longBreak, long = true)
        phase == Phase.STUDY -> NextPhase(Phase.BREAK, settings.shortBreak)
        else -> NextPhase(Phase.STUDY, if (study > 0) study else settings.study)
    }
}

/**
 * La fase che parte da sola, null se si aspetta l'utente. A ciclo finito ci si ferma sempre: chi si è alzato
 * non deve trovarsi ore di studio mai fatte.
 */
fun FocusState.automatic(now: Long, settings: FocusSettings): NextPhase? = when {
    done == 0 -> null
    phase == Phase.STUDY -> next(now, settings).takeIf { settings.autoBreak }
    else -> next(now, settings).takeIf { settings.autoStudy }
}

/** La durata della seconda scelta rapida, accanto a quella delle impostazioni. */
fun FocusSettings.otherStudy(): Int = if (study == 25) 50 else 25

/** Quanto dura la pausa se la si comincia adesso: lunga se il ciclo è completo. */
fun FocusState.breakMinutes(now: Long, settings: FocusSettings): Int =
    next(now, settings).takeIf { it.phase == Phase.BREAK }?.minutes ?: settings.shortBreak
