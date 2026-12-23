package dev.cornice.launcher.focus

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cornice.launcher.R
import dev.cornice.launcher.panel.PanelActivity
import dev.cornice.launcher.ui.CorniceTheme
import dev.cornice.launcher.ui.TimerScreen
import dev.cornice.launcher.ui.TimerScreenActions
import dev.cornice.launcher.ui.TimerScreenState
import dev.cornice.launcher.ui.rememberNow
import dev.cornice.launcher.wallpaper.WallpaperPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Il timer di studio come app a sé, con la sua icona nell'elenco. Lo stato è lo stesso di Home e pannello. */
class FocusActivity : ComponentActivity() {

    private var opensAlone by mutableStateOf(true)
    /** Di quale fase si sta scegliendo il suono. Android può ricreare l'Activity mentre si sceglie. */
    private var picking = Phase.STUDY

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val pickSound = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode != RESULT_OK || data == null) return@registerForActivityResult
        val uri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        val sound = when (uri) {
            null -> ""
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) -> null
            else -> uri.toString()
        }
        val settings = FocusSettingsStore.settings.value
        FocusSettingsStore.save(this, if (picking == Phase.STUDY) settings.copy(studySound = sound) else settings.copy(breakSound = sound))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        picking = Phase.entries[savedInstanceState?.getInt("picking") ?: 0]
        FocusTimer.restore(this)
        WallpaperPalette.restore(this)
        val actions = TimerScreenActions(
            start = ::start,
            stop = { FocusTimer.stop(this) },
            skip = {
                FocusTimer.skip(this)
                openForBreak()
            },
            extend = { FocusTimer.extend(this) },
            openPanel = { PanelActivity.openTimer(this, alone = false) },
            change = { FocusSettingsStore.save(this, it) },
            pickSound = ::chooseSound,
        )
        setContent {
            val now by rememberNow(60_000)
            val focus by FocusTimer.state.collectAsStateWithLifecycle()
            val settings by FocusSettingsStore.settings.collectAsStateWithLifecycle()
            val history by FocusTimer.history.collectAsStateWithLifecycle()
            CorniceTheme {
                TimerScreen(
                    TimerScreenState(
                        now = now,
                        focus = focus,
                        settings = settings,
                        study = history,
                        studySound = soundName(settings.studySound),
                        breakSound = soundName(settings.breakSound),
                        vibrates = remember { getSystemService(VibratorManager::class.java).defaultVibrator.hasVibrator() },
                        opensAlone = opensAlone,
                    ),
                    actions,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        FocusTimer.refreshToday(this)
        opensAlone = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) || Settings.canDrawOverlays(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("picking", picking.ordinal)
    }

    private fun start(phase: Phase, minutes: Int) {
        // Senza, la fine della sessione passerebbe in silenzio.
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        FocusTimer.start(this, phase, minutes)
        openForBreak()
    }

    private fun openForBreak() {
        if (FocusTimer.state.value.phase == Phase.BREAK && FocusSettingsStore.settings.value.breakPanel) {
            PanelActivity.openTimer(this, alone = true)
        }
    }

    private fun chooseSound(ended: Phase) {
        picking = ended
        val settings = FocusSettingsStore.settings.value
        val saved = if (ended == Phase.STUDY) settings.studySound else settings.breakSound
        val standard = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        try {
            pickSound.launch(
                Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(if (ended == Phase.STUDY) R.string.study_ended else R.string.break_ended))
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, standard)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, if (saved == null) standard else saved.takeIf { it.isNotEmpty() }?.let(Uri::parse)),
            )
        } catch (_: ActivityNotFoundException) {
            // Senza l'elenco dei suoni resta quello di prima.
        }
    }

    @Composable
    private fun soundName(saved: String?): String {
        val standard = stringResource(R.string.sound_default)
        if (saved == null) return standard
        if (saved.isEmpty()) return stringResource(R.string.sound_none)
        val name by produceState("", saved) {
            value = withContext(Dispatchers.IO) {
                runCatching { RingtoneManager.getRingtone(this@FocusActivity, Uri.parse(saved)).getTitle(this@FocusActivity) }.getOrNull()
            } ?: standard
        }
        return name
    }
}
