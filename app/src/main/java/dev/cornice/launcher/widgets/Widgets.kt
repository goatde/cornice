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
import kotlin.math.hypot

/**
 * Le tre misure che si possono scegliere, come proporzione della misura prevista dal widget:
 * così un widget largo e basso resta largo e basso, invece di essere tirato in un rettangolo fisso.
 */
enum class WidgetSize(val scale: Float, val label: String) {
    SMALL(0.8f, "Piccolo"),
    MEDIUM(1f, "Medio"),
    LARGE(1.35f, "Grande"),
}

/** Una cella della griglia di un launcher, in dp, per i widget che chiedono un numero di celle. */
private const val CELL = 96f
private const val GAP = 16f

/** La misura in dp con cui il widget è pensato: le celle che chiede, altrimenti il minimo. */
fun AppWidgetProviderInfo.naturalSize(density: Float): SizeF {
    fun cells(n: Int) = n * CELL + (n - 1) * GAP
    val width = if (targetCellWidth > 0) cells(targetCellWidth) else minWidth / density
    val height = if (targetCellHeight > 0) cells(targetCellHeight) else minHeight / density
    return SizeF(width.coerceAtLeast(CELL), height.coerceAtLeast(CELL / 2))
}

/** La misura in dp per la scelta fatta, solo lungo i lati che il widget lascia cambiare. */
fun AppWidgetProviderInfo.sizeFor(size: WidgetSize, density: Float): SizeF {
    val natural = naturalSize(density)
    fun side(base: Float, resizable: Boolean, min: Int, max: Int): Float {
        if (!resizable) return base
        val low = (if (min > 0) min / density else base * 0.5f).coerceAtLeast(40f)
        val high = if (max > 0) max / density else base * 2f
        return (base * size.scale).coerceIn(low, maxOf(low, high).coerceAtMost(760f))
    }
    return SizeF(
        side(natural.width, resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0, minResizeWidth, maxResizeWidth),
        side(natural.height, resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0, minResizeHeight, maxResizeHeight),
    )
}

@Immutable
data class PlacedWidget(val id: Int, val size: WidgetSize)

/** I widget nella Home, in ordine, con la misura scelta. */
class WidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun load(): List<PlacedWidget> =
        prefs.getString("items", null).orEmpty().split(';').mapNotNull { item ->
            val (id, size) = item.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            PlacedWidget(id.toIntOrNull() ?: return@mapNotNull null, WidgetSize.entries.find { it.name == size } ?: WidgetSize.MEDIUM)
        }

    fun save(widgets: List<PlacedWidget>) =
        prefs.edit { putString("items", widgets.joinToString(";") { "${it.id}:${it.size.name}" }) }
}

const val HOST_ID = 1024

/** Crea viste che riconoscono la pressione lunga anche sopra i pulsanti del widget. */
class CorniceWidgetHost(context: Context) : AppWidgetHost(context, HOST_ID) {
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
