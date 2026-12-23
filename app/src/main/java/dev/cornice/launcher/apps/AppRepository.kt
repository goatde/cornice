package dev.cornice.launcher.apps

import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import dev.cornice.launcher.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private const val ICON_PX = 108

class AppRepository(private val context: Context) {

    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val prefs = context.getSharedPreferences("dock", Context.MODE_PRIVATE)
    private val user: UserHandle = Process.myUserHandle()

    /** Elenco delle app avviabili, riemesso a ogni installazione, aggiornamento o rimozione. */
    val apps: Flow<List<AppEntry>> = callbackFlow {
        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String, user: UserHandle) { trySend(Unit) }
            override fun onPackageAdded(packageName: String, user: UserHandle) { trySend(Unit) }
            override fun onPackageChanged(packageName: String, user: UserHandle) { trySend(Unit) }
            override fun onPackagesAvailable(names: Array<String>, user: UserHandle, replacing: Boolean) { trySend(Unit) }
            override fun onPackagesUnavailable(names: Array<String>, user: UserHandle, replacing: Boolean) { trySend(Unit) }
        }
        // I nomi delle app seguono la lingua di Cornice.
        val language = object : ComponentCallbacks {
            private var locales = context.resources.configuration.locales
            override fun onConfigurationChanged(next: Configuration) {
                if (next.locales == locales) return
                locales = next.locales
                trySend(Unit)
            }
            @Deprecated("Lo chiede l'interfaccia")
            override fun onLowMemory() = Unit
        }
        launcherApps.registerCallback(callback, Handler(Looper.getMainLooper()))
        context.registerComponentCallbacks(language)
        trySend(Unit)
        awaitClose {
            launcherApps.unregisterCallback(callback)
            context.unregisterComponentCallbacks(language)
        }
    }
        .conflate()
        .map { load() }
        .flowOn(Dispatchers.IO)

    private fun load(): List<AppEntry> =
        launcherApps.getActivityList(null, user)
            .filter { it.componentName != ComponentName(context, MainActivity::class.java) }
            .map { info ->
                // Un'icona difettosa non deve bloccare la Home: ripiega su quella di sistema.
                val icon = try {
                    info.getIcon(0).toBitmap(ICON_PX, ICON_PX)
                } catch (_: Exception) {
                    context.packageManager.defaultActivityIcon.toBitmap(ICON_PX, ICON_PX)
                }
                val glyph = try {
                    info.getIcon(0).toGlyph(ICON_PX)
                } catch (_: Exception) {
                    android.graphics.drawable.BitmapDrawable(context.resources, icon).toGlyph(ICON_PX)
                }
                AppEntry(
                    component = info.componentName,
                    label = info.label.toString(),
                    icon = icon.asImageBitmap(),
                    glyph = glyph.asImageBitmap(),
                )
            }
            .distinctBy { it.key }
            .sortedBy { it.searchKey }

    /** Con [options] si sceglie in che finestra aprirla. */
    fun launch(app: AppEntry, options: Bundle? = null) {
        try {
            launcherApps.startMainActivity(app.component, user, null, options)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }

    fun openDetails(app: AppEntry) {
        launcherApps.startAppDetailsActivity(app.component, user, null, null)
    }

    fun loadDock(): List<String> =
        prefs.getString("items", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    var themedIcons: Boolean
        get() = prefs.getBoolean("themed", true)
        set(value) = prefs.edit { putBoolean("themed", value) }

    /** I workspace non si ricordano più: toglie quelli salvati dalle prime build. */
    fun forgetWorkspaces() = prefs.edit { remove("workspaces") }

    fun saveDock(keys: List<String>) = prefs.edit { putString("items", keys.joinToString("\n")) }
}
