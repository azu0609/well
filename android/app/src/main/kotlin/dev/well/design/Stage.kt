package dev.well.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

private class Stage(val backdrop: LayerBackdrop) {
    val menus = mutableStateMapOf<Any, @Composable BoxScope.() -> Unit>()
    val veils = mutableStateMapOf<Any, () -> Float>()

    val veil
        get() = veils.values.maxOfOrNull { it() }?.coerceIn(0f, 1f) ?: 0f
}

private val Blur = 24.dp
private const val Wash = 0.5f

private val LocalStage = staticCompositionLocalOf<Stage?> { null }

// What sheets and menus blur, wherever they're raised from: the whole window, as they cover it.
internal val StageBackdrop: Backdrop?
    @Composable get() = LocalStage.current?.backdrop

// The window, under all that floats over it. miuix's glass menus take outside taps only within the
// Box they're in, so all are drawn here, over everything; its sheets are drawn over everything
// anyway, by the outermost Scaffold.
@Composable
fun Stage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val backdrop = rememberLayerBackdrop()
    val stage = remember(backdrop) { Stage(backdrop) }
    val surface = MiuixTheme.colorScheme.surface
    Box(modifier) {
        Box(
            Modifier.veiled(surface) { stage.veil }.layerBackdrop(backdrop),
            propagateMinConstraints = true,
        ) {
            CompositionLocalProvider(LocalStage provides stage, content = content)
        }
        stage.menus.values.forEach { it() }
    }
}

// Shows `menu` over the stage for as long as this is composed, blurring and washing out the window
// under it by `veil`.
@Composable
fun Menu(veil: () -> Float = { 0f }, menu: @Composable BoxScope.(backdrop: Backdrop?) -> Unit) {
    val stage = LocalStage.current ?: return
    val current by rememberUpdatedState(menu)
    val currentVeil by rememberUpdatedState(veil)
    DisposableEffect(stage) {
        val key = Any()
        stage.menus[key] = { current(stage.backdrop) }
        stage.veils[key] = { currentVeil() }
        onDispose {
            stage.menus.remove(key)
            stage.veils.remove(key)
        }
    }
}

private fun Modifier.veiled(wash: Color, veil: () -> Float) =
    drawWithContent {
            drawContent()
            drawRect(wash, alpha = Wash * veil())
        }
        .graphicsLayer {
            val blur = Blur.toPx() * veil()
            renderEffect = if (blur > 0f) BlurEffect(blur, blur, TileMode.Clamp) else null
        }
