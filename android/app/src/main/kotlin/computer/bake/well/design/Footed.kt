package computer.bake.well.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

// `backdrop` is the body beneath, for glass over it.
class Foot internal constructor(val backdrop: Backdrop)

// Floats `foot` over the bottom of `body`, which fades away and blurs beneath it while `under`.
// `room` is how much of the body's bottom the foot covers.
@Composable
fun Footed(
    foot: (@Composable Foot.() -> Unit)?,
    under: Boolean,
    surface: Color = MiuixTheme.colorScheme.background,
    body: @Composable (viewport: Modifier, room: Dp) -> Unit,
) {
    if (foot == null)
        return body(
            Modifier,
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
        )
    val layer = rememberLayerBackdrop { drawRect(surface) }
    var height by remember { mutableIntStateOf(0) }
    Box {
        body(
            Modifier.masked {
                    val fade = height.coerceAtLeast(1)
                    Brush.verticalGradient(
                        0f to Color.Black,
                        1f to Color.Transparent,
                        startY = size.height - fade,
                        endY = size.height,
                    )
                }
                .layerBackdrop(layer),
            with(LocalDensity.current) { height.toDp() },
        )
        Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { height = it.height }) {
            FootBand(layer, under, surface, Modifier.matchParentSize())
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = 12.dp, top = 12.dp, end = 12.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .padding(bottom = 16.dp)
            ) {
                Foot(layer).foot()
            }
        }
    }
}

@Composable
internal fun FootBand(layer: LayerBackdrop, shown: Boolean, shade: Color, modifier: Modifier) {
    val scrim =
        remember(shade) {
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.1f to shade.copy(alpha = 0.05f),
                0.25f to shade.copy(alpha = 0.16f),
                0.5f to shade.copy(alpha = 0.32f),
                0.75f to shade.copy(alpha = 0.44f),
                1f to shade.copy(alpha = 0.50f),
            )
        }
    val colors =
        BlurDefaults.blurColors(
            blendColors = remember(shade) { listOf(BlendColorEntry(shade.copy(alpha = 0.2f))) }
        )
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(100, easing = LinearEasing))
    Box(
        modifier
            .graphicsLayer { this.alpha = alpha }
            .masked { Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black) }
            .progressiveTextureBlur(
                backdrop = layer,
                shape = RectangleShape,
                gradient = ProgressiveBlur.Bottom.copy(curve = 0.25f),
                blurRadius = GlassBottomSheetDefaults.ProgressiveBlurRadius.value,
                colors = colors,
                enabled = alpha > 0f,
            )
            .drawBehind { drawRect(scrim) }
    )
}

private fun Modifier.masked(mask: DrawScope.() -> Brush) =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(mask(), blendMode = BlendMode.DstIn)
        }
