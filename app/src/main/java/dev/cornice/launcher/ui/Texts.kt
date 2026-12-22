package dev.cornice.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.cornice.launcher.R
import dev.cornice.launcher.config.textLocale
import dev.cornice.launcher.focus.formatMinutes
import java.util.Locale

/** La lingua dei testi in vista, per date e giorni. */
@Composable
fun textLocale(): Locale = textLocale(LocalConfiguration.current.locales[0], stringResource(R.string.language_code))

@Composable
fun minutesText(minutes: Int): String = LocalResources.current.formatMinutes(minutes)
