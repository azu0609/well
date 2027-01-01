package computer.bake.well.composer

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import computer.bake.well.R
import computer.bake.well.design.Readable
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Margin = 36.dp
private val Clearance = 48.dp
private val Aside = 24.dp
private val Fade = 56.dp
private val CaretWidth = 2.5.dp
private val CaretGap = 3.dp

private const val MostLines = 5
private const val WetCharacters = 5f

private val PenSpring = spring<Float>(stiffness = 90f)
private val RiseSpring = spring<Float>(stiffness = 200f)

@Composable
internal fun Verse(
    text: String,
    draft: String,
    arcs: Arcs,
    voice: FloatState,
    flow: FloatState,
    modifier: Modifier = Modifier,
) {
    val pen = remember(arcs) { Animatable(0f) }
    LaunchedEffect(pen, text.length) {
        pen.animateTo(if (text.isEmpty()) 0f else text.length + WetCharacters, PenSpring)
    }

    val density = LocalDensity.current
    val column =
        with(density) { minOf(arcs.width, Readable.toPx()) - 2 * Margin.toPx() }
            .roundToInt()
            .coerceAtLeast(1)
    val constraints = Constraints.fixedWidth(column)
    val measurer = rememberTextMeasurer()
    val styles = MiuixTheme.textStyles
    val short =
        styles.title4.copy(
            fontSize = 28.sp,
            lineHeight = 42.sp,
            fontWeight = FontWeight.Normal,
            // Keeps earlier lines from rewrapping as words arrive.
            lineBreak = LineBreak.Simple,
        )
    val long = short.copy(fontSize = 20.sp, lineHeight = 31.sp)
    var rambling by remember(arcs) { mutableStateOf(false) }
    if (!rambling && measurer.measure(text, short, constraints = constraints).lineCount > MostLines)
        rambling = true

    val colors = MiuixTheme.colorScheme
    val faint = colors.onSurfaceVariantSummary
    val prompt = measurer.measure(stringResource(R.string.speak_now), short)
    val before =
        measurer.measure(
            draft.trim().replace('\n', ' '),
            styles.body2,
            overflow = TextOverflow.StartEllipsis,
            maxLines = 1,
            constraints = constraints,
        )
    val ceiling = WindowInsets.statusBars.getTop(density).toFloat()

    Crossfade(rambling, modifier) { small ->
        val words = measurer.measure(text, if (small) long else short, constraints = constraints)
        val floor: Float
        val top: Float
        with(density) {
            floor = arcs.crown - arcs.thickness / 2f - Clearance.toPx()
            top =
                minOf(arcs.height / 3f, floor - 3 * short.lineHeight.toPx())
                    .coerceAtLeast(ceiling + Fade.toPx())
        }
        val rise by
            animateFloatAsState((top + words.size.height - floor).coerceAtLeast(0f), RiseSpring)
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            }
        ) {
            translate((arcs.width - column) / 2f, top - rise) {
                drawText(before, faint, Offset(0f, -Aside.toPx() - before.size.height), 0.6f)
                if (pen.value < 1f)
                    drawText(prompt, faint, Offset(3 * CaretGap.toPx(), 0f), 1f - pen.value)
                write(words, colors.onSurface, pen.value)
                caret(words, colors.primary, pen.value, breath(voice.floatValue, flow.floatValue))
            }
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black),
                    startY = ceiling,
                    endY = ceiling + Fade.toPx(),
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

private fun DrawScope.write(words: TextLayoutResult, ink: Color, pen: Float) {
    val length = words.layoutInput.text.length
    val dry = (pen - WetCharacters).toInt().coerceIn(0, length)
    if (dry == length) return drawText(words, ink)
    clipPath(words.getPathForRange(0, dry)) { drawText(words, ink) }
    for (at in dry until ceil(pen).toInt().coerceIn(dry, length)) {
        val box = words.getBoundingBox(at)
        clipRect(box.left, box.top, box.right, box.bottom) {
            drawText(words, ink, alpha = ((pen - at) / WetCharacters).coerceIn(0f, 1f))
        }
    }
}

private fun DrawScope.caret(words: TextLayoutResult, color: Color, pen: Float, alpha: Float) {
    val length = words.layoutInput.text.length
    val at = pen.toInt().coerceIn(0, length)
    val next = (at + 1).coerceAtMost(length)
    val line = words.getLineForOffset(at)
    val here = words.getHorizontalPosition(at, true)
    val x =
        if (words.getLineForOffset(next) != line) here
        else lerp(here, words.getHorizontalPosition(next, true), pen.mod(1f))
    val em = words.layoutInput.style.fontSize.toPx()
    val width = CaretWidth.toPx()
    val gap = CaretGap.toPx()
    val rtl = words.getParagraphDirection(at) == ResolvedTextDirection.Rtl
    drawRoundRect(
        color,
        Offset(if (rtl) x - gap - width else x + gap, words.getLineBaseline(line) - 0.92f * em),
        Size(width, 1.08f * em),
        CornerRadius(width / 2f),
        alpha = alpha,
    )
}

private fun breath(voice: Float, flow: Float): Float {
    val quiet = 1f - (voice * 3f).coerceAtMost(1f)
    return 1f - 0.7f * quiet * (0.5f - 0.5f * cos(flow * 1.8f * PI.toFloat()))
}
