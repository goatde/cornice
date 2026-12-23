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
import android.R.color as SystemColor
import android.util.SparseIntArray
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cornice.launcher.wallpaper.Seeds
import dev.cornice.launcher.wallpaper.WallpaperPalette

/** Colori presi dallo sfondo. Finché non si conoscono vale la palette di sistema. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CorniceTheme(
    dark: Boolean = isSystemInDarkTheme(),
    /** Il colore che prende il posto dello sfondo, durante la pausa. */
    tint: Int? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val seeds by WallpaperPalette.seeds.collectAsStateWithLifecycle()
    val scheme = remember(seeds, dark, tint, context) {
        if (tint != null) tintedScheme(tint)
        else seeds?.let { colorScheme(it, dark) }
            ?: if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}

/** Una tonalità di cui si sceglie la luminosità, da 0 (nero) a 100 (bianco). */
private class Tones(private val hue: Float, private val chroma: Float) {
    operator fun invoke(tone: Int) = Color(ColorUtils.M3HCTToColor(hue, chroma, tone.toFloat()))
}

/** Le cinque famiglie di tinte di Material 3, ricavate dallo sfondo. */
private class Palette(seeds: Seeds) {
    val p: Tones
    val s: Tones
    val t: Tones
    val n: Tones
    val v: Tones

    init {
        val (accentHue, accentChroma) = FloatArray(3).also { ColorUtils.colorToM3HCT(seeds.accent, it) }
        val (baseHue, baseChroma) = FloatArray(3).also { ColorUtils.colorToM3HCT(seeds.base, it) }
        // Uno sfondo in bianco e nero resta tale, gli altri hanno sempre un accento riconoscibile.
        val colorful = accentChroma >= 8f
        p = Tones(accentHue, if (colorful) accentChroma.coerceIn(36f, 64f) else accentChroma)
        s = Tones(accentHue, if (colorful) 24f else accentChroma)
        t = Tones((accentHue + 60f) % 360f, if (colorful) 28f else accentChroma)
        n = Tones(baseHue, baseChroma.coerceAtMost(8f))
        v = Tones(baseHue, baseChroma.coerceAtMost(12f))
    }
}

/**
 * Gli stessi colori nei nomi della palette di sistema (SystemColor.system_accent1_500 e così via). I widget
 * delle altre app li usano: passati a [android.appwidget.AppWidgetHostView.setColorResources],
 * anche Gmail o Calendario prendono i colori dello sfondo.
 */
fun systemColors(seeds: Seeds): SparseIntArray {
    val palette = Palette(seeds)
    val families = listOf(
        palette.p to SYSTEM_ACCENT1, palette.s to SYSTEM_ACCENT2, palette.t to SYSTEM_ACCENT3,
        palette.n to SYSTEM_NEUTRAL1, palette.v to SYSTEM_NEUTRAL2,
    )
    return SparseIntArray().apply {
        for ((tones, ids) in families) ids.forEachIndexed { i, id -> put(id, tones(SYSTEM_TONES[i]).toArgb()) }
    }
}

/** Le sfumature 0, 10, 50, 100 … 1000 di Android corrispondono a queste luminosità. */
private val SYSTEM_TONES = intArrayOf(100, 99, 95, 90, 80, 70, 60, 50, 40, 30, 20, 10, 0)

private val SYSTEM_ACCENT1 = intArrayOf(
    SystemColor.system_accent1_0, SystemColor.system_accent1_10, SystemColor.system_accent1_50, SystemColor.system_accent1_100,
    SystemColor.system_accent1_200, SystemColor.system_accent1_300, SystemColor.system_accent1_400, SystemColor.system_accent1_500,
    SystemColor.system_accent1_600, SystemColor.system_accent1_700, SystemColor.system_accent1_800, SystemColor.system_accent1_900,
    SystemColor.system_accent1_1000,
)
private val SYSTEM_ACCENT2 = intArrayOf(
    SystemColor.system_accent2_0, SystemColor.system_accent2_10, SystemColor.system_accent2_50, SystemColor.system_accent2_100,
    SystemColor.system_accent2_200, SystemColor.system_accent2_300, SystemColor.system_accent2_400, SystemColor.system_accent2_500,
    SystemColor.system_accent2_600, SystemColor.system_accent2_700, SystemColor.system_accent2_800, SystemColor.system_accent2_900,
    SystemColor.system_accent2_1000,
)
private val SYSTEM_ACCENT3 = intArrayOf(
    SystemColor.system_accent3_0, SystemColor.system_accent3_10, SystemColor.system_accent3_50, SystemColor.system_accent3_100,
    SystemColor.system_accent3_200, SystemColor.system_accent3_300, SystemColor.system_accent3_400, SystemColor.system_accent3_500,
    SystemColor.system_accent3_600, SystemColor.system_accent3_700, SystemColor.system_accent3_800, SystemColor.system_accent3_900,
    SystemColor.system_accent3_1000,
)
private val SYSTEM_NEUTRAL1 = intArrayOf(
    SystemColor.system_neutral1_0, SystemColor.system_neutral1_10, SystemColor.system_neutral1_50, SystemColor.system_neutral1_100,
    SystemColor.system_neutral1_200, SystemColor.system_neutral1_300, SystemColor.system_neutral1_400, SystemColor.system_neutral1_500,
    SystemColor.system_neutral1_600, SystemColor.system_neutral1_700, SystemColor.system_neutral1_800, SystemColor.system_neutral1_900,
    SystemColor.system_neutral1_1000,
)
private val SYSTEM_NEUTRAL2 = intArrayOf(
    SystemColor.system_neutral2_0, SystemColor.system_neutral2_10, SystemColor.system_neutral2_50, SystemColor.system_neutral2_100,
    SystemColor.system_neutral2_200, SystemColor.system_neutral2_300, SystemColor.system_neutral2_400, SystemColor.system_neutral2_500,
    SystemColor.system_neutral2_600, SystemColor.system_neutral2_700, SystemColor.system_neutral2_800, SystemColor.system_neutral2_900,
    SystemColor.system_neutral2_1000,
)

/** Tutto lo sfondo di un colore acceso. Testi e anello vanno all'estremo opposto, per leggersi da lontano. */
fun tintedScheme(color: Int): ColorScheme {
    val tone = FloatArray(3).also { ColorUtils.colorToM3HCT(color, it) }[2]
    val seeds = Seeds(color, color)
    val p = Palette(seeds).p
    val n = Palette(seeds).n
    val light = tone >= 50f
    return colorScheme(seeds, dark = !light).copy(
        surfaceContainerLowest = Color(color),
        primary = p(if (light) 15 else 95),
        onPrimary = p(if (light) 95 else 15),
        primaryContainer = p(if (light) 92 else 20),
        onPrimaryContainer = p(if (light) 10 else 95),
        onSurface = n(if (light) 5 else 100),
        onSurfaceVariant = n(if (light) 15 else 95),
    )
}

/** I ruoli e le luminosità di Material 3, con le tinte dello sfondo. */
fun colorScheme(seeds: Seeds, dark: Boolean): ColorScheme {
    val (p, s, t, n, v) = Palette(seeds).let { listOf(it.p, it.s, it.t, it.n, it.v) }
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
