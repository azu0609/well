package dev.well.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

private typealias Raised = SnapshotStateMap<Any, @Composable BoxScope.() -> Unit>

// miuix's glass menus go in the root Box of the page they cover, so a page hosts the ones its
// controls raise, wherever those are, over what it puts behind them to blur.
private class Menus(val backdrop: Backdrop?, val raised: Raised) {
    val veils = mutableStateMapOf<Any, () -> Float>()

    val veil
        get() = veils.values.maxOfOrNull { it() }?.coerceIn(0f, 1f) ?: 0f
}

private val Blur = 24.dp
private const val Wash = 0.5f

private val LocalMenus = staticCompositionLocalOf<Menus?> { null }

private val LocalMenuLayer = staticCompositionLocalOf<Raised?> { null }

// A menu takes outside taps only within the Box it's in, so a page drawn smaller than what can be
// tapped around it, as the sidebar beside the chat, lifts its menus into a layer covering both.
@Stable
class MenuLayer {
    internal val raised: Raised = mutableStateMapOf()
}

@Composable
fun MenuLayer.Lift(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMenuLayer provides raised, content = content)
}

@Composable
fun BoxScope.Raise(layer: MenuLayer) {
    layer.raised.values.forEach { it() }
}

@Composable
fun MenuHost(backdrop: Backdrop?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val layer = LocalMenuLayer.current
    val raised = layer ?: remember { mutableStateMapOf() }
    val menus = remember(backdrop, raised) { Menus(backdrop, raised) }
    val surface = MiuixTheme.colorScheme.surface
    Box(modifier) {
        Box(Modifier.veiled(surface) { menus.veil }, propagateMinConstraints = true) {
            CompositionLocalProvider(LocalMenus provides menus, content = content)
        }
        if (layer == null) raised.values.forEach { it() }
    }
}

// Shows `menu` in the page's MenuHost for as long as this is composed, blurring and washing out
// the page under it by `veil`.
@Composable
fun Menu(veil: () -> Float = { 0f }, menu: @Composable BoxScope.(backdrop: Backdrop?) -> Unit) {
    val menus = LocalMenus.current ?: return
    val current by rememberUpdatedState(menu)
    val currentVeil by rememberUpdatedState(veil)
    DisposableEffect(menus) {
        val key = Any()
        menus.raised[key] = { current(menus.backdrop) }
        menus.veils[key] = { currentVeil() }
        onDispose {
            menus.raised.remove(key)
            menus.veils.remove(key)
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
