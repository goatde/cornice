package dev.cornice.launcher.tiling

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import dev.cornice.launcher.focus.FocusActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

/** Dove sta Shizuku, nell'ordine in cui l'utente deve sistemarlo. */
enum class ShellState { Missing, Stopped, Permission, Denied, Starting, Ready }

/**
 * I poteri della shell con Shizuku: elenco dei task, ridimensionamento e chiusura. Se Shizuku si ferma
 * (riavvio del tablet) torna da solo a [ShellState.Stopped] e Cornice fa come senza; quando torna, riprende.
 */
object Shell {
    const val TAG = "Shell"
    private const val MANAGER = "moe.shizuku.privileged.api"
    private const val REQUEST = 7301

    private val _state = MutableStateFlow(ShellState.Stopped)
    val state: StateFlow<ShellState> = _state.asStateFlow()

    @Volatile private var service: IShellWindows? = null
    @Volatile private var wanted = false
    private var bound = false
    private var listening = false
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    /** Vero quando l'opzione è accesa e il servizio risponde. */
    val active: Boolean get() = wanted && service != null

    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val dead = Shizuku.OnBinderDeadListener {
        Log.i(TAG, "Shizuku fermo")
        // Il servizio della shell sopravvive a Shizuku: va chiuso a mano, o ne resta uno a ogni riavvio.
        service?.let { old -> Thread { runCatching { old.destroy() } }.start() }
        service = null
        bound = false
        refresh()
    }
    private val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder?.pingBinder() != true) return
            service = IShellWindows.Stub.asInterface(binder)
            Log.i(TAG, "Servizio della shell attivo")
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.i(TAG, "Servizio della shell fermo")
            service = null
            bound = false
            refresh()
        }
    }

    /** Da chiamare quando cambia l'opzione e quando la Home torna in vista. */
    fun sync(context: Context, on: Boolean) {
        app = context.applicationContext
        wanted = on
        if (!listening) {
            listening = true
            Shizuku.addBinderReceivedListenerSticky(received, main)
            Shizuku.addBinderDeadListener(dead, main)
            Shizuku.addRequestPermissionResultListener(answered, main)
        }
        refresh()
    }

    /** L'app di Shizuku; null se non c'è. */
    fun managerIntent(context: Context) = context.packageManager.getLaunchIntentForPackage(MANAGER)

    fun requestPermission() {
        if (Shizuku.pingBinder()) Shizuku.requestPermission(REQUEST)
    }

    private fun refresh() {
        if (!::app.isInitialized) return
        val alive = Shizuku.pingBinder() && !Shizuku.isPreV11()
        if (!alive) service = null
        val next = when {
            !alive -> if (installed()) ShellState.Stopped else ShellState.Missing
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                if (Shizuku.shouldShowRequestPermissionRationale()) ShellState.Denied else ShellState.Permission
            service != null -> ShellState.Ready
            else -> ShellState.Starting
        }
        if (wanted && next == ShellState.Starting && !bound) bind()
        if (!wanted && bound) unbind()
        if (_state.value != next) Log.i(TAG, "Stato: $next")
        _state.value = next
    }

    private fun args() = Shizuku.UserServiceArgs(ComponentName(app, ShellService::class.java))
        .daemon(false)
        .processNameSuffix("shell")
        .version(app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode.toInt())

    private fun bind() {
        bound = true
        try {
            Shizuku.bindUserService(args(), connection)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Servizio della shell non avviato", e)
            bound = false
        }
    }

    private fun unbind() {
        bound = false
        service = null
        try {
            Shizuku.unbindUserService(args(), connection, true)
        } catch (_: RuntimeException) {
            // Shizuku già fermo: il servizio se n'è andato con lui.
        }
    }

    private fun installed() = try {
        app.packageManager.getPackageInfo(MANAGER, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * I task aperti; null se Shizuku non risponde, e allora chi chiama fa come senza. Di Cornice c'è solo l'app
     * del timer: Home e pannello hanno lo stesso pacchetto, ma non si spostano né si chiudono.
     */
    fun tasks(): List<ShellTask>? {
        val tasks = call { it.tasks().mapNotNull(ShellTask::parse) } ?: return null
        val timer = ComponentName(app, FocusActivity::class.java).flattenToString()
        return tasks.filter { it.packageName != app.packageName || it.component == timer }
    }

    fun resize(taskId: Int, tile: Tile): Boolean = call {
        Log.i(TAG, "Task $taskId in ${tile.left},${tile.top},${tile.right},${tile.bottom}")
        it.resize(taskId, tile.left, tile.top, tile.right, tile.bottom)
    } ?: false

    /** Falso se non è riuscito: la finestra si ridimensiona ancora con il dito. */
    fun setResizeable(taskId: Int, on: Boolean): Boolean = call {
        it.setResizeable(taskId, on)
        Log.i(TAG, "Task $taskId ${if (on) "sbloccato" else "bloccato"}")
        true
    } ?: false

    /** Mostra e nasconde i task insieme, senza chiudere le app. Falso se non è riuscito. */
    fun setHidden(show: Collection<Int>, hide: Collection<Int>): Boolean = call {
        it.setHidden(show.toIntArray(), hide.toIntArray())
        Log.i(TAG, "Mostrati $show, nascosti $hide")
        true
    } ?: false

    fun close(taskId: Int): Boolean = call { it.close(taskId).also { done -> Log.i(TAG, "Task $taskId chiuso: $done") } } ?: false

    private inline fun <T> call(block: (IShellWindows) -> T): T? {
        val shell = service?.takeIf { wanted } ?: return null
        return try {
            block(shell)
        } catch (e: RemoteException) {
            Log.w(TAG, "Shizuku non risponde", e)
            main.post(::refresh)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Chiamata fallita", e)
            null
        }
    }
}
