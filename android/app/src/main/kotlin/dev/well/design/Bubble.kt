package dev.well.design

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

val TailWidth = 6.dp

// A chat bubble, its tail, when it has one, curling out of its bottom corner on the side of whoever
// spoke, into the room left beside it.
class BubbleShape(private val mine: Boolean, private val tail: Boolean) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val (w, h) = size
        val r = minOf(with(density) { 17.dp.toPx() }, h / 2)
        val t = with(density) { TailWidth.toPx() }
        val path = Path()
        path.moveTo(r, 0f)
        path.lineTo(w - r, 0f)
        path.arcTo(Rect(w - 2 * r, 0f, w, 2 * r), 270f, 90f, false)
        path.lineTo(w, h - r)
        path.arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
        if (tail) {
            path.lineTo(-t, h)
            path.cubicTo(-t / 3, h - t / 3, 0f, h - t, 0f, h - 2.5f * t)
        } else {
            path.lineTo(r, h)
            path.arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90f, 90f, false)
        }
        path.lineTo(0f, r)
        path.arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false)
        path.close()
        if (mine)
            path.transform(
                Matrix().apply {
                    translate(w, 0f)
                    scale(-1f, 1f)
                }
            )
        return Outline.Generic(path)
    }
}
