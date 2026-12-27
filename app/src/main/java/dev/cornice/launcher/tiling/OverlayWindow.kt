package dev.cornice.launcher.tiling

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.cornice.launcher.R

private const val PASS_THROUGH = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

/**
 * Una finestra a tutto schermo sopra le altre app: su One UI le finestre libere coprono sempre la Home.
 * Esiste solo mentre mostra qualcosa, e vive al massimo quanto la Home è visibile.
 */
class OverlayWindow(
    private val activity: ComponentActivity,
    private val onBack: () -> Unit,
    /** Il gesto Home, le recenti, ma anche lo schermo che si spegne. */
    private val onLeaving: () -> Unit = onBack,
    /** Le barre di Android da nascondere. */
    private val hide: Int = WindowInsets.Type.statusBars(),
    private val onTouch: () -> Unit = {},
    private val content: @Composable () -> Unit,
) {
    private val manager = activity.getSystemService(WindowManager::class.java)
    private var root: Root? = null
    var shown by mutableStateOf(false)
        private set
    /** Ha avuto il focus almeno una volta: se no, probabilmente l'app davanti la nasconde. */
    var seen = false
        private set

    /** Falso se Android non la lascia aprire: il permesso può sparire in ogni momento. */
    fun show(): Boolean {
        root?.let {
            setFlags(it, 0)
            return true
        }
        val view = Root(activity)
        try {
            manager.addView(view, view.params)
        } catch (_: WindowManager.BadTokenException) {
            return false
        } catch (_: SecurityException) {
            return false
        }
        root = view
        shown = true
        view.windowInsetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(hide)
        }
        return true
    }

    /** Mentre il pannello rientra, i tocchi vanno già a quello che c'è sotto. */
    fun letThrough() {
        root?.let { setFlags(it, PASS_THROUGH) }
    }

    fun remove() {
        val view = root ?: return
        root = null
        shown = false
        seen = false
        view.compose.disposeComposition()
        manager.removeViewImmediate(view)
    }

    fun keepScreenOn(on: Boolean) {
        root?.keepScreenOn = on
    }

    private fun setFlags(view: Root, pass: Int) {
        val flags = view.params.flags and PASS_THROUGH.inv() or pass
        if (flags == view.params.flags) return
        view.params.flags = flags
        manager.updateViewLayout(view, view.params)
    }

    private inner class Root(context: Context) : FrameLayout(context) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = context.getString(R.string.window_over_apps)
            // Gli stessi bordi della finestra della Home, così i pannelli combaciano con la cornice.
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        val compose = ComposeView(context).apply { setContent(content) }
        // Android 16 manda "indietro" qui, Android 14 come tasto.
        private val back = OnBackInvokedCallback { onBack() }
        // Gesto Home o recenti: passando dalla cronologia la Home a volte non riceve nulla.
        private val leaving = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onLeaving()
        }

        init {
            setViewTreeLifecycleOwner(activity)
            setViewTreeViewModelStoreOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            addView(compose)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            @Suppress("DEPRECATION") // Deprecato per chi lo manda, non per chi lo riceve.
            val filter = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            context.registerReceiver(leaving, filter, Context.RECEIVER_NOT_EXPORTED)
            findOnBackInvokedDispatcher()
                ?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        }

        override fun onDetachedFromWindow() {
            context.unregisterReceiver(leaving)
            findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(back)
            super.onDetachedFromWindow()
        }

        override fun onWindowFocusChanged(hasFocus: Boolean) {
            super.onWindowFocusChanged(hasFocus)
            if (hasFocus) seen = true
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            onTouch()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (super.dispatchKeyEvent(event)) return true
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack()
            return true
        }
    }

    companion object {
        fun allowed(context: Context) = Settings.canDrawOverlays(context)

        fun askPermission(context: Context) =
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
    }
}
