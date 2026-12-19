package dev.cornice.launcher.widgets

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.cornice.launcher.config.SavedWidget
import dev.cornice.launcher.ui.WidgetActions
import dev.cornice.launcher.ui.WidgetChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** La Home e il pannello hanno ciascuno il proprio host e i propri widget. */
const val HOME_HOST = 1024
const val PANEL_HOST = 1025

private const val BIND = 0
private const val CONFIGURE = 1
private const val RECONFIGURE = 2

/**
 * Un gruppo di widget dentro un'Activity: aggiunta con permesso e configurazione, posizione sulla
 * griglia, rimozione e ripristino da file. L'Activity gli gira il ciclo di vita e i risultati.
 */
class WidgetController(
    private val activity: ComponentActivity,
    hostId: Int,
    prefsName: String,
    /** Tre codici a partire da questo, diversi per ogni gruppo della stessa Activity. */
    private val requestBase: Int,
) {
    private val store = WidgetStore(activity, prefsName)
    private val manager = AppWidgetManager.getInstance(activity)
    private val host = CorniceWidgetHost(activity.applicationContext, hostId)
    private val pendingKey = "pendingWidget$hostId"

    var widgets by mutableStateOf(store.load())
        private set
    var pickerOpen by mutableStateOf(false)
        private set
    /** null mentre si caricano. */
    var choices by mutableStateOf<List<WidgetChoice>?>(null)
        private set

    /** Prima di aprire il selettore o aggiungere un widget: chiude gli altri pannelli. */
    var beforeOpen: () -> Unit = {}

    /** Quando la coda del ripristino è finita. */
    var onRestored: () -> Unit = {}

    /** Il widget in attesa del permesso o della configurazione: sopravvive alla rotazione. */
    private var pending = AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingCells: Cells? = null

    /** I widget da ricreare dopo un ripristino, uno alla volta: alcuni chiedono permesso o account. */
    private val queue = ArrayDeque<Pair<AppWidgetProviderInfo, Cells?>>()
    private var restoring = false

    val actions = WidgetActions(
        openPicker = ::openPicker,
        add = { add(it.info, null) },
        remove = { discard(it.id) },
        move = ::move,
        reconfigure = { configure(it.id, reconfigure = true) },
        info = manager::getAppWidgetInfo,
        view = { widget ->
            manager.getAppWidgetInfo(widget.id)?.let { info ->
                host.createView(activity, widget.id, info) as? WidgetView
            }
        },
        preview = { choice -> choice.info.loadPreviewImage(activity, 0) ?: choice.info.loadIcon(activity, 0) },
    )

    fun restoreState(saved: Bundle?) {
        pending = saved?.getInt(pendingKey, pending) ?: pending
    }

    fun saveState(out: Bundle) = out.putInt(pendingKey, pending)

    fun start() = host.startListening()

    fun stop() = host.stopListening()

    /** Toglie i widget di app disinstallate e gli id rimasti a metà di un'aggiunta annullata. */
    fun cleanUp() {
        widgets.filter { it.id != TIMER_WIDGET && manager.getAppWidgetInfo(it.id) == null }.forEach { discard(it.id) }
        val placed = widgets.map { it.id }.toSet()
        host.appWidgetIds.filter { it !in placed && it != pending }.forEach(host::deleteAppWidgetId)
    }

    fun openPicker() {
        beforeOpen()
        pickerOpen = true
        activity.lifecycleScope.launch { choices = withContext(Dispatchers.IO) { loadChoices() } }
    }

    fun closePicker() {
        pickerOpen = false
    }

    private fun loadChoices(): List<WidgetChoice> {
        val pm = activity.packageManager
        return manager.getInstalledProvidersForProfile(Process.myUserHandle())
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { info ->
                val app = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString()
                }.getOrDefault(info.provider.packageName)
                WidgetChoice(info, info.loadLabel(pm), app)
            }
            .sortedWith(compareBy({ it.app.lowercase() }, { it.label.lowercase() }))
    }

    /** I widget per il file di configurazione, letti dal disco: un'altra Activity può averli cambiati. */
    fun saved(): List<SavedWidget> = store.load().mapNotNull { widget ->
        providerOf(widget)?.let { SavedWidget(it, widget.cells) }
    }

    private fun providerOf(widget: PlacedWidget): String? =
        if (widget.id == TIMER_WIDGET) TIMER_PROVIDER
        else manager.getAppWidgetInfo(widget.id)?.provider?.flattenToString()

    /** Il timer di studio non chiede permessi né configurazione. */
    fun addTimer() {
        closePicker()
        if (widgets.none { it.id == TIMER_WIDGET }) save(widgets + PlacedWidget(TIMER_WIDGET, null))
    }

    /** Ricrea i widget di un file; quelli già presenti non si duplicano, quelli di app mancanti si saltano. */
    fun restore(saved: List<SavedWidget>) {
        widgets = store.load()
        val installed = manager.getInstalledProvidersForProfile(Process.myUserHandle())
            .associateBy { it.provider.flattenToString() }
        val present = widgets.mapNotNull(::providerOf)
            .toMutableList()
        val empty = widgets.isEmpty()
        queue.clear()
        saved.forEach { item ->
            if (item.provider == TIMER_PROVIDER) {
                addTimer()
            } else if (!present.remove(item.provider)) {
                val info = installed[item.provider] ?: return@forEach
                // Se ci sono già dei widget, i posti salvati potrebbero essere occupati.
                queue.addLast(info to item.cells.takeIf { empty })
            }
        }
        restoring = true
        next()
    }

    private fun next() {
        if (pending != AppWidgetManager.INVALID_APPWIDGET_ID) return
        val (info, cells) = queue.removeFirstOrNull() ?: run {
            if (restoring) {
                restoring = false
                onRestored()
            }
            return
        }
        add(info, cells)
    }

    private fun add(info: AppWidgetProviderInfo, cells: Cells?) {
        closePicker()
        beforeOpen()
        val id = host.allocateAppWidgetId()
        pending = id
        pendingCells = cells
        if (manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            configureOrPlace(id)
        } else {
            // La prima volta per ogni app Android chiede il permesso.
            @Suppress("DEPRECATION")
            activity.startActivityForResult(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile),
                requestBase + BIND,
            )
        }
    }

    private fun configureOrPlace(id: Int) {
        val info = manager.getAppWidgetInfo(id) ?: return discard(id)
        // Anche quando la dichiarano facoltativa: Gmail senza la scelta dell'account resta vuoto.
        if (info.configure != null) configure(id, reconfigure = false) else place(id)
    }

    private fun configure(id: Int, reconfigure: Boolean) {
        if (!reconfigure) pending = id
        try {
            host.startAppWidgetConfigureActivityForResult(
                activity, id, 0, requestBase + if (reconfigure) RECONFIGURE else CONFIGURE, launchFromHere(),
            )
        } catch (_: Exception) {
            // Schermata di configurazione assente o non avviabile: il widget va bene anche così.
            if (!reconfigure) place(id)
        }
    }

    /**
     * La schermata di configurazione la avvia Android per conto nostro. Senza questo permesso
     * esplicito One UI la blocca come avvio dallo sfondo e restituisce subito "annullato".
     */
    private fun launchFromHere(): Bundle {
        val mode = if (Build.VERSION.SDK_INT >= 36) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else {
            @Suppress("DEPRECATION")
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    }

    /** true se il risultato era di questo gruppo. */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        when (requestCode) {
            requestBase + BIND -> if (resultCode == Activity.RESULT_OK) configureOrPlace(pending) else discard(pending)
            requestBase + CONFIGURE -> if (resultCode == Activity.RESULT_OK) place(pending) else discard(pending)
            requestBase + RECONFIGURE -> Unit
            else -> return false
        }
        return true
    }

    private fun place(id: Int) {
        pending = AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgets.none { it.id == id }) save(widgets + PlacedWidget(id, pendingCells))
        next()
    }

    private fun move(id: Int, cells: Cells) = save(widgets.map { if (it.id == id) it.copy(cells = cells) else it })

    private fun discard(id: Int) {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val wasPending = id == pending
        if (wasPending) pending = AppWidgetManager.INVALID_APPWIDGET_ID
        save(widgets.filterNot { it.id == id })
        if (id != TIMER_WIDGET) host.deleteAppWidgetId(id)
        // Un widget annullato durante il ripristino non ferma gli altri.
        if (wasPending) next()
    }

    private fun save(list: List<PlacedWidget>) {
        widgets = list
        store.save(list)
    }
}
