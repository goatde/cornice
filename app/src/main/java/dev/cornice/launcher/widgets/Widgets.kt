package dev.cornice.launcher.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.util.SizeF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import dev.cornice.launcher.config.SavedWidget
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Una cella della griglia di un launcher classico, per i widget che chiedono un numero di celle. */
private const val CELL = 96f
private const val CELL_GAP = 16f

/** La misura in dp con cui il widget è pensato: le celle che chiede, altrimenti il minimo. */
fun AppWidgetProviderInfo.naturalSize(density: Float): SizeF {
    fun cells(n: Int) = n * CELL + (n - 1) * CELL_GAP
    val width = if (targetCellWidth > 0) cells(targetCellWidth) else minWidth / density
    val height = if (targetCellHeight > 0) cells(targetCellHeight) else minHeight / density
    return SizeF(width.coerceAtLeast(CELL), height.coerceAtLeast(CELL / 2))
}

/** Un rettangolo di celle della griglia della Home. */
@Immutable
data class Cells(val col: Int, val row: Int, val cols: Int, val rows: Int) {
    val right get() = col + cols
    val bottom get() = row + rows

    fun overlaps(other: Cells) =
        col < other.right && other.col < right && row < other.bottom && other.row < bottom
}

/** [cells] è null per un widget appena aggiunto: il primo posto libero lo decide la Home. */
@Immutable
data class PlacedWidget(val id: Int, val cells: Cells?)

/**
 * Il timer di studio tra i widget del pannello. Lo disegna Cornice, quindi non passa dall'host di
 * Android: al posto dell'id che questo assegna ne ha uno fisso.
 */
const val TIMER_WIDGET = Int.MIN_VALUE

/**
 * Cosa sta suonando, disegnato anche questo da Cornice. Se ne possono mettere più copie: questo è
 * l'id della prima e il nome del tipo, le altre prendono i successivi. Android assegna solo id positivi.
 */
const val MEDIA_WIDGET = Int.MIN_VALUE + 1
private val MEDIA_IDS = MEDIA_WIDGET..MEDIA_WIDGET + 999

/** I tipi di widget di Cornice e il loro nome nel file di configurazione, al posto del fornitore. */
val BUILT_IN = mapOf(TIMER_WIDGET to "cornice:timer", MEDIA_WIDGET to "cornice:media")

/** Il tipo a cui appartiene un id, null se il widget è di un'app. */
fun builtInKind(id: Int): Int? = when (id) {
    TIMER_WIDGET -> TIMER_WIDGET
    in MEDIA_IDS -> MEDIA_WIDGET
    else -> null
}

/** Un id per una nuova copia, null se non ce ne stanno altre: il timer è uno solo. */
fun freeBuiltInId(kind: Int, taken: Collection<Int>): Int? = when (kind) {
    TIMER_WIDGET -> TIMER_WIDGET.takeIf { it !in taken }
    MEDIA_WIDGET -> MEDIA_IDS.firstOrNull { it !in taken }
    else -> null
}

fun PlacedWidget.isBuiltIn() = builtInKind(id) != null

fun PlacedWidget.isMedia() = builtInKind(id) == MEDIA_WIDGET

/**
 * La griglia invisibile su cui stanno i widget: celle di circa [TARGET] dp che riempiono l'area,
 * con [GAP] dp tra l'una e l'altra.
 */
@Immutable
data class WidgetGrid(val columns: Int, val rows: Int, val cellWidth: Float, val cellHeight: Float) {

    /** La misura in dp di un widget che occupa [cols] per [rows] celle. */
    fun size(cols: Int, rows: Int) = SizeF(cols * cellWidth + (cols - 1) * GAP, rows * cellHeight + (rows - 1) * GAP)

    /** Le celle che servono per contenere [dp] dp lungo un lato. */
    fun spanFor(dp: Float, cell: Float) = ceil((dp + GAP) / (cell + GAP)).toInt().coerceAtLeast(1)

    /** Dentro la griglia, anche dopo una rotazione che l'ha resa più piccola. */
    fun clamp(cells: Cells): Cells {
        val cols = cells.cols.coerceIn(1, columns)
        val rows = cells.rows.coerceIn(1, this.rows)
        return Cells(cells.col.coerceIn(0, columns - cols), cells.row.coerceIn(0, this.rows - rows), cols, rows)
    }

    fun fits(cells: Cells) = cells.col >= 0 && cells.row >= 0 && cells.right <= columns && cells.bottom <= rows

    /** Le celle coperte da un rettangolo in dp, null se sta tutto fuori dalla griglia. */
    fun covered(left: Float, top: Float, right: Float, bottom: Float): Cells? {
        // La cella i va da i * passo a i * passo + lato: lo spazio tra due celle non conta.
        fun first(from: Float, cell: Float) = floor((from + SLACK - cell) / (cell + GAP)).toInt() + 1
        fun last(to: Float, cell: Float) = ceil((to - SLACK) / (cell + GAP)).toInt() - 1
        val cols = first(left, cellWidth).coerceAtLeast(0)..last(right, cellWidth).coerceAtMost(columns - 1)
        val rows = first(top, cellHeight).coerceAtLeast(0)..last(bottom, cellHeight).coerceAtMost(this.rows - 1)
        if (cols.isEmpty() || rows.isEmpty()) return null
        return Cells(cols.first, rows.first, cols.count(), rows.count())
    }

    /** Il primo posto libero, riga per riga dall'angolo in alto a sinistra. */
    fun firstFree(cols: Int, rows: Int, taken: List<Cells>): Cells? {
        for (row in 0..this.rows - rows) for (col in 0..columns - cols) {
            val spot = Cells(col, row, cols, rows)
            if (taken.none(spot::overlaps)) return spot
        }
        return null
    }

    /**
     * Dove mostrare i widget su questo schermo. Il posto salvato può essere stato scelto con un altro verso o su un
     * altro tablet: chi finirebbe sotto un pannello o sopra un altro widget va nel posto libero più vicino, più
     * piccolo se serve, fino a [smallest] (colonne e righe). I posti salvati non cambiano: tornando allo schermo di
     * prima ognuno riprende il suo.
     */
    fun arrange(saved: Map<Int, Cells>, blocked: List<Cells>, smallest: (Int) -> Pair<Int, Int>): Map<Int, Cells> {
        val shown = mutableMapOf<Int, Cells>()
        fun free(cells: Cells) = (blocked + shown.values).none(cells::overlaps)
        // Prima chi può restare dov'è: gli altri si adattano a loro.
        val (inside, outside) = saved.entries.partition { fits(it.value) }
        val displaced = (inside + outside).filter { (id, cells) ->
            val wanted = clamp(cells)
            if (free(wanted)) shown[id] = wanted
            id !in shown
        }
        displaced.forEach { (id, cells) ->
            val wanted = clamp(cells)
            val (minCols, minRows) = smallest(id)
            val sizes = (wanted.cols downTo minCols.coerceIn(1, wanted.cols)).flatMap { cols ->
                (wanted.rows downTo minRows.coerceIn(1, wanted.rows)).map { rows -> cols to rows }
            }.sortedByDescending { (cols, rows) -> cols * rows }
            // Senza posto neanche da piccolo resta dov'era: coperto, ma non perso.
            shown[id] = sizes.firstNotNullOfOrNull { (cols, rows) -> nearest(wanted, cols, rows, ::free) } ?: wanted
        }
        return shown
    }

    /** Il posto libero di [cols] per [rows] celle con il centro più vicino a quello di [wanted]. */
    private fun nearest(wanted: Cells, cols: Int, rows: Int, free: (Cells) -> Boolean): Cells? =
        (0..this.rows - rows).flatMap { row -> (0..columns - cols).map { col -> Cells(col, row, cols, rows) } }
            .filter(free)
            .minByOrNull { hypot((it.col + it.right - wanted.col - wanted.right).toFloat(), (it.row + it.bottom - wanted.row - wanted.bottom).toFloat()) }

    /** I limiti di un widget in celle, dai minimi e massimi che dichiara. */
    fun limits(info: AppWidgetProviderInfo, density: Float): SpanLimits {
        val natural = info.naturalSize(density)
        val defaultCols = spanFor(natural.width, cellWidth).coerceAtMost(columns)
        val defaultRows = spanFor(natural.height, cellHeight).coerceAtMost(rows)
        fun side(resizable: Boolean, default: Int, min: Int, max: Int, cell: Float, total: Int): IntRange {
            if (!resizable) return default..default
            val low = if (min > 0) spanFor(min / density, cell) else 1
            val high = if (max > 0) spanFor(max / density, cell) else total
            return low.coerceAtMost(total)..high.coerceIn(low.coerceAtMost(total), total)
        }
        return SpanLimits(
            defaultCols,
            defaultRows,
            side(info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0, defaultCols,
                info.minResizeWidth, info.maxResizeWidth, cellWidth, columns),
            side(info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0, defaultRows,
                info.minResizeHeight, info.maxResizeHeight, cellHeight, rows),
        )
    }

    /** Quelli del lettore di Cornice: sotto 2 celle per lato i suoi tasti non ci stanno. */
    fun mediaLimits() = SpanLimits(
        4.coerceAtMost(columns),
        2.coerceAtMost(rows),
        2.coerceAtMost(columns)..columns,
        2.coerceAtMost(rows)..rows,
    )

    companion object {
        const val TARGET = 88f
        const val GAP = 12f

        /**
         * La griglia della Home, che ha a destra una colonna di [side] dp in cui sta lo studio. Le
         * colonne a sinistra restano quelle che ci sarebbero senza, così i widget non cambiano posto.
         */
        fun beside(width: Float, height: Float, side: Float): WidgetGrid {
            val main = fit(width - side, height)
            val columns = main.columns + (side / (main.cellWidth + GAP)).roundToInt()
            return main.copy(columns = columns, cellWidth = (width - GAP * (columns - 1)) / columns)
        }

        /** Quanto un widget può sfiorare un pannello della Home prima di risultare coperto. */
        private const val SLACK = 4f

        /** La griglia che sta in un'area di [width] per [height] dp. */
        fun fit(width: Float, height: Float): WidgetGrid {
            val columns = ((width + GAP) / (TARGET + GAP)).toInt().coerceAtLeast(1)
            val rows = ((height + GAP) / (TARGET + GAP)).toInt().coerceAtLeast(1)
            return WidgetGrid(
                columns,
                rows,
                (width - GAP * (columns - 1)) / columns,
                (height - GAP * (rows - 1)) / rows,
            )
        }
    }
}

/** Quante celle può occupare un widget: la misura iniziale e gli intervalli concessi. */
data class SpanLimits(val defaultCols: Int, val defaultRows: Int, val cols: IntRange, val rows: IntRange)

/** I widget nella Home, in ordine, con le celle che occupano. */
class WidgetStore(context: Context, name: String = "widgets") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Formato "id:colonna,riga,larghezza,altezza"; quello vecchio "id:MISURA" torna da sistemare. */
    fun load(): List<PlacedWidget> = parseWidgets(prefs.getString("items", null).orEmpty())

    fun save(widgets: List<PlacedWidget>) = prefs.edit { putString("items", formatWidgets(widgets)) }

    /** I widget di un ripristino la cui app qui non c'è. */
    var absent: List<SavedWidget>
        get() = prefs.getString("absent", null)?.split('\n')?.mapNotNull(::decodeSaved).orEmpty()
        set(value) = prefs.edit { putString("absent", value.joinToString("\n", transform = ::encodeSaved)) }
}

fun formatWidgets(widgets: List<PlacedWidget>) =
    widgets.joinToString(";") { "${it.id}:${it.cells?.let(::formatCells) ?: "-"}" }

fun parseWidgets(text: String): List<PlacedWidget> = text.split(';').mapNotNull { item ->
    val (id, where) = item.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
    PlacedWidget(id.toIntOrNull() ?: return@mapNotNull null, parseCells(where))
}

fun formatCells(cells: Cells) = "${cells.col},${cells.row},${cells.cols},${cells.rows}"

fun parseCells(text: String): Cells? {
    val numbers = text.split(',').map { it.toIntOrNull() ?: return null }
    if (numbers.size != 4 || numbers[0] < 0 || numbers[1] < 0 || numbers[2] < 1 || numbers[3] < 1) return null
    return Cells(numbers[0], numbers[1], numbers[2], numbers[3])
}

/** Crea viste che riconoscono la pressione lunga anche sopra i pulsanti del widget. */
class CorniceWidgetHost(context: Context, hostId: Int) : AppWidgetHost(context, hostId) {
    override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?): AppWidgetHostView =
        WidgetView(context)
}

class WidgetView(context: Context) : AppWidgetHostView(context) {
    var onLongPress: (() -> Unit)? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var longPressed = false
    private val trigger = Runnable {
        longPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPress?.invoke()
    }

    /**
     * Il gesto si segue da qui e non si rifiuta mai: su una zona vuota nessuno lo prenderebbe, Android
     * smetterebbe di mandarlo e un tocco breve, senza la sua fine, sembrerebbe una pressione lunga.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Un gesto nuovo riparte da zero, anche se la fine di quello prima è andata al widget.
                longPressed = false
                downX = event.x
                downY = event.y
                removeCallbacks(trigger)
                postDelayed(trigger, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(event.x - downX, event.y - downY) > slop) removeCallbacks(trigger)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(trigger)
        }
        super.dispatchTouchEvent(event)
        return true
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = longPressed

    /** Dopo la pressione lunga il gesto è nostro: il widget riceve solo l'annullamento. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!longPressed) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            longPressed = false
        }
        return true
    }

    /** Un elenco che scorre dentro il widget non è una pressione lunga. */
    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (disallow) removeCallbacks(trigger)
        super.requestDisallowInterceptTouchEvent(disallow)
    }
}
