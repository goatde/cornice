package dev.cornice.launcher.wallpaper

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.pow

/** I due colori da cui nasce il tema: [accent] è il più vivo dello sfondo, [base] il più diffuso. */
data class Seeds(val accent: Int, val base: Int)

private const val HUES = 24
private const val GRAY = 0.012

/** Ricava i [Seeds] dai pixel ARGB di una miniatura. null se non ce n'è nessuno opaco. */
fun extractSeeds(pixels: IntArray): Seeds? {
    // Una fascia per tonalità più una, l'ultima, per i grigi.
    val population = Array(HUES + 1) { Mean() }
    val vividness = Array(HUES) { Mean() }
    for (color in pixels) {
        if (color ushr 24 < 128) continue
        val (a, b) = oklabAxes(color)
        val chroma = hypot(a, b)
        if (chroma < GRAY) {
            population[HUES].add(color, 1.0)
            continue
        }
        val hue = ((atan2(b, a) / (2 * PI) + 1) * HUES).toInt() % HUES
        population[hue].add(color, 1.0)
        // Al quadrato: un sole rosso piccolo vince su tanto beige, pochi pixel sparsi no.
        vividness[hue].add(color, chroma * chroma)
    }
    val base = population.maxBy { it.weight }.takeIf { it.weight > 0 } ?: return null
    // Con le fasce vicine, per non spezzare un colore che cade a cavallo di due.
    val best = (0 until HUES).maxBy { hue ->
        vividness[hue].weight + (vividness[(hue + 1) % HUES].weight + vividness[(hue + HUES - 1) % HUES].weight) / 2
    }
    val accent = vividness[best].takeIf { it.weight > 0 } ?: base
    return Seeds(accent.color(), base.color())
}

private class Mean {
    var weight = 0.0
        private set
    private var r = 0.0
    private var g = 0.0
    private var b = 0.0

    fun add(color: Int, by: Double) {
        weight += by
        r += by * (color shr 16 and 0xFF)
        g += by * (color shr 8 and 0xFF)
        b += by * (color and 0xFF)
    }

    fun color(): Int =
        (0xFF shl 24) or ((r / weight).toInt() shl 16) or ((g / weight).toInt() shl 8) or (b / weight).toInt()
}

/** Gli assi di colore di Oklab, dove la distanza dal centro è quanto un colore appare vivo. */
private fun oklabAxes(color: Int): Pair<Double, Double> {
    val r = linear[color shr 16 and 0xFF]
    val g = linear[color shr 8 and 0xFF]
    val b = linear[color and 0xFF]
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return (1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s) to
        (0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)
}

private val linear = DoubleArray(256) {
    val c = it / 255.0
    if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}
