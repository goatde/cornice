package dev.cornice.launcher

import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.apps.AppRepository
import dev.cornice.launcher.config.ConfigFile
import dev.cornice.launcher.config.HomeConfig
import dev.cornice.launcher.config.OptionsStore
import dev.cornice.launcher.config.SavedWidget
import dev.cornice.launcher.focus.FocusSettingsStore
import dev.cornice.launcher.focus.FocusTimer
import dev.cornice.launcher.tiling.Frame
import dev.cornice.launcher.tiling.WorkspaceController
import dev.cornice.launcher.tiling.WorkspaceHost
import dev.cornice.launcher.tiling.Workspaces
import dev.cornice.launcher.ui.WallpaperState
import dev.cornice.launcher.wallpaper.Wallpaper
import dev.cornice.launcher.wallpaper.WallpaperModel
import dev.cornice.launcher.wallpaper.WallpaperPalette
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

const val DOCK_LIMIT = 7

/** La Home: app, dock e pannelli. Gli sfondi stanno in [WallpaperModel], le finestre in [WorkspaceController]. */
class HomeViewModel(application: Application) : AndroidViewModel(application), WorkspaceHost {

    private val repository = AppRepository(application)
    private val wallpaper = WallpaperModel(application, viewModelScope, repository)

    override var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    var dockKeys by mutableStateOf(repository.loadDock())
        private set
    var drawerOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    /** Si sta scegliendo un widget per la Home: l'elenco lo tiene l'Activity. */
    private var choosingWidget = false

    // Dopo lo stato qui sopra, che legge appena parte.
    private val tiling = WorkspaceController(application, viewModelScope, this)

    val wallpapers: WallpaperState get() = wallpaper.state
    val workspaces: Workspaces get() = tiling.workspaces
    val canSwitch: Boolean get() = tiling.canSwitch
    override val panelOpen: Boolean get() = settingsOpen || wallpapers.open || choosingWidget

    val dock: List<AppEntry>
        get() = apps.associateBy { it.key }.let { byKey -> dockKeys.mapNotNull(byKey::get) }

    val workspaceApps: List<List<AppEntry>>
        get() = apps.associateBy { it.key }.let { byKey -> workspaces.apps.map { it.mapNotNull(byKey::get) } }

    init {
        repository.forgetWorkspaces()
        // Fino alla 0.6.0 il limite dei riquadri si salvava, e restava quello della barra più alta anche tolti i tasti.
        application.deleteSharedPreferences("tiling")
        repository.apps.onEach { apps = it }.launchIn(viewModelScope)
    }

    override fun onCleared() {
        wallpaper.stop()
        tiling.stop()
    }

    fun openDrawer() {
        closePanels()
        drawerOpen = true
    }

    fun closePanels() {
        shut()
        tiling.reopenIfBack()
    }

    fun chooseWidget(choosing: Boolean) {
        choosingWidget = choosing
        tiling.reopenIfBack()
    }

    private fun shut() {
        drawerOpen = false
        settingsOpen = false
        query = ""
        wallpaper.close()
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
            timer = FocusSettingsStore.settings.value,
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
        config.timer?.let { FocusSettingsStore.save(getApplication(), it) }
        config.options?.let { OptionsStore.save(getApplication(), it) }
        config.seeds?.let(wallpaper::restoreSeeds)
        wallpaper.say(R.string.home_restored)
    }

    fun configUnreadable() = wallpaper.say(R.string.config_unreadable)

    fun toggleSettings() {
        val open = !settingsOpen
        shut()
        settingsOpen = open
        tiling.reopenIfBack()
    }

    fun toggleWallpapers() {
        val open = !wallpapers.open
        shut()
        if (open) wallpaper.open()
        tiling.reopenIfBack()
    }

    fun useWallpaperFolder(uri: Uri) = wallpaper.useFolder(uri)
    fun applyWallpaper(chosen: Wallpaper) = wallpaper.apply(chosen)
    suspend fun thumbnail(of: Wallpaper) = wallpaper.thumbnail(of)
    fun useThemedIcons(themed: Boolean) = wallpaper.useThemedIcons(themed)

    /** L'app di un pacchetto, meglio se è già in un workspace: qualcuno ha più icone. */
    fun appOf(packageName: String): AppEntry? {
        val open = workspaces.apps.flatten()
        return apps.filter { it.component.packageName == packageName }.maxByOrNull { it.key in open }
    }

    fun launch(app: AppEntry) {
        repository.launch(app)
        closePanels()
    }

    override fun launch(app: AppEntry, options: Bundle) = repository.launch(app, options)

    /** Avvia l'app nel workspace in vista: da capo, o con [opener] sulla schermata chiesta da un widget. */
    fun launchTiled(app: AppEntry, frame: Frame, opener: ((Bundle) -> Unit)? = null) {
        shut()
        tiling.launchTiled(app, frame, opener)
    }

    fun goToWorkspace(index: Int, frame: Frame, raise: () -> Unit) {
        // Le finestre coprirebbero un pannello rimasto aperto, che poi sembrerebbe non aprirsi più.
        shut()
        tiling.goToWorkspace(index, frame, raise)
    }

    fun useFrame(next: Frame) = tiling.useFrame(next)
    fun hideWindows(panel: Boolean, then: () -> Unit) = tiling.hideWindows(panel, then)
    fun removeFromWorkspace(app: AppEntry) = tiling.removeFromWorkspace(app)
    fun clearWorkspace(index: Int) = tiling.clearWorkspace(index)
    fun userPressedHome() = tiling.userPressedHome()
    fun userWentHome() = tiling.userWentHome()
    fun stopLaunching() = tiling.stopLaunching()
    fun homeInView(visible: Boolean) = tiling.homeInView(visible)
    fun homeOnTop(top: Boolean) = tiling.homeOnTop(top)
    fun homeTouched() = tiling.homeTouched()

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
