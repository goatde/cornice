package dev.cornice.launcher.tiling

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.ui.EdgeWidth
import dev.cornice.launcher.ui.RailWidth

/** Le due voci nascoste di ActivityOptions: senza, Android può ignorare il riquadro e aprire a tutto schermo. */
private const val KEY_WINDOWING_MODE = "android.activity.windowingMode"
private const val WINDOWING_MODE_FREEFORM = 5
private const val EXTRA_RAISED = "dev.cornice.launcher.raised"
private val Gap = 8.dp

object FreeWindows {
    fun supported(context: Context) =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) ||
            Settings.Global.getInt(context.contentResolver, "enable_freeform_support", 0) == 1

    /** L'area dei riquadri dentro la cornice: la barra a sinistra resta scoperta, con i pallini da toccare. */
    fun frame(activity: Activity): Frame {
        val metrics = activity.windowManager.maximumWindowMetrics
        // Come la cornice: con i gesti la navigazione non si tocca e il bordo in basso è come gli altri.
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.tappableElement())
        // Android tiene le finestre libere sotto la barra di stato: un riquadro che ci entra viene spinto giù.
        val status = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
        val bounds = metrics.bounds
        return with(Density(activity)) {
            val edge = EdgeWidth.roundToPx()
            val gap = Gap.roundToPx()
            val area = Tile(
                left = bounds.left + RailWidth.roundToPx() + gap,
                top = bounds.top + maxOf(edge, status.top) + gap,
                right = bounds.right - edge - gap,
                bottom = bounds.bottom - maxOf(edge, bars.bottom) - gap,
            )
            Frame(area, gap)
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
