package dev.cornice.launcher.tiling

/** La modalità finestra libera di Android, come la riporta la shell. */
const val FREEFORM = 5
/** Di quanto può sbagliare una finestra prima che Cornice la rimetta a posto. */
private const val SLACK = 2
/** Una finestra sparita così presto dopo che Cornice l'ha nascosta la stava già chiudendo l'utente. */
private const val CLOSING_MS = 4_000L
/** Quanto ci mette un'app appena nascosta a fermarsi. */
private const val HIDING_MS = 1_500L

/** L'area dei riquadri dentro la cornice, con lo spazio tra due finestre affiancate e tra due una sull'altra. */
data class Frame(val area: Tile, val gap: Int, val rowGap: Int = gap) {
    /** I posti fissi di quando Cornice non può spostare le finestre aperte. */
    val fixed: List<Tile> get() = tiles(area, gap, rowGap)
    fun arrange(count: Int) = arrange(area, gap, count, rowGap)
    /** La stessa area, che non sale sopra [top]: la barra delle finestre è più alta, e lo è anche per quelle sotto. */
    fun below(top: Int) = if (top <= area.top || top >= area.bottom) this else copy(area = area.copy(top = top), rowGap = rowGap + top - area.top)
}

/**
 * I riquadri per il numero di app: tutta l'area, due metà, la metà sinistra e due quarti a destra, quattro quarti.
 * La quarta va sotto la prima, così le altre due non si muovono.
 */
fun arrange(area: Tile, gap: Int, count: Int, rowGap: Int = gap): List<Tile> = when (count) {
    0 -> emptyList()
    1 -> listOf(area)
    2 -> {
        val left = area.copy(right = (area.left + area.right - gap) / 2)
        listOf(left, area.copy(left = left.right + gap))
    }
    3 -> tiles(area, gap, rowGap)
    else -> {
        val (left, top, bottom) = tiles(area, gap, rowGap)
        listOf(left.copy(bottom = top.bottom), top, bottom, left.copy(top = bottom.top))
    }
}

/** Un task come lo vede la shell. Viaggia come riga di testo tra il servizio di Shizuku e Cornice. */
data class ShellTask(
    val id: Int,
    val mode: Int,
    val visible: Boolean,
    val bounds: Tile,
    val component: String,
    /** L'ultima volta che è stato davanti, sull'orologio di Android. */
    val active: Long = 0,
    /** Non si trascina dai bordi: di solito l'ha bloccata Cornice, e il blocco resta anche se Cornice si riavvia. */
    val locked: Boolean = false,
) {
    val packageName: String get() = component.substringBefore('/')
    val free: Boolean get() = mode == FREEFORM

    fun line() = "$id|$mode|${if (visible) 1 else 0}|${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}|$active|${if (locked) 1 else 0}|$component"

    companion object {
        /** Null se la riga non torna: meglio un task in meno che uno sbagliato. */
        fun parse(line: String): ShellTask? {
            val parts = line.split('|', limit = 7)
            if (parts.size != 7) return null
            val edges = parts[3].split(',').mapNotNull(String::toIntOrNull)
            if (edges.size != 4 || '/' !in parts[6]) return null
            return ShellTask(
                id = parts[0].toIntOrNull() ?: return null,
                mode = parts[1].toIntOrNull() ?: return null,
                visible = parts[2] == "1",
                bounds = Tile(edges[0], edges[1], edges[2], edges[3]),
                component = parts[6],
                active = parts[4].toLongOrNull() ?: return null,
                locked = parts[5] == "1",
            )
        }
    }
}

fun Tile.fits(other: Tile) = kotlin.math.abs(left - other.left) <= SLACK && kotlin.math.abs(top - other.top) <= SLACK &&
    kotlin.math.abs(right - other.right) <= SLACK && kotlin.math.abs(bottom - other.bottom) <= SLACK

/**
 * Il task di un'app (la chiave è il componente dell'elenco): stesso componente prima, poi stesso pacchetto;
 * meglio se è una finestra libera, e il più recente. Mai uno già legato a un'altra app.
 */
fun taskFor(key: String, tasks: List<ShellTask>, taken: Collection<Int>): ShellTask? {
    val packageName = key.substringBefore('/')
    return tasks.filter { it.packageName == packageName && it.id !in taken }
        .maxWithOrNull(compareBy<ShellTask>({ it.component == key }, { it.free }, { it.id }))
}

/** Le app dei workspace legate ai loro task, e quelle che non hanno più una finestra: le ha chiuse l'utente. */
data class Links(val bound: Map<String, Int>, val closed: Set<String>)

/** Tiene i legami che hanno ancora un task e prova a legare le app che non ne hanno. */
fun link(apps: List<String>, bound: Map<String, Int>, tasks: List<ShellTask>): Links {
    val alive = tasks.mapTo(HashSet()) { it.id }
    val links = bound.filter { (key, id) -> key in apps && id in alive }.toMutableMap()
    val closed = mutableSetOf<String>()
    for (key in apps) {
        if (key in links) continue
        val task = taskFor(key, tasks, links.values)
        if (task != null) links[key] = task.id else closed += key
    }
    return Links(links, closed)
}

/**
 * Le finestre che Cornice aveva nei riquadri prima di riavviarsi, con la loro app: libere, in vista e ancora bloccate.
 * Quelle aperte a mano non sono bloccate, e restano dell'utente. In ordine di riquadro: ognuna va in quello più vicino.
 */
fun orphans(tasks: List<ShellTask>, installed: Collection<String>, frame: Frame): List<Pair<String, Int>> {
    val found = LinkedHashMap<String, ShellTask>()
    for (task in tasks.filter { it.free && it.visible && it.locked }.sortedByDescending { it.active }) {
        val key = installed.find { it == task.component } ?: installed.find { it.substringBefore('/') == task.packageName } ?: continue
        if (found.size < TILES) found.putIfAbsent(key, task)
    }
    return frame.arrange(found.size).map { tile ->
        val (key, task) = found.minBy { (_, task) -> tile.distance(task.bounds) }
        found -= key
        key to task.id
    }
}

/** Tra i centri, raddoppiata per restare negli interi. */
private fun Tile.distance(other: Tile) = kotlin.math.abs(left + right - other.left - other.right) + kotlin.math.abs(top + bottom - other.top - other.bottom)

/**
 * Le app che l'utente ha chiuso: avevano un task e non c'è più. Quelle in [hidden] no: se spariscono le ha chiuse
 * Android per la memoria, e tornano con il loro workspace.
 */
fun closedByUser(bound: Map<String, Int>, hidden: Set<Int>, tasks: List<ShellTask>): Set<String> {
    val alive = tasks.mapTo(HashSet()) { it.id }
    return bound.filterValues { it !in alive && it !in hidden }.keys
}

/** Le finestre libere da spostare perché non stanno nel loro riquadro: [order] e [tiles] vanno di pari passo. */
fun moves(order: List<String>, tiles: List<Tile>, bound: Map<String, Int>, tasks: List<ShellTask>): List<Pair<Int, Tile>> =
    order.zip(tiles).mapNotNull { (key, tile) ->
        val task = bound[key]?.let { id -> tasks.find { it.id == id } }
        task?.takeIf { it.free && !it.bounds.fits(tile) }?.let { it.id to tile }
    }

/**
 * Le finestre che l'utente ha spostato o ridimensionato, spesso per sbaglio tirando giù le notifiche. Solo quelle
 * ferme da una lettura all'altra ([seen]), per non litigare con il dito, e mai quelle rimaste dove Android le ha
 * volute l'ultima volta che Cornice le ha messe in quello stesso riquadro ([resting], riquadro e posto vero).
 */
fun strayed(wrong: List<Pair<Int, Tile>>, tasks: List<ShellTask>, seen: Map<Int, Tile>, resting: Map<Int, Pair<Tile, Tile>>) =
    wrong.filter { (id, tile) ->
        val task = tasks.find { it.id == id }
        task != null && task.visible && seen[id] == task.bounds && resting[id] != tile to task.bounds
    }

/**
 * I task da togliere di mezzo lasciando un workspace: quelli legati alle app [keys] e, per quelle senza legame, la finestra
 * libera della stessa app. Mai una finestra a tutto schermo che Cornice non ha legato: può averla aperta l'utente.
 */
fun windowsOf(keys: Collection<String>, bound: Map<String, Int>, tasks: List<ShellTask>): List<Int> {
    val alive = tasks.mapTo(HashSet()) { it.id }
    val ids = keys.mapNotNullTo(mutableListOf()) { key -> bound[key]?.takeIf { it in alive } }
    for (key in keys) {
        if (key in bound && bound[key] in alive) continue
        taskFor(key, tasks.filter { it.free }, ids)?.let { ids += it.id }
    }
    return ids
}

/**
 * Un task nascosto da Cornice. Se l'utente apre la sua app da una notifica o dalla cronologia resta invisibile:
 * [opened] se ne accorge, perché il task torna davanti o smette di essere una finestra libera.
 */
class HiddenTask(private val since: Long) {
    private var active: Long? = null

    /** Il task è sparito: vero se lo stava chiudendo l'utente mentre Cornice lo nascondeva. */
    fun wasClosing(now: Long) = now - since < CLOSING_MS

    fun opened(task: ShellTask, now: Long): Boolean {
        if (!task.free) return true
        // Appena nascosto si sta ancora fermando, e anche questo conta come attività.
        if (now - since < HIDING_MS) return false
        val before = active
        active = task.active
        return before != null && task.active > before
    }
}

/**
 * Lo scarto che One UI aggiunge quando ridimensiona una finestra già aperta (sul tablet 22 px in basso, ma non
 * negli avvii): si toglie dai ridimensionamenti successivi. Zero finché non lo si è visto.
 */
data class Shift(val dx: Int = 0, val dy: Int = 0) {
    /** Il riquadro da chiedere perché la finestra finisca in [tile]. */
    fun ask(tile: Tile) = Tile(tile.left - dx, tile.top - dy, tile.right - dx, tile.bottom - dy)

    /**
     * Lo scarto da usare dopo un ridimensionamento: si era chiesto [asked] per avere [wanted], la finestra stava in
     * [before] ed è finita in [actual]. Si impara solo uno spostamento puro, piccolo rispetto al riquadro; se la
     * finestra ha cambiato misura per conto suo (un minimo dell'app, un bordo), resta quello di prima. Se non si è
     * mossa affatto, uno scarto non serve: Android la tiene lì (in emulatore la barra di stato) e chiedere più in là
     * non cambierebbe niente, quindi si torna a zero.
     */
    fun learn(asked: Tile, wanted: Tile, before: Tile, actual: Tile): Shift {
        if (actual.fits(wanted)) return this
        if (actual == before) return Shift()
        val dx = actual.left - asked.left
        val dy = actual.top - asked.top
        val moved = kotlin.math.abs(actual.right - asked.right - dx) <= SLACK && kotlin.math.abs(actual.bottom - asked.bottom - dy) <= SLACK
        val small = kotlin.math.abs(dx) * 4 < wanted.right - wanted.left && kotlin.math.abs(dy) * 4 < wanted.bottom - wanted.top
        return if (moved && small) Shift(dx, dy) else this
    }
}

/**
 * Dopo un ridimensionamento che non ha mosso la finestra: se Android la tiene intera ma più in basso del riquadro,
 * nessuno scarto la fa salire, e quell'altezza è il limite per tutti i riquadri. Null se non è così.
 * La barra di una finestra è bassa: se manca molto di più, la finestra non è trattenuta, è il tablet che è in ritardo.
 */
fun floorOf(wanted: Tile, before: Tile, actual: Tile): Int? = actual.top.takeIf {
    actual == before && !actual.fits(wanted) && actual.top > wanted.top &&
        (actual.top - wanted.top) * 4 < wanted.bottom - wanted.top &&
        kotlin.math.abs((actual.bottom - actual.top) - (wanted.bottom - wanted.top)) <= SLACK
}
