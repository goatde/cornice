package dev.cornice.launcher

import android.app.Application
import android.app.WallpaperManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import dev.cornice.launcher.ui.WidgetChoice
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.config.HomeConfig
import dev.cornice.launcher.config.SavedWidget
import dev.cornice.launcher.widgets.PlacedWidget
import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.WidgetStore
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
    private val widgetStore = WidgetStore(application)
    var widgets by mutableStateOf(widgetStore.load())
        private set
    var widgetPickerOpen by mutableStateOf(false)
        private set
    /** null mentre si caricano. */
    var widgetChoices by mutableStateOf<List<WidgetChoice>?>(null)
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
        widgetPickerOpen = false
        query = ""
        wallpapers = wallpapers.copy(open = false, failed = false, configMessage = null)
    }

    fun openWidgetPicker() {
        closePanels()
        widgetPickerOpen = true
        viewModelScope.launch {
            widgetChoices = withContext(Dispatchers.IO) { loadWidgetChoices() }
        }
    }

    private fun loadWidgetChoices(): List<WidgetChoice> {
        val context = getApplication<Application>()
        val pm = context.packageManager
        return AppWidgetManager.getInstance(context).getInstalledProvidersForProfile(Process.myUserHandle())
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { info ->
                val app = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString()
                }.getOrDefault(info.provider.packageName)
                WidgetChoice(info, info.loadLabel(pm), app)
            }
            .sortedWith(compareBy({ it.app.lowercase() }, { it.label.lowercase() }))
    }

    /** [cells] null: il primo posto libero lo sceglie la Home, che conosce la griglia. */
    fun placeWidget(id: Int, cells: Cells? = null) {
        if (widgets.any { it.id == id }) return
        widgets = widgets + PlacedWidget(id, cells)
        widgetStore.save(widgets)
    }

    /** Toglie dalla Home; liberare l'id presso il sistema tocca all'Activity che ha l'host. */
    fun forgetWidget(id: Int) {
        widgets = widgets.filterNot { it.id == id }
        widgetStore.save(widgets)
    }

    fun moveWidget(id: Int, cells: Cells) {
        widgets = widgets.map { if (it.id == id) it.copy(cells = cells) else it }
        widgetStore.save(widgets)
    }

    /** Scrive la Home nel file di configurazione; [provider] dà l'app di ogni widget dal suo id. */
    fun saveConfig(provider: (Int) -> String?) {
        val config = HomeConfig(
            dock = dockKeys,
            widgets = widgets.mapNotNull { widget -> provider(widget.id)?.let { SavedWidget(it, widget.cells) } },
            themedIcons = repository.themedIcons,
            seeds = WallpaperPalette.seeds.value,
        )
        viewModelScope.launch { ConfigFile.save(getApplication(), config) }
    }

    /** Dock, icone e colori subito; i widget li ricrea l'Activity, che ha l'host. */
    fun applyConfig(config: HomeConfig) {
        dockKeys = config.dock.distinct().take(DOCK_LIMIT)
        repository.saveDock(dockKeys)
        useThemedIcons(config.themedIcons)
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
