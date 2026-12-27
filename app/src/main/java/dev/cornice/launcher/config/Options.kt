package dev.cornice.launcher.config

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Quanto resta in vista attorno allo sfondo. Quello che è nascosto torna con un gesto. */
enum class FrameStyle {
    /** Cornice e barra, sempre. */
    Full,
    /** Solo la cornice, sottile su tutti i lati. */
    NoRail,
    /** Niente: anche la cornice compare solo quando serve. */
    None,
}

/** Le scelte del pannello impostazioni. */
data class Options(
    val showStudy: Boolean = false,
    /** Gli sfondi scelti in Cornice vanno anche sulla schermata di blocco. */
    val lockWallpaper: Boolean = true,
    val presence: Boolean = true,
    /** Per quanti minuti il sensore resta attivo a schermo spento e senza corrente. */
    val batteryMinutes: Int = 30,
    /** Sperimentale: le app si aprono affiancate dentro la cornice, divise in workspace. */
    val tiling: Boolean = false,
    /** Con le app affiancate: cambiando workspace Cornice preme Home, con un servizio di accessibilità. */
    val separateWorkspaces: Boolean = false,
    /** Con le app affiancate: Shizuku dà a Cornice i poteri della shell per spostare le finestre aperte. */
    val shizukuWindows: Boolean = false,
    /** I tasti in fondo alla barra. Senza, le impostazioni si aprono con il gesto in giù e il resto da lì. */
    val railWallpapers: Boolean = true,
    val railSettings: Boolean = true,
    val railPanel: Boolean = true,
    val frame: FrameStyle = FrameStyle.Full,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("showStudy", showStudy)
        .put("lockWallpaper", lockWallpaper)
        .put("presence", presence)
        .put("batteryMinutes", batteryMinutes)
        .put("tiling", tiling)
        .put("separateWorkspaces", separateWorkspaces)
        .put("shizukuWindows", shizukuWindows)
        .put("railWallpapers", railWallpapers)
        .put("railSettings", railSettings)
        .put("railPanel", railPanel)
        .put("frame", frame.name)

    companion object {
        val BATTERY_CHOICES = listOf(0, 30, 120)

        fun fromJson(json: JSONObject): Options {
            val base = Options()
            return Options(
                json.optBoolean("showStudy", base.showStudy),
                json.optBoolean("lockWallpaper", base.lockWallpaper),
                json.optBoolean("presence", base.presence),
                json.optInt("batteryMinutes", base.batteryMinutes).takeIf { it in BATTERY_CHOICES } ?: base.batteryMinutes,
                json.optBoolean("tiling", base.tiling),
                json.optBoolean("separateWorkspaces", base.separateWorkspaces),
                json.optBoolean("shizukuWindows", base.shizukuWindows),
                json.optBoolean("railWallpapers", base.railWallpapers),
                json.optBoolean("railSettings", base.railSettings),
                json.optBoolean("railPanel", base.railPanel),
                FrameStyle.entries.find { it.name == json.optString("frame") } ?: base.frame,
            )
        }
    }
}

/** Una copia per tutto il processo: la leggono Home, pannello e sensore. */
object OptionsStore {
    private val _options = MutableStateFlow(Options())
    val options: StateFlow<Options> = _options.asStateFlow()

    private fun prefs(context: Context) = context.getSharedPreferences("options", Context.MODE_PRIVATE)

    fun restore(context: Context) {
        val saved = prefs(context).getString("values", null)
        if (saved != null) {
            _options.value = runCatching { Options.fromJson(JSONObject(saved)) }.getOrDefault(Options())
            return
        }
        // Fino alla 1.1.0 la colonna dello studio c'era da subito: a chi aggiorna senza aver mai scelto resta.
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        save(context, Options(showStudy = info.firstInstallTime != info.lastUpdateTime))
    }

    fun save(context: Context, options: Options) {
        _options.value = options
        prefs(context).edit { putString("values", options.toJson().toString()) }
    }
}
