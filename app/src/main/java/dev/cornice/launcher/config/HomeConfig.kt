package dev.cornice.launcher.config

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import dev.cornice.launcher.focus.FocusSettings
import dev.cornice.launcher.focus.StudyLog
import dev.cornice.launcher.wallpaper.Seeds
import dev.cornice.launcher.widgets.Cells
import dev.cornice.launcher.widgets.formatCells
import dev.cornice.launcher.widgets.parseCells
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Un widget com'era nella Home: l'app che lo fornisce e le celle che occupava. */
data class SavedWidget(val provider: String, val cells: Cells?)

/**
 * La Home in un file, per ritrovarla dopo una reinstallazione o su un altro tablet. Gli id dei
 * widget non valgono fuori dall'installazione che li ha creati: si salvano i fornitori, e al
 * ripristino i widget si ricreano uno alla volta.
 */
data class HomeConfig(
    val dock: List<String>,
    val widgets: List<SavedWidget>,
    /** I widget del pannello, che hanno una griglia tutta loro. */
    val panelWidgets: List<SavedWidget> = emptyList(),
    val themedIcons: Boolean,
    val seeds: Seeds?,
    /** I minuti di studio, giorno per giorno. */
    val study: StudyLog = StudyLog(),
    /** null nei primi file: restano le impostazioni attuali. */
    val options: Options? = null,
    /** Le scelte del timer; null nei file di prima che si potessero cambiare. */
    val timer: FocusSettings? = null,
) {
    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("dock", JSONArray(dock))
        .put("widgets", widgetsJson(widgets))
        .put("panelWidgets", widgetsJson(panelWidgets))
        .put("themedIcons", themedIcons)
        .apply { seeds?.let { put("palette", JSONObject().put("accent", it.accent).put("base", it.base)) } }
        .put("study", JSONObject().apply { study.days.toSortedMap().forEach { (day, minutes) -> put(day.toString(), minutes) } })
        .apply { options?.let { put("options", it.toJson()) } }
        .apply { timer?.let { put("timer", it.toJson()) } }
        .toString(2)

    companion object {
        /** Sale solo se un file vecchio non si può più leggere: è il segnale di una versione MAJOR. */
        const val FORMAT = 1

        private fun widgetsJson(widgets: List<SavedWidget>) = JSONArray(
            widgets.map { widget ->
                JSONObject().put("provider", widget.provider)
                    .apply { widget.cells?.let { put("cells", formatCells(it)) } }
            },
        )

        /** I primi file avevano "size" al posto di "cells": quei widget vanno nel primo posto libero. */
        private fun parseWidgets(array: JSONArray?): List<SavedWidget> = List(array?.length() ?: 0) {
            val item = array!!.getJSONObject(it)
            SavedWidget(item.getString("provider"), parseCells(item.optString("cells")))
        }

        /** Assente nei primi file. */
        private fun parseStudy(json: JSONObject?): StudyLog =
            StudyLog.of(json?.keys()?.asSequence()?.map { it to json.optInt(it) }?.toList().orEmpty())

        /** null se il file non è una configurazione di Cornice o viene da un formato più nuovo. */
        fun fromJson(text: String): HomeConfig? = try {
            val json = JSONObject(text)
            if (json.optInt("format", 0) !in 1..FORMAT) {
                null
            } else {
                val dock = json.optJSONArray("dock") ?: JSONArray()
                HomeConfig(
                    dock = List(dock.length()) { dock.getString(it) },
                    widgets = parseWidgets(json.optJSONArray("widgets")),
                    // Assente nei primi file.
                    panelWidgets = parseWidgets(json.optJSONArray("panelWidgets")),
                    themedIcons = json.optBoolean("themedIcons", true),
                    seeds = json.optJSONObject("palette")?.let { Seeds(it.getInt("accent"), it.getInt("base")) },
                    study = parseStudy(json.optJSONObject("study")),
                    options = json.optJSONObject("options")?.let(Options::fromJson),
                    timer = json.optJSONObject("timer")?.let(FocusSettings::fromJson),
                )
            }
        } catch (_: org.json.JSONException) {
            null
        }
    }
}

/**
 * Il file sta in Documenti/Cornice sul tablet, fuori dall'app: resta anche se Cornice viene
 * disinstallata. Scriverlo non chiede permessi; per rileggerlo dopo una reinstallazione Android
 * vuole che lo si scelga a mano, quindi il selettore si apre già in quella cartella.
 */
object ConfigFile {
    private const val TAG = "Config"
    const val NAME = "cornice-config.json"
    private val folder = "${Environment.DIRECTORY_DOCUMENTS}/Cornice/"

    /** Dove il selettore di file si apre per il ripristino. */
    val folderUri: Uri = DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents",
        "primary:${Environment.DIRECTORY_DOCUMENTS}/Cornice",
    )

    private fun prefs(context: Context) = context.getSharedPreferences("config", Context.MODE_PRIVATE)

    suspend fun save(context: Context, config: HomeConfig) = withContext(Dispatchers.IO) {
        val text = config.toJson()
        val prefs = prefs(context)
        if (text == prefs.getString("last", null)) return@withContext
        // Appena installata la Home è vuota: scriverla ora creerebbe un secondo file accanto a
        // quello da ripristinare, che dopo una reinstallazione Cornice non vede.
        if (config.dock.isEmpty() && config.widgets.isEmpty() && config.panelWidgets.isEmpty() &&
            config.study.days.isEmpty() && !prefs.contains("last")
        ) return@withContext
        try {
            val resolver = context.contentResolver
            // Dopo un ripristino si scrive nel file scelto, invece di crearne un altro.
            val chosen = prefs.getString("file", null)?.let(Uri::parse)
            if (chosen != null) {
                try {
                    write(context, chosen, text)
                    prefs.edit().putString("last", text).apply()
                    return@withContext
                } catch (e: Exception) {
                    // File spostato o permesso perso: si torna alla cartella di sempre.
                    Log.w(TAG, "File scelto non scrivibile: ${e.javaClass.simpleName}")
                    prefs.edit().remove("file").apply()
                }
            }
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = find(context, collection) ?: resolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                },
            ) ?: return@withContext
            write(context, uri, text)
            // Accanto al file di un'altra installazione Android gli cambia nome, "(1)": cercandolo per nome non si
            // ritroverebbe, e a ogni modifica se ne creerebbe uno nuovo.
            prefs.edit().putString("last", text).putString("file", uri.toString()).apply()
        } catch (e: Exception) {
            // Memoria piena o archivio non disponibile: la Home funziona lo stesso.
            Log.w(TAG, "Salvataggio non riuscito: ${e.javaClass.simpleName}")
        }
    }

    private fun write(context: Context, uri: Uri, text: String) =
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }

    /** Solo il file scritto da questa installazione: gli altri MediaStore non li mostra. */
    private fun find(context: Context, collection: Uri): Uri? =
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(folder, NAME),
            null,
        )?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(collection, it.getLong(0)) else null }

    suspend fun read(context: Context, uri: Uri): HomeConfig? = withContext(Dispatchers.IO) {
        try {
            val config = context.contentResolver.openInputStream(uri)?.use { stream ->
                // Una configurazione è di pochi kB: un file enorme non è dei nostri.
                val bytes = stream.readNBytes(256 * 1024)
                HomeConfig.fromJson(bytes.decodeToString())
            } ?: return@withContext null
            // Da qui in poi i salvataggi vanno in questo file, se Android lascia scriverci.
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                prefs(context).edit().putString("file", uri.toString()).apply()
            } catch (_: SecurityException) {
                // Solo lettura: i prossimi salvataggi andranno in Documenti/Cornice.
            }
            config
        } catch (e: Exception) {
            Log.w(TAG, "Lettura non riuscita: ${e.javaClass.simpleName}")
            null
        }
    }
}
