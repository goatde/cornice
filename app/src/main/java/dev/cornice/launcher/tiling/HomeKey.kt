package dev.cornice.launcher.tiling

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.edit
import dev.cornice.launcher.config.OptionsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Preme Home e basta: su One UI solo il tasto riduce le finestre libere, l'intent no. */
class HomeKeyService : AccessibilityService() {
    override fun onServiceConnected() = HomeKey.attach(this)

    override fun onUnbind(intent: Intent?): Boolean {
        HomeKey.detach(this)
        return false
    }

    override fun onDestroy() {
        HomeKey.detach(this)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}

/** Il servizio che preme Home: spento di base, e sparisce da Android quando l'opzione è spenta. */
object HomeKey {
    const val TAG = "HomeKey"
    private const val GRANTED = "granted"
    private var service: HomeKeyService? = null
    private val _ready = MutableStateFlow(false)
    /** Vero quando Android lo ha avviato: solo allora Cornice può premere Home. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    fun press(): Boolean {
        val done = service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) ?: return false
        Log.i(TAG, "GLOBAL_ACTION_HOME: $done")
        return done
    }

    /** Porta il componente dove dice l'opzione. Da chiamare quando cambia l'opzione o il consenso. */
    fun sync(context: Context) {
        val options = OptionsStore.options.value
        val wanted = options.tiling && options.separateWorkspaces && FreeWindows.supported(context)
        val component = ComponentName(context, HomeKeyService::class.java)
        val prefs = context.getSharedPreferences("home_key", Context.MODE_PRIVATE)
        val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val granted = grantedIn(list.orEmpty(), component.packageName, component.className)

        when (consent(wanted, granted, before = prefs.getBoolean(GRANTED, false))) {
            Consent.Off -> {
                prefs.edit { remove(GRANTED) }
                service?.disableSelf()
                enable(context, component, false)
            }
            Consent.Waiting -> enable(context, component, true)
            Consent.Granted -> {
                prefs.edit { putBoolean(GRANTED, true) }
                enable(context, component, true)
            }
            Consent.Revoked -> {
                Log.i(TAG, "Consenso tolto da Android")
                prefs.edit { remove(GRANTED) }
                enable(context, component, false)
                OptionsStore.save(context, options.copy(separateWorkspaces = false))
            }
        }
    }

    fun openSettings() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    internal fun attach(next: HomeKeyService) {
        service = next
        _ready.value = true
        Log.i(TAG, "Servizio attivo")
    }

    internal fun detach(old: HomeKeyService) {
        if (service !== old) return
        service = null
        _ready.value = false
        Log.i(TAG, "Servizio fermo")
    }

    private fun enable(context: Context, component: ComponentName, on: Boolean) {
        val state = if (on) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        if (context.packageManager.getComponentEnabledSetting(component) == state) return
        context.packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
    }
}

enum class Consent { Off, Waiting, Granted, Revoked }

/** [before]: se c'era già. Distingue chi non lo ha ancora dato da chi lo ha tolto da Android. */
fun consent(wanted: Boolean, granted: Boolean, before: Boolean) = when {
    !wanted -> Consent.Off
    granted -> Consent.Granted
    before -> Consent.Revoked
    else -> Consent.Waiting
}

/** Se il servizio è nell'elenco di Android: "pacchetto/classe" separati da due punti, con la classe anche abbreviata. */
fun grantedIn(list: String, packageName: String, className: String) =
    list.split(':').any { it == "$packageName/$className" || it == "$packageName/${className.removePrefix(packageName)}" }

/** Quanto Cornice aspetta gli avvisi di una sua pressione di Home. */
private const val EXPECTED_MS = 3_000L
/** Un avviso doppio della stessa pressione: nessuno ripreme Home così in fretta. */
private const val ECHO_MS = 300L

/**
 * Distingue le pressioni di Home fatte da Cornice da quelle dell'utente: ognuna porta un avviso
 * identico, quindi contano solo le proprie ancora attese. Uno per tipo di avviso.
 */
class OwnPresses {
    private val expected = ArrayDeque<Long>()
    private var lastOwn: Long? = null
    val pending: Int get() = expected.size

    fun pressed(now: Long) = expected.addLast(now)

    /** È arrivato un avviso: vero se viene da una pressione di Cornice. */
    fun arrived(now: Long): Boolean {
        while (expected.isNotEmpty() && now - expected.first() > EXPECTED_MS) expected.removeFirst()
        if (expected.removeFirstOrNull() != null) {
            lastOwn = now
            return true
        }
        return lastOwn?.let { now - it <= ECHO_MS } ?: false
    }
}
