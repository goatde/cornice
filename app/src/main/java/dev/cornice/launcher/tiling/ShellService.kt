package dev.cornice.launcher.tiling

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/** Come `am task resize`: la finestra resta viva e si ridisegna. */
private const val RESIZE_MODE_PRESERVE_WINDOW = 1
/** I valori di ActivityInfo, nascosti alle app. */
private const val RESIZE_MODE_UNRESIZEABLE = 0
private const val RESIZE_MODE_RESIZEABLE = 2

/**
 * Gira nel processo che Shizuku avvia come utente shell, fuori da Cornice: qui le API nascoste di Android
 * si chiamano con la riflessione senza blocchi. Riceve solo numeri; i comandi li sceglie lui.
 */
class ShellService : IShellWindows.Stub() {
    private val api by lazy { Class.forName("android.app.IActivityTaskManager") }
    private val tasksService: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }

    /** Un elenco al secondo, su ogni task: cercare i campi ogni volta costerebbe più di leggerli. */
    private val fields = ConcurrentHashMap<Pair<Class<*>, String>, Field>()
    private val getTasks: Method by lazy { api.methods.filter { it.name == "getTasks" }.maxBy { it.parameterCount } }

    /** I task nascosti: senza Cornice nessuno li mostrerebbe più. */
    private val hidden: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    override fun destroy() {
        hidden.forEach { runCatching { close(it) } }
        exitProcess(0)
    }

    override fun tasks(): Array<String> = shielded {
        val list = running()
        val described = list.mapNotNull { describe(it)?.line() }
        // Un Android con altri nomi per i campi: nessun task leggibile non vuol dire nessuna finestra.
        check(list.isEmpty() || described.isNotEmpty()) { "Nessun task leggibile su ${list.size}" }
        described.toTypedArray()
    }

    private fun running(): List<Any> {
        // La firma cambia tra le versioni di Android: il primo intero è quanti, gli altri il display (-1, tutti).
        var ints = 0
        val args = getTasks.parameterTypes.map<Class<*>, Any?> {
            when (it) {
                Int::class.javaPrimitiveType -> if (ints++ == 0) 100 else -1
                Boolean::class.javaPrimitiveType -> false
                else -> null
            }
        }
        return (getTasks.invoke(tasksService, *args.toTypedArray()) as List<*>).filterNotNull()
    }

    /**
     * Un errore torna a Cornice come IllegalStateException, che il binder sa portare: un elenco vuoto
     * vorrebbe dire "tutte le finestre chiuse".
     */
    private inline fun <T> shielded(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw IllegalStateException(e.toString())
    }

    private fun describe(info: Any): ShellTask? {
        fun field(name: String): Any? = runCatching { find(info.javaClass, name).get(info) }.getOrNull()
        val component = (field("baseIntent") as? Intent)?.component
            ?: field("baseActivity") as? ComponentName
            ?: field("topActivity") as? ComponentName
            ?: return null
        val window = field("configuration")?.let { config -> runCatching { find(config.javaClass, "windowConfiguration").get(config) }.getOrNull() }
        val mode = window?.let { runCatching { it.javaClass.getMethod("getWindowingMode").invoke(it) as Int }.getOrNull() } ?: 0
        val bounds = window?.let { runCatching { it.javaClass.getMethod("getBounds").invoke(it) as Rect }.getOrNull() } ?: Rect()
        return ShellTask(
            id = field("taskId") as? Int ?: return null,
            mode = mode,
            visible = field("isVisible") as? Boolean ?: true,
            bounds = Tile(bounds.left, bounds.top, bounds.right, bounds.bottom),
            component = component.flattenToString(),
            active = field("lastActiveTime") as? Long ?: 0,
            locked = field("resizeMode") as? Int == RESIZE_MODE_UNRESIZEABLE,
        )
    }

    private fun find(type: Class<*>, name: String): Field = fields.getOrPut(type to name) { search(type, name) }

    private fun search(type: Class<*>, name: String): Field {
        var current: Class<*>? = type
        while (current != null) {
            current.declaredFields.find { it.name == name }?.let { return it.apply { isAccessible = true } }
            current = current.superclass
        }
        throw NoSuchFieldException(name)
    }

    override fun resize(taskId: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean = shielded {
        if (right <= left || bottom <= top) return false
        val resize = api.getMethod("resizeTask", Int::class.javaPrimitiveType, Rect::class.java, Int::class.javaPrimitiveType)
        resize.invoke(tasksService, taskId, Rect(left, top, right, bottom), RESIZE_MODE_PRESERVE_WINDOW) as? Boolean ?: true
    }

    /** Come `am task resizeable`: bloccata non si trascina dai bordi, ma [resize] funziona lo stesso. */
    override fun setResizeable(taskId: Int, on: Boolean) = shielded<Unit> {
        val int = Int::class.javaPrimitiveType
        api.getMethod("setTaskResizeable", int, int).invoke(tasksService, taskId, if (on) RESIZE_MODE_RESIZEABLE else RESIZE_MODE_UNRESIZEABLE)
    }

    /**
     * Una transazione sola, come fa l'interfaccia di sistema: le finestre cambiano tutte nello stesso istante e i
     * processi restano vivi. Un task nascosto non torna visibile da solo, neanche se l'utente apre la sua app.
     */
    override fun setHidden(show: IntArray, hide: IntArray) = shielded<Unit> {
        val transaction = Class.forName("android.window.WindowContainerTransaction")
        val token = Class.forName("android.window.WindowContainerToken")
        val organizer = Class.forName("android.window.WindowOrganizer")
        val setHidden = transaction.getMethod("setHidden", token, Boolean::class.javaPrimitiveType)
        val changes = transaction.getConstructor().newInstance()
        for (task in running()) {
            val id = find(task.javaClass, "taskId").getInt(task)
            if (id in show || id in hide) setHidden.invoke(changes, find(task.javaClass, "token").get(task), id in hide)
        }
        organizer.getMethod("applyTransaction", transaction).invoke(organizer.getConstructor().newInstance(), changes)
        hidden -= show.toSet()
        hidden += hide.toSet()
    }

    override fun close(taskId: Int): Boolean = shielded {
        api.getMethod("removeTask", Int::class.javaPrimitiveType).invoke(tasksService, taskId) as? Boolean ?: false
    }
}
