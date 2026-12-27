package dev.cornice.launcher.tiling

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.Density
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.cornice.launcher.R
import dev.cornice.launcher.ui.HandleHeight
import dev.cornice.launcher.ui.HandleWidth

/**
 * La linguetta della barra nascosta, in una finestra piccola sopra le app. Nella Home non basta: One UI prende i
 * tocchi per ridimensionare anche fuori dalle finestre, fino al bordo dello schermo.
 */
class HandleWindow(private val activity: ComponentActivity, private val content: @Composable () -> Unit) {
    private val manager = activity.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null

    fun show(show: Boolean) {
        if (show == (view != null)) return
        view?.let {
            view = null
            it.disposeComposition()
            manager.removeViewImmediate(it)
            return
        }
        val density = Density(activity)
        val params = with(density) {
            WindowManager.LayoutParams(
                HandleWidth.roundToPx(),
                HandleHeight.roundToPx(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // Prende solo i tocchi sulla linguetta: tastiera e resto dello schermo sono dell'app.
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            )
        }.apply {
            gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
            title = activity.getString(R.string.show_rail)
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val handle = ComposeView(activity).apply {
            setViewTreeLifecycleOwner(activity)
            setViewTreeViewModelStoreOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            setContent(content)
        }
        try {
            manager.addView(handle, params)
            view = handle
        } catch (_: WindowManager.BadTokenException) {
            // Permesso tolto nel frattempo: resta il gesto nella Home.
        } catch (_: SecurityException) {
        }
    }
}
