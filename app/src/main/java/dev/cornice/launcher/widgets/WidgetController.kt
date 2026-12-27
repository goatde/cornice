package dev.cornice.launcher.widgets

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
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
    private val hostId: Int,
    prefsName: String,
    /** Tre codici a partire da questo, diversi per ogni gruppo della stessa Activity. */
    private val requestBase: Int,
) {
    private val store = WidgetStore(activity, prefsName)
    private val manager = AppWidgetManager.getInstance(activity)
    private val host = CorniceWidgetHost(activity.applicationContext, hostId)
    private val pendingKey = "pendingWidget$hostId"
    private val cellsKey = "pendingCells$hostId"
    private val queueKey = "restoreQueue$hostId"
    private val restoringKey = "restoring$hostId"

    var widgets by mutableStateOf(store.load())
        private set
    var pickerOpen by mutableStateOf(false)
        private set
    /** null mentre si caricano. */
    var choices by mutableStateOf<List<WidgetChoice>?>(null)
        private set

    /** Prima di aprire il selettore o aggiungere un widget: chiude gli altri pannelli. */
    var beforeOpen: () -> Unit = {}

    /** Solo prima di aprire il selettore: la Home toglie di mezzo le finestre delle app. */
    var beforePicker: () -> Unit = { beforeOpen() }

    /** Un widget si sta scegliendo, o aspetta il permesso o la configurazione. Avvisa [onChoosing] quando cambia. */
    val choosing get() = pickerOpen || pending != AppWidgetManager.INVALID_APPWIDGET_ID
    var onChoosing: () -> Unit = {}

    /** Quando la coda del ripristino è finita. */
    var onRestored: () -> Unit = {}

    /** Il widget appena aggiunto, finché il pannello non ha mostrato la sua pagina. */
    var added by mutableStateOf<Int?>(null)
        private set

    /**
     * Il widget in attesa del permesso o della configurazione, e il posto scelto per lui. Mentre si
     * vedono quelle schermate Android può chiudere l'Activity: tutto questo va in [saveState].
     */
    private var pending = AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingCells: Cells? = null

    /** I widget da ricreare dopo un ripristino, uno alla volta: alcuni chiedono permesso o account. */
    private val queue = ArrayDeque<SavedWidget>()
    private var restoring = false

    /** Con un ripristino a metà i widget sono solo una parte di quelli del file. */
    val busy get() = restoring || queue.isNotEmpty()

    val actions = WidgetActions(
        openPicker = ::openPicker,
        add = { choice ->
            // Mentre l'elenco si chiude un secondo tocco arriva ancora.
            if (pickerOpen) {
                // Le celle scritte solo quando si aggiunge a una pagina: prima, "in fondo" basta da sé.
                val cells = target?.let { page ->
                    save(flatten(pages))
                    pages.getOrNull(page)?.takeIf { it.size < PAGE_LIMIT }?.let { Cells(page, it.size, 1, 1) }
                }
                add(choice.info, cells)
            }
        },
        addBuiltIn = { kind -> if (pickerOpen) addBuiltIn(kind) },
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
        if (saved == null) return
        pending = saved.getInt(pendingKey, pending)
        pendingCells = saved.getString(cellsKey)?.let(::parseCells)
        queue.clear()
        saved.getStringArrayList(queueKey)?.mapNotNullTo(queue, ::decodeSaved)
        restoring = saved.getBoolean(restoringKey)
    }

    fun saveState(out: Bundle) {
        out.putInt(pendingKey, pending)
        out.putString(cellsKey, pendingCells?.let(::formatCells))
        out.putStringArrayList(queueKey, queue.mapTo(ArrayList(), ::encodeSaved))
        out.putBoolean(restoringKey, restoring)
    }

    fun start() {
        // Un ripristino fatto dalla Home può aver cambiato i widget del pannello rimasto aperto dietro.
        widgets = store.load()
        host.startListening()
    }

    fun stop() = host.stopListening()

    /** Toglie i widget di app disinstallate e gli id rimasti a metà di un'aggiunta annullata. */
    fun cleanUp() {
        widgets.filter { !it.isBuiltIn() && manager.getAppWidgetInfo(it.id) == null }.forEach { discard(it.id) }
        val placed = widgets.map { it.id }.toSet()
        host.appWidgetIds.filter { it !in placed && it != pending }.forEach(host::deleteAppWidgetId)
    }

    fun openPicker() {
        beforePicker()
        target = null
        pickerOpen = true
        onChoosing()
        activity.lifecycleScope.launch { choices = withContext(Dispatchers.IO) { loadChoices() } }
    }

    fun closePicker() {
        if (!pickerOpen) return
        pickerOpen = false
        onChoosing()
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
    fun saved(): List<SavedWidget> = withAbsent(
        store.load().mapNotNull { widget -> providerOf(widget)?.let { SavedWidget(it, widget.cells) } },
        store.absent,
    )

    private fun providerOf(widget: PlacedWidget): String? =
        BUILT_IN[builtInKind(widget.id)] ?: manager.getAppWidgetInfo(widget.id)?.provider?.flattenToString()

    /** Le pagine del pannello. La Home non le usa: lì le celle sono posti sulla griglia. */
    val pages: List<List<PlacedWidget>> get() = pagesOf(widgets)

    /** La pagina a cui aggiungere il prossimo widget scelto, null per una nuova. */
    private var target: Int? = null

    fun openPickerFor(page: Int) {
        openPicker()
        target = page
    }

    /** I widget di Cornice non chiedono permessi né configurazione. */
    private fun addBuiltIn(kind: Int) {
        closePicker()
        val widget = newBuiltIn(kind, null) ?: return
        // Senza una pagina scelta niente celle: nella Home quelle degli altri sono posti sulla griglia.
        save(if (target == null) widgets + widget else flatten(pages.adding(widget, target)))
        added = widget.id
    }

    /** null se non ce ne possono stare altri; il timer sta solo nel pannello. */
    private fun newBuiltIn(kind: Int, cells: Cells?): PlacedWidget? {
        if (kind == TIMER_WIDGET && hostId == HOME_HOST) return null
        return freeBuiltInId(kind, widgets.map { it.id })?.let { PlacedWidget(it, cells) }
    }

    /** Il pannello ha mostrato la pagina del widget appena aggiunto. */
    fun addedSeen() {
        added = null
    }

    fun swap(a: Int, b: Int) = save(flatten(pages.swapping(a, b)))

    fun separate(id: Int) = save(flatten(pages.separating(id)))

    fun join(id: Int) = save(flatten(pages.joining(id)))

    /**
     * Mette in coda i widget di un file, da creare con [continueRestore]. Quelli già presenti non si
     * duplicano.
     */
    fun prepareRestore(saved: List<SavedWidget>) {
        widgets = store.load()
        // Se ci sono già dei widget, i posti salvati potrebbero essere occupati.
        val empty = widgets.isEmpty()
        store.absent = emptyList()
        queue.clear()
        missing(saved, widgets.mapNotNull(::providerOf)).mapTo(queue) { if (empty) it else it.copy(cells = null) }
    }

    fun continueRestore() {
        // L'altra Activity può averli cambiati mentre la coda aspettava.
        widgets = store.load()
        restoring = true
        next()
    }

    private fun next() {
        while (pending == AppWidgetManager.INVALID_APPWIDGET_ID) {
            val item = queue.removeFirstOrNull() ?: break
            val kind = BUILT_IN.entries.find { it.value == item.provider }?.key
            if (kind != null) {
                newBuiltIn(kind, item.cells)?.let { save(widgets + it) }
                continue
            }
            val info = installed(item.provider)
            // L'app manca: il widget resta nel file, per il prossimo ripristino.
            if (info != null) add(info, item.cells) else store.absent += item
        }
        if (pending == AppWidgetManager.INVALID_APPWIDGET_ID && restoring) {
            restoring = false
            onRestored()
        }
        onChoosing()
    }

    private fun installed(provider: String): AppWidgetProviderInfo? {
        val component = ComponentName.unflattenFromString(provider) ?: return null
        return manager.getInstalledProvidersForPackage(component.packageName, Process.myUserHandle())
            .find { it.provider == component }
    }

    private fun add(info: AppWidgetProviderInfo, cells: Cells?) {
        // Non è ancora finita: chi guarda [choosing] lo saprà quando il widget è al suo posto.
        pickerOpen = false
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
        pendingCells = null
        added = id
        next()
    }

    private fun move(id: Int, cells: Cells) = save(widgets.map { if (it.id == id) it.copy(cells = cells) else it })

    private fun discard(id: Int) {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val wasPending = id == pending
        if (wasPending) pending = AppWidgetManager.INVALID_APPWIDGET_ID
        save(widgets.filterNot { it.id == id })
        if (builtInKind(id) == null) host.deleteAppWidgetId(id)
        // Un widget annullato durante il ripristino non ferma gli altri.
        if (wasPending) next()
    }

    private fun save(list: List<PlacedWidget>) {
        widgets = list
        store.save(list)
    }
}
