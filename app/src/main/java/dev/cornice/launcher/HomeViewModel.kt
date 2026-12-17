package dev.cornice.launcher

import android.app.Application
import android.app.WallpaperManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.apps.AppRepository
import dev.cornice.launcher.ui.WallpaperState
import dev.cornice.launcher.wallpaper.Wallpaper
import dev.cornice.launcher.wallpaper.WallpaperPalette
import dev.cornice.launcher.wallpaper.WallpaperRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

const val DOCK_LIMIT = 7

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AppRepository(application)
    private val wallpaperRepository = WallpaperRepository(application)
    private var listing: Job? = null
    private val wallpaperManager = WallpaperManager.getInstance(application)
    private val onColors = WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0) refreshPalette()
    }

    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    var dockKeys by mutableStateOf(repository.loadDock())
        private set
    var drawerOpen by mutableStateOf(false)
    var query by mutableStateOf("")
    var wallpapers by mutableStateOf(
        WallpaperState(
            hasFolder = wallpaperRepository.folder != null,
            current = wallpaperRepository.current,
            themedIcons = repository.themedIcons,
        ),
    )
        private set

    val dock: List<AppEntry>
        get() = apps.associateBy { it.key }.let { byKey -> dockKeys.mapNotNull(byKey::get) }

    init {
        repository.apps.onEach { apps = it }.launchIn(viewModelScope)
        wallpaperManager.addOnColorsChangedListener(onColors, Handler(Looper.getMainLooper()))
        refreshPalette()
    }

    private fun refreshPalette() {
        viewModelScope.launch { WallpaperPalette.refresh(getApplication()) }
    }

    override fun onCleared() = wallpaperManager.removeOnColorsChangedListener(onColors)

    fun openDrawer() {
        closePanels()
        drawerOpen = true
    }

    fun closePanels() {
        drawerOpen = false
        query = ""
        wallpapers = wallpapers.copy(open = false, failed = false)
    }

    fun toggleWallpapers() {
        val open = !wallpapers.open
        closePanels()
        if (!open) return
        wallpapers = wallpapers.copy(open = true)
        listWallpapers()
    }

    fun useWallpaperFolder(uri: Uri) {
        wallpaperRepository.useFolder(uri)
        wallpapers = wallpapers.copy(hasFolder = true, items = emptyList())
        listWallpapers()
    }

    /** A ogni apertura, così i file aggiunti nel frattempo si vedono. */
    private fun listWallpapers() {
        if (!wallpapers.hasFolder) return
        wallpapers = wallpapers.copy(loading = true)
        listing?.cancel()
        listing = viewModelScope.launch {
            val items = wallpaperRepository.list()
            wallpapers = wallpapers.copy(items = items, loading = false)
        }
    }

    fun applyWallpaper(wallpaper: Wallpaper) {
        if (wallpapers.applying != null) return
        wallpapers = wallpapers.copy(applying = wallpaper.uri, failed = false)
        viewModelScope.launch {
            val done = wallpaperRepository.apply(wallpaper)
            wallpapers = wallpapers.copy(applying = null, current = wallpaperRepository.current, failed = !done)
        }
    }

    suspend fun thumbnail(wallpaper: Wallpaper) = wallpaperRepository.thumbnail(wallpaper)

    fun useThemedIcons(themed: Boolean) {
        repository.themedIcons = themed
        wallpapers = wallpapers.copy(themedIcons = themed)
    }

    fun launch(app: AppEntry) {
        repository.launch(app)
        closePanels()
    }

    fun openDetails(app: AppEntry) = repository.openDetails(app)

    fun toggleDock(app: AppEntry) {
        dockKeys = when {
            app.key in dockKeys -> dockKeys - app.key
            dock.size >= DOCK_LIMIT -> return
            else -> dockKeys + app.key
        }
        repository.saveDock(dockKeys)
    }
}
