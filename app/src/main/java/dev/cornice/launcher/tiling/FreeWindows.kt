package dev.cornice.launcher.tiling

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.config.FrameStyle
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.ui.EdgeWidth
import dev.cornice.launcher.ui.RailWidth

/** Le due voci nascoste di ActivityOptions: senza, Android può ignorare il riquadro e aprire a tutto schermo. */
private const val KEY_WINDOWING_MODE = "android.activity.windowingMode"
private const val WINDOWING_MODE_FREEFORM = 5
private const val EXTRA_RAISED = "dev.cornice.launcher.raised"
/** One UI disegna attorno a ogni finestra un bordo, fuori dai limiti che le si danno: sopra c'è anche la barretta. */
private val Border = 6.dp
private val Handle = 13.dp
/** Lo spazio minimo tra la cornice e le finestre, se la barra di stato non ne impone di più. */
private val Margin = 8.dp
/** Barretta o barra con i tasti: si sceglie dal menu delle finestre di One UI. Cornice non la può leggere. */
private const val CAPTION_TYPE = "freeform_caption_type"

object FreeWindows {
    fun supported(context: Context) =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) ||
            Settings.Global.getInt(context.contentResolver, "enable_freeform_support", 0) == 1

    /** Avvisa quando cambia la barra delle finestre: da questa dipende quanto possono salire. */
    fun watchCaption(context: Context, observer: ContentObserver) =
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(CAPTION_TYPE), false, observer)

    /**
     * L'area dei riquadri dentro la cornice: la barra a sinistra resta scoperta, con i pallini da toccare. Se è nascosta
     * il suo posto va alle finestre, ma solo se può tornare sopra di loro: serve il permesso. Le finestre
     * non salgono sopra la barra di stato: lo spazio che resta lì si lascia uguale su tutti i lati e tra le finestre.
     */
    fun frame(activity: Activity): Frame {
        val metrics = activity.windowManager.maximumWindowMetrics
        // Come la cornice: con i gesti la navigazione non si tocca e il bordo in basso è come gli altri.
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.tappableElement())
        val status = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
        val bounds = metrics.bounds
        val rail = OptionsStore.options.value.frame == FrameStyle.Full || !OverlayWindow.allowed(activity)
        return with(Density(activity)) {
            val edge = EdgeWidth.roundToPx()
            val margin = maxOf(status.top - edge, Margin.roundToPx())
            val border = Border.roundToPx()
            val handle = Handle.roundToPx()
            val area = Tile(
                left = bounds.left + (if (rail) RailWidth.roundToPx() else edge) + margin + border,
                top = bounds.top + edge + margin + handle,
                right = bounds.right - edge - margin - border,
                bottom = bounds.bottom - maxOf(edge, bars.bottom) - margin - border,
            )
            Frame(area, margin + 2 * border, margin + border + handle)
        }
    }

    fun options(tile: Tile): Bundle = ActivityOptions.makeBasic()
        .setLaunchBounds(Rect(tile.left, tile.top, tile.right, tile.bottom)).toBundle()
        .apply { putInt(KEY_WINDOWING_MODE, WINDOWING_MODE_FREEFORM) }

    /** Se la Home è tornata davanti da sola: il tasto Home invece chiude i pannelli. */
    fun isRaise(intent: Intent) = intent.getBooleanExtra(EXTRA_RAISED, false)

    /** Porta Cornice davanti a tutte le finestre. */
    fun raiseHome(activity: Activity) = activity.startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(activity.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_RAISED, true),
    )
}
