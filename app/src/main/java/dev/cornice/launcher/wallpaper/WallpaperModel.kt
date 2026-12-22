package dev.cornice.launcher.wallpaper

import android.app.Application
import android.app.WallpaperManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.cornice.launcher.apps.AppRepository
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.ui.WallpaperState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Gli sfondi, il pannello per sceglierli e i colori che se ne ricavano. */
class WallpaperModel(private val app: Application, private val scope: CoroutineScope, private val apps: AppRepository) {
    private val repository = WallpaperRepository(app)
    private var listing: Job? = null
    private val manager = WallpaperManager.getInstance(app)
    private val onColors = WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0) refreshPalette()
    }

    var state by mutableStateOf(
        WallpaperState(hasFolder = repository.folder != null, current = repository.current, themedIcons = apps.themedIcons),
    )
        private set

    init {
        manager.addOnColorsChangedListener(onColors, Handler(Looper.getMainLooper()))
        refreshPalette()
    }

    fun stop() = manager.removeOnColorsChangedListener(onColors)

    fun open() {
        state = state.copy(open = true)
        list()
    }

    fun close() {
        if (state.open) repository.forgetThumbnails()
        state = state.copy(open = false, failed = false, configMessage = null)
    }

    /** L'esito del ripristino, scritto nel pannello. */
    fun say(@StringRes message: Int) {
        state = state.copy(configMessage = message)
    }

    /** I colori salvati nella configurazione, per lo sfondo che c'è ora. */
    fun restoreSeeds(seeds: Seeds) {
        scope.launch { WallpaperPalette.set(app, manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM), seeds) }
    }

    private fun refreshPalette() {
        scope.launch { WallpaperPalette.refresh(app) }
    }

    fun useFolder(uri: Uri) {
        repository.useFolder(uri)
        state = state.copy(hasFolder = true, items = emptyList())
        list()
    }

    /** A ogni apertura, così i file aggiunti nel frattempo si vedono. */
    private fun list() {
        if (!state.hasFolder) return
        state = state.copy(loading = true)
        listing?.cancel()
        listing = scope.launch {
            val items = repository.list()
            state = state.copy(items = items, loading = false)
        }
    }

    fun apply(wallpaper: Wallpaper) {
        if (state.applying != null) return
        state = state.copy(applying = wallpaper.uri, failed = false)
        scope.launch {
            val done = repository.apply(wallpaper, OptionsStore.options.value.lockWallpaper)
            state = state.copy(applying = null, current = repository.current, failed = !done)
        }
    }

    suspend fun thumbnail(wallpaper: Wallpaper) = repository.thumbnail(wallpaper)

    fun useThemedIcons(themed: Boolean) {
        apps.themedIcons = themed
        state = state.copy(themedIcons = themed)
    }
}
