package dev.cornice.launcher.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

val RailWidth = 72.dp
val EdgeWidth = 12.dp
val CornerSize = 28.dp

/** Spessore della cornice sui quattro lati. */
@Immutable
data class FrameInsets(
    val left: Dp = RailWidth,
    val top: Dp = EdgeWidth,
    val right: Dp = EdgeWidth,
    val bottom: Dp = EdgeWidth,
) {
    fun asPadding() = PaddingValues(left, top, right, bottom)
}

/** La cornice attorno al wallpaper: piena ai bordi, con un foro ad angoli arrotondati. */
fun Modifier.wallpaperFrame(color: Color, edges: FrameEdges): Modifier = drawWithCache {
    val insets = edges.insets
    val hole = Rect(
        left = insets.left.toPx(),
        top = insets.top.toPx(),
        right = size.width - insets.right.toPx(),
        bottom = size.height - insets.bottom.toPx(),
    )
    val path = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(0f, 0f, size.width, size.height))
        addRoundRect(RoundRect(hole, CornerRadius(edges.corner.toPx())))
    }
    onDrawBehind { drawPath(path, color) }
}

enum class Edge { Top, Bottom, Right }

/**
 * Un pannello che spunta dal bordo: angoli tondi verso il centro dello schermo e raccordi
 * concavi dove tocca la cornice. I raccordi occupano [flare] ai due lati del contenuto.
 */
class AttachedShape(private val edge: Edge, private val flare: Dp = CornerSize) : Shape {

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { flare.toPx() }
        val length = if (edge == Edge.Right) size.height else size.width
        val depth = if (edge == Edge.Right) size.width else size.height
        val k = r * 0.5523f
        val path = Path()

        // a corre lungo il bordo, b va verso il bordo. Per Edge.Right i due assi si scambiano.
        fun x(a: Float, b: Float) = if (edge == Edge.Right) b else a
        fun y(a: Float, b: Float) = when (edge) {
            Edge.Top -> depth - b
            Edge.Bottom -> b
            Edge.Right -> a
        }
        fun line(a: Float, b: Float) = path.lineTo(x(a, b), y(a, b))
        fun curve(a1: Float, b1: Float, a2: Float, b2: Float, a3: Float, b3: Float) =
            path.cubicTo(x(a1, b1), y(a1, b1), x(a2, b2), y(a2, b2), x(a3, b3), y(a3, b3))

        path.moveTo(x(0f, depth), y(0f, depth))
        curve(k, depth, r, depth - r + k, r, depth - r)
        line(r, r)
        curve(r, r - k, 2 * r - k, 0f, 2 * r, 0f)
        line(length - 2 * r, 0f)
        curve(length - 2 * r + k, 0f, length - r, r - k, length - r, r)
        line(length - r, depth - r)
        curve(length - r, depth - r + k, length - k, depth, length, depth)
        path.close()
        return Outline.Generic(path)
    }
}
