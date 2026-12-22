package dev.cornice.launcher.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import kotlin.math.sqrt

/**
 * L'icona ridotta a una sagoma bianca da colorare con il tema. Usa il livello monocromatico se
 * l'app ce l'ha, altrimenti lo ricava staccando il disegno dal colore di fondo.
 */
fun Drawable.toGlyph(size: Int): Bitmap {
    val layers = this as? AdaptiveIconDrawable
    layers?.monochrome?.let { mono ->
        val bitmap = render(size, size / 4, mono.mutate())
        // Un livello vuoto o tutto pieno non è una sagoma: meglio ricavarla.
        val alpha = IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
            .map { it ushr 24 }
        if (alpha.count { it > OPAQUE } in (alpha.size / 50)..(alpha.size * 9 / 10)) {
            return bitmap.mapPixels(size) { pixels -> IntArray(pixels.size) { pixels[it] ushr 24 } }
        }
    }
    // I livelli interi, senza la maschera del produttore: la forma la dà la piastrella.
    val bitmap = if (layers != null) {
        render(size, size / 4, layers.background, layers.foreground)
    } else {
        render(size, -size / 8, this)
    }
    return bitmap.mapPixels(size) { glyphAlpha(it, size) }
}

/** [outset] allarga il disegno oltre i bordi: i livelli adattivi sono 1,5 volte la parte visibile. */
private fun render(size: Int, outset: Int, vararg layers: Drawable?): Bitmap {
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    layers.filterNotNull().forEach { layer ->
        val before = layer.copyBounds()
        layer.setBounds(-outset, -outset, size + outset, size + outset)
        layer.draw(canvas)
        layer.bounds = before
    }
    return bitmap
}

private fun Bitmap.mapPixels(size: Int, alphaOf: (IntArray) -> IntArray): Bitmap {
    val pixels = IntArray(size * size)
    getPixels(pixels, 0, size, 0, 0, size, size)
    val alpha = alphaOf(pixels)
    for (i in pixels.indices) pixels[i] = (alpha[i] shl 24) or 0xFFFFFF
    setPixels(pixels, 0, size, 0, 0, size, size)
    return this
}

private const val OPAQUE = 128
private const val FLAT = 24f

/**
 * Opacità (0-255) della sagoma, da pixel ARGB. Un logo senza fondo resta com'è. Con un fondo
 * pieno conta quanto ogni pixel si allontana dal colore che corre lungo il bordo.
 */
fun glyphAlpha(pixels: IntArray, size: Int): IntArray {
    val alpha = IntArray(pixels.size) { pixels[it] ushr 24 }
    if (coverage(alpha, size) < 0.7f) return alpha

    val plate = edgeColor(pixels, alpha, size) ?: return alpha
    val distance = FloatArray(pixels.size) { i ->
        if (alpha[i] <= OPAQUE) 0f else {
            val r = (pixels[i] shr 16 and 0xFF) - (plate shr 16 and 0xFF)
            val g = (pixels[i] shr 8 and 0xFF) - (plate shr 8 and 0xFF)
            val b = (pixels[i] and 0xFF) - (plate and 0xFF)
            sqrt((r * r + g * g + b * b).toFloat())
        }
    }
    // Il 98° percentile dei pixel pieni, così pochi pixel estremi non spengono tutto il resto.
    val solid = FloatArray(alpha.count { it > OPAQUE })
    var next = 0
    for (i in distance.indices) if (alpha[i] > OPAQUE) solid[next++] = distance[i]
    solid.sort()
    val strongest = solid[((solid.size - 1) * 0.98f).toInt()]
    if (strongest < FLAT) return alpha
    return IntArray(pixels.size) { i ->
        val contrast = ((distance[i] / strongest - 0.15f) / 0.5f).coerceIn(0f, 1f)
        (alpha[i] * contrast).toInt()
    }
}

/** Quanto è pieno il rettangolo che contiene il disegno: un cerchio arriva a 0,78. */
private fun coverage(alpha: IntArray, size: Int): Float {
    val solid = alpha.indices.filter { alpha[it] > OPAQUE }
    if (solid.isEmpty()) return 0f
    val width = solid.maxOf { it % size } - solid.minOf { it % size } + 1
    val height = solid.last() / size - solid.first() / size + 1
    return solid.size / (width * height).toFloat()
}

/** Il colore più comune tra i pixel opachi vicini al contorno. */
private fun edgeColor(pixels: IntArray, alpha: IntArray, size: Int): Int? {
    val reach = (size / 14).coerceAtLeast(1)
    fun outside(x: Int, y: Int) =
        x !in 0 until size || y !in 0 until size || alpha[y * size + x] <= OPAQUE

    val bins = HashMap<Int, IntArray>()
    for (y in 0 until size) for (x in 0 until size) {
        if (outside(x, y)) continue
        if (!outside(x - reach, y) && !outside(x + reach, y) &&
            !outside(x, y - reach) && !outside(x, y + reach)
        ) continue
        val c = pixels[y * size + x]
        val key = (c shr 12 and 0xF00) or (c shr 8 and 0xF0) or (c shr 4 and 0xF)
        val sum = bins.getOrPut(key) { IntArray(4) }
        sum[0]++
        sum[1] += c shr 16 and 0xFF
        sum[2] += c shr 8 and 0xFF
        sum[3] += c and 0xFF
    }
    val top = bins.values.maxByOrNull { it[0] } ?: return null
    return (top[1] / top[0] shl 16) or (top[2] / top[0] shl 8) or (top[3] / top[0])
}
