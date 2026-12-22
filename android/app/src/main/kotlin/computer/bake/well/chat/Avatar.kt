package computer.bake.well.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.design.hueColor
import computer.bake.well.text.stem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Ring = 2.5.dp
private val Gap = 1.5.dp
private const val Full = 0.85f

@Composable
fun Avatar(
    session: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    ring: Float? = null,
    ringMark: Float? = null,
) {
    val color = hueColor(hue(session))
    if (ring == null) {
        Monogram(session, color, modifier, size)
        return
    }
    val colors = MiuixTheme.colorScheme
    val sweep by animateFloatAsState(ring.coerceIn(0f, 1f), label = "context")
    Box(
        modifier.size(size).drawBehind {
            val width = Ring.toPx()
            val radius = this.size.minDimension / 2 - width / 2
            val arc = Size(radius * 2, radius * 2)
            val at =
                Offset(
                    (this.size.width - arc.width) / 2,
                    (this.size.height - arc.height) / 2,
                )
            val style = Stroke(width, cap = StrokeCap.Round)
            drawArc(
                colors.onSurfaceVariantSummary.copy(alpha = 0.25f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = at,
                size = arc,
                style = style,
            )
            if (sweep > 0f)
                rotate(-90f) {
                    drawArc(
                        if (sweep >= Full) colors.error else colors.primary,
                        startAngle = 0f,
                        sweepAngle = sweep * 360f,
                        useCenter = false,
                        topLeft = at,
                        size = arc,
                        style = style,
                    )
                }
            if (ringMark != null)
                rotate(ringMark * 360f) {
                    drawLine(
                        colors.onSurface,
                        Offset(center.x, 0f),
                        Offset(center.x, width),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
        },
        contentAlignment = Alignment.Center,
    ) {
        Monogram(session, color, Modifier, size - (Ring + Gap) * 2)
    }
}

@Composable
private fun Monogram(session: String, color: Color, modifier: Modifier, size: Dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.18f), color))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initials(stem(session)),
            color = Color.White,
            fontSize = (size.value * 0.36f).sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

fun initials(name: String): String =
    name
        .split('-', '_', ' ', '.')
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.take(1) }
        .uppercase()
        .ifEmpty { "?" }

fun hue(session: String): Int {
    var hash = 0xcbf29ce484222325uL
    for (byte in session.encodeToByteArray()) {
        hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
    }
    return 1 + (hash % 6uL).toInt()
}
