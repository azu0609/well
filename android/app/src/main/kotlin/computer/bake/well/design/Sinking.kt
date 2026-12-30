package computer.bake.well.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val NavBarHeight = 64.dp

// Fades the bottom `depth` of the content into `color`, for bars to float over.
fun Modifier.sinking(color: Color, depth: Dp) = drawWithContent {
    drawContent()
    val top = size.height - depth.toPx()
    drawRect(
        Brush.verticalGradient(
            0f to color.copy(alpha = 0f),
            0.5f to color.copy(alpha = 0.85f),
            0.8f to color,
            startY = top,
            endY = size.height,
        ),
        Offset(0f, top),
    )
}
