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
import kotlin.math.ceil
import kotlin.math.hypot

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

/** Il suo nome nel file di configurazione, al posto del fornitore. */
const val TIMER_PROVIDER = "cornice:timer"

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

    /** Il primo posto libero, riga per riga dall'angolo in alto a sinistra. */
    fun firstFree(cols: Int, rows: Int, taken: List<Cells>): Cells? {
        for (row in 0..this.rows - rows) for (col in 0..columns - cols) {
            val spot = Cells(col, row, cols, rows)
            if (taken.none(spot::overlaps)) return spot
        }
        return null
    }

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

    companion object {
        const val TARGET = 88f
        const val GAP = 12f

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
    fun load(): List<PlacedWidget> =
        prefs.getString("items", null).orEmpty().split(';').mapNotNull { item ->
            val (id, where) = item.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            PlacedWidget(id.toIntOrNull() ?: return@mapNotNull null, parseCells(where))
        }

    fun save(widgets: List<PlacedWidget>) =
        prefs.edit { putString("items", widgets.joinToString(";") { "${it.id}:${it.cells?.let(::formatCells) ?: "-"}" }) }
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

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (longPressed) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                postDelayed(trigger, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(event.x - downX, event.y - downY) > slop) removeCallbacks(trigger)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(trigger)
        }
        return false
    }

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
