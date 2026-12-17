package dev.cornice.launcher.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow

data class Battery(val percent: Int, val plugged: Boolean)

/** Ora corrente, aggiornata allo scoccare di ogni [periodMs]. Si ferma a schermata nascosta. */
@Composable
fun rememberNow(periodMs: Long): State<Long> {
    val ticks = remember(periodMs) {
        flow {
            while (true) {
                val now = System.currentTimeMillis()
                emit(now)
                delay(periodMs - now % periodMs)
            }
        }
    }
    return ticks.collectAsStateWithLifecycle(System.currentTimeMillis())
}

@Composable
fun rememberBattery(): State<Battery?> {
    val context = LocalContext.current.applicationContext
    val battery = remember(context) {
        callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    trySend(intent.toBattery())
                }
            }
            val sticky = context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            sticky?.let { trySend(it.toBattery()) }
            awaitClose { context.unregisterReceiver(receiver) }
        }
    }
    return battery.collectAsStateWithLifecycle(null)
}

private fun Intent.toBattery() = Battery(
    percent = getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 /
        getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1),
    plugged = getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
)
