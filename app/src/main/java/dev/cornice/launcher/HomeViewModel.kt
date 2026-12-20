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
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.ui.WallpaperState
import dev.cornice.launcher.wallpaper.Wallpaper
import dev.cornice.launcher.wallpaper.WallpaperPalette
import dev.cornice.launcher.wallpaper.WallpaperRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.config.HomeConfig
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.config.SavedWidget
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.NonCancellable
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
    var settingsOpen by mutableStateOf(false)
        private set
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
        settingsOpen = false
        query = ""
        wallpapers = wallpapers.copy(open = false, failed = false, configMessage = null)
    }

    /** Scrive la Home nel file di configurazione, con i widget di Home e pannello. */
    fun saveConfig(widgets: List<SavedWidget>, panelWidgets: List<SavedWidget>) {
        val config = HomeConfig(
            dock = dockKeys,
            widgets = widgets,
            panelWidgets = panelWidgets,
            themedIcons = repository.themedIcons,
            seeds = WallpaperPalette.seeds.value,
            study = FocusTimer.log(getApplication()),
            options = OptionsStore.options.value,
        )
        // Subito dopo onStop Android può distruggere l'Activity: il salvataggio deve finire lo stesso.
        viewModelScope.launch(NonCancellable) { ConfigFile.save(getApplication(), config) }
    }

    /** Dock, icone e colori subito; i widget li ricrea l'Activity, che ha l'host. */
    fun applyConfig(config: HomeConfig) {
        dockKeys = config.dock.distinct().take(DOCK_LIMIT)
        repository.saveDock(dockKeys)
        useThemedIcons(config.themedIcons)
        FocusTimer.restoreLog(getApplication(), config.study)
        config.options?.let { OptionsStore.save(getApplication(), it) }
        config.seeds?.let { seeds ->
            viewModelScope.launch {
                val id = wallpaperManager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                WallpaperPalette.set(getApplication(), id, seeds)
            }
        }
        wallpapers = wallpapers.copy(configMessage = "Home ripristinata.")
    }

    fun configUnreadable() {
        wallpapers = wallpapers.copy(configMessage = "Questo file non è una configurazione di Cornice.")
    }

    fun toggleSettings() {
        val open = !settingsOpen
        closePanels()
        settingsOpen = open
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
            val done = wallpaperRepository.apply(wallpaper, OptionsStore.options.value.lockWallpaper)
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
