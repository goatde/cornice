package dev.cornice.launcher.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import kotlin.math.hypot

/** Le tre misure che si possono scegliere, in dp. Mai sotto il minimo dichiarato dal widget. */
enum class WidgetSize(val width: Int, val height: Int, val label: String) {
    SMALL(300, 200, "Piccolo"),
    MEDIUM(360, 320, "Medio"),
    LARGE(420, 460, "Grande"),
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
