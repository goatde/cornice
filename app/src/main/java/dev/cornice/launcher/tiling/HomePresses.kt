package dev.cornice.launcher.tiling

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Quanto si aspetta la Home dopo averla chiamata con il tasto: poi la fila parte lo stesso. */
private const val HOME_KEY_MS = 1_500L

/** Le pressioni del tasto Home: distingue quelle di Cornice da quelle dell'utente. */
class HomePresses {
    /** Gli avvisi delle pressioni di Home fatte da Cornice: il tasto e l'intent che riceve la Home. */
    private val ownKeys = OwnPresses()
    private val ownIntents = OwnPresses()
    /** Le pressioni di Cornice che non hanno ancora portato alla Home. */
    private val homeComing = MutableStateFlow(0)

    /** Il tasto Home, con il servizio di accessibilità. */
    fun press(): Boolean {
        if (!HomeKey.press()) return false
        val now = SystemClock.uptimeMillis()
        ownKeys.pressed(now)
        ownIntents.pressed(now)
        homeComing.value = ownIntents.pending
        return true
    }

    /** Il tasto Home è stato premuto: falso se è stata Cornice, e allora la fila va avanti. */
    fun byUser(): Boolean = !ownKeys.arrived(SystemClock.uptimeMillis()).also {
        Log.i(HomeKey.TAG, if (it) "Tasto Home: Cornice" else "Tasto Home: utente")
    }

    /** Come [byUser], per l'intent che il tasto manda alla Home. */
    fun homeByUser(): Boolean = !ownIntents.arrived(SystemClock.uptimeMillis()).also {
        homeComing.value = ownIntents.pending
        Log.i(HomeKey.TAG, if (it) "Home davanti: Cornice" else "Home davanti: utente")
    }

    /** Dopo [press]: aspetta che la Home sia davanti ([front]). */
    suspend fun awaitHome(front: Flow<Boolean>) {
        if (homeComing.value == 0) return
        val arrived = withTimeoutOrNull(HOME_KEY_MS) {
            combine(homeComing, front) { coming, there -> coming == 0 && there }.first { it }
        }
        if (arrived == null) {
            homeComing.value = 0
            Log.w(HomeKey.TAG, "La Home non ha risposto: la fila parte lo stesso")
        }
    }
}
