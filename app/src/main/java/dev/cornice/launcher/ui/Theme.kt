package dev.cornice.launcher.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cornice.launcher.wallpaper.Seeds
import dev.cornice.launcher.wallpaper.WallpaperPalette

/** Colori presi dallo sfondo. Finché non si conoscono vale la palette di sistema. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CorniceTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val seeds by WallpaperPalette.seeds.collectAsStateWithLifecycle()
    val scheme = remember(seeds, dark, context) {
        seeds?.let { colorScheme(it, dark) }
            ?: if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}

/** Una tonalità di cui si sceglie la luminosità, da 0 (nero) a 100 (bianco). */
private class Tones(private val hue: Float, private val chroma: Float) {
    operator fun invoke(tone: Int) = Color(ColorUtils.M3HCTToColor(hue, chroma, tone.toFloat()))
}

/** I ruoli e le luminosità di Material 3, con le tinte dello sfondo. */
private fun colorScheme(seeds: Seeds, dark: Boolean): ColorScheme {
    val (accentHue, accentChroma) = FloatArray(3).also { ColorUtils.colorToM3HCT(seeds.accent, it) }
    val (baseHue, baseChroma) = FloatArray(3).also { ColorUtils.colorToM3HCT(seeds.base, it) }
    // Uno sfondo in bianco e nero resta tale, gli altri hanno sempre un accento riconoscibile.
    val colorful = accentChroma >= 8f
    val p = Tones(accentHue, if (colorful) accentChroma.coerceIn(36f, 64f) else accentChroma)
    val s = Tones(accentHue, if (colorful) 24f else accentChroma)
    val t = Tones((accentHue + 60f) % 360f, if (colorful) 28f else accentChroma)
    val n = Tones(baseHue, baseChroma.coerceAtMost(8f))
    val v = Tones(baseHue, baseChroma.coerceAtMost(12f))
    val e = Tones(25f, 84f)
    return if (dark) {
        darkColorScheme(
            primary = p(80), onPrimary = p(20), primaryContainer = p(30), onPrimaryContainer = p(90),
            inversePrimary = p(40),
            secondary = s(80), onSecondary = s(20), secondaryContainer = s(30), onSecondaryContainer = s(90),
            tertiary = t(80), onTertiary = t(20), tertiaryContainer = t(30), onTertiaryContainer = t(90),
            error = e(80), onError = e(20), errorContainer = e(30), onErrorContainer = e(90),
            background = n(6), onBackground = n(90), surface = n(6), onSurface = n(90),
            surfaceVariant = v(30), onSurfaceVariant = v(80), surfaceTint = p(80),
            inverseSurface = n(90), inverseOnSurface = n(20), outline = v(60), outlineVariant = v(30),
            surfaceDim = n(6), surfaceBright = n(24), surfaceContainerLowest = n(4),
            surfaceContainerLow = n(10), surfaceContainer = n(12), surfaceContainerHigh = n(17),
            surfaceContainerHighest = n(22),
        )
    } else {
        lightColorScheme(
            primary = p(40), onPrimary = p(100), primaryContainer = p(90), onPrimaryContainer = p(10),
            inversePrimary = p(80),
            secondary = s(40), onSecondary = s(100), secondaryContainer = s(90), onSecondaryContainer = s(10),
            tertiary = t(40), onTertiary = t(100), tertiaryContainer = t(90), onTertiaryContainer = t(10),
            error = e(40), onError = e(100), errorContainer = e(90), onErrorContainer = e(10),
            background = n(98), onBackground = n(10), surface = n(98), onSurface = n(10),
            surfaceVariant = v(90), onSurfaceVariant = v(30), surfaceTint = p(40),
            inverseSurface = n(20), inverseOnSurface = n(95), outline = v(50), outlineVariant = v(80),
            surfaceDim = n(87), surfaceBright = n(98), surfaceContainerLowest = n(100),
            surfaceContainerLow = n(96), surfaceContainer = n(94), surfaceContainerHigh = n(92),
            surfaceContainerHighest = n(90),
        )
    }
}
