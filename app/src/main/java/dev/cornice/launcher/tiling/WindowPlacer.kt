package dev.cornice.launcher.tiling

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Dopo un ridimensionamento, per quanto e ogni quanto si guarda dove è finita la finestra. */
private const val PLACED_MS = 600L
private const val PLACED_STEP_MS = 100L
/** Quanto dura il cambio della barra delle finestre in One UI. */
private const val CAPTION_MS = 1_500L

internal suspend fun shellTasks(): List<ShellTask>? = withContext(Dispatchers.IO) { Shell.tasks() }

/**
 * Con Shizuku: mette le finestre nei riquadri e ne blocca le misure. Impara dove One UI le lascia davvero, che non è
 * sempre dove le si chiede.
 */
class WindowPlacer(private val context: Context, private val scope: CoroutineScope) {
    /** L'ultimo riquadro che Cornice ha dato a ogni finestra, e dove è finita davvero. */
    private val resting = HashMap<Int, Pair<Tile, Tile>>()
    /** I task che l'utente non può ridimensionare trascinando i bordi. */
    private val locked = HashSet<Int>()
    /** Lo scarto di One UI sui ridimensionamenti, visto in questa sessione. */
    private var shift = Shift()
    /**
     * Sopra quest'altezza Android non lascia salire le finestre, se lo si è visto: i riquadri partono da qui.
     * Non si salva: dipende dalla barra delle finestre, che si cambia in One UI.
     */
    private var floor = Int.MIN_VALUE
    /** La barra delle finestre è cambiata in One UI: il limite è un altro, e si riprova dall'alto. */
    private val captionChanges = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            Log.i(Shell.TAG, "Barra delle finestre cambiata")
            floor = Int.MIN_VALUE
            captionChanged = SystemClock.uptimeMillis()
        }
    }
    private var captionChanged = 0L

    /** One UI sta ancora cambiando la barra alle finestre: misurate ora, direbbero il limite di prima. */
    val captionChanging: Boolean get() = SystemClock.uptimeMillis() - captionChanged < CAPTION_MS

    fun start() = FreeWindows.watchCaption(context, captionChanges)
    fun stop() = context.contentResolver.unregisterContentObserver(captionChanges)

    /** L'area dove Android lascia davvero stare le finestre. */
    fun reachable(frame: Frame) = frame.below(floor)

    /** L'area della Home è cambiata: il limite si impara da capo. */
    fun forgetFloor() {
        floor = Int.MIN_VALUE
    }

    fun forget(tasks: List<ShellTask>) {
        resting.keys.retainAll(tasks.mapTo(HashSet()) { it.id })
    }

    /** Le finestre fuori posto che ha spostato l'utente, non Android. */
    fun movedByUser(wrong: List<Pair<Int, Tile>>, tasks: List<ShellTask>, seen: Map<Int, Tile>) = strayed(wrong, tasks, seen, resting)

    /**
     * Mette la finestra in [tile] e guarda dove è finita. One UI sposta le finestre ridimensionate (sul tablet
     * 22 px più in basso di quelle avviate): lo scarto visto si toglie da questo e dai ridimensionamenti dopo.
     */
    suspend fun place(id: Int, tile: Tile) {
        val before = floor
        move(id, tile)
        // Scoperto un limite nuovo, il riquadro è cambiato: la finestra non è ancora al suo posto.
        if (floor != before) resting.remove(id) else shellTasks()?.find { it.id == id }?.let { resting[id] = tile to it.bounds }
    }

    private suspend fun move(id: Int, tile: Tile) {
        repeat(2) {
            val before = shellTasks()?.find { it.id == id }?.bounds ?: return
            val asked = shift.ask(tile)
            if (!withContext(Dispatchers.IO) { Shell.resize(id, asked) }) return
            // Il nuovo posto può arrivare dopo la risposta: si aspetta che la finestra si muova.
            var actual = before
            val end = SystemClock.uptimeMillis() + PLACED_MS
            while (actual == before && SystemClock.uptimeMillis() < end) {
                delay(PLACED_STEP_MS)
                actual = shellTasks()?.find { it.id == id }?.bounds ?: return
            }
            floorOf(tile, before, actual)?.takeIf { it > floor }?.let {
                Log.i(Shell.TAG, "Le finestre non salgono sopra $it: i riquadri partono da lì")
                floor = it
            }
            val next = shift.learn(asked, tile, before, actual)
            if (next == shift) return
            Log.i(Shell.TAG, "Scarto dei ridimensionamenti: ${next.dx},${next.dy} (task $id in ${actual.left},${actual.top},${actual.right},${actual.bottom})")
            shift = next
        }
    }

    /** Blocca le misure delle finestre del workspace: tirando giù le notifiche è facile prenderne un bordo. */
    suspend fun lock(ids: Collection<Int>, tasks: List<ShellTask>) {
        locked.retainAll(tasks.mapTo(HashSet()) { it.id })
        for (id in ids - locked) {
            // Una prova sola: se Android non vuole, la finestra torna comunque a posto da sola.
            locked += id
            withContext(Dispatchers.IO) { Shell.setResizeable(id, false) }
        }
    }

    /** Fuori dal workspace una finestra è dell'utente, che la ridimensiona come vuole. */
    fun unlock(ids: Collection<Int>) {
        val free = ids.filter(locked::remove)
        if (free.isNotEmpty()) scope.launch(Dispatchers.IO) { free.forEach { Shell.setResizeable(it, true) } }
    }
}
