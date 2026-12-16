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
import top.yukonga.miuix.kmp.blur.Backdrop

private typealias Raised = SnapshotStateMap<Any, @Composable BoxScope.() -> Unit>

// miuix's glass menus go in the root Box of the page they cover, so a page hosts the ones its
// controls raise, wherever those are, over what it puts behind them to blur.
private class Menus(val backdrop: Backdrop?, val raised: Raised)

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
    Box(modifier) {
        CompositionLocalProvider(LocalMenus provides menus, content = content)
        if (layer == null) raised.values.forEach { it() }
    }
}

// Shows `menu` in the page's MenuHost for as long as this is composed.
@Composable
fun Menu(menu: @Composable BoxScope.(backdrop: Backdrop?) -> Unit) {
    val menus = LocalMenus.current ?: return
    val current by rememberUpdatedState(menu)
    DisposableEffect(menus) {
        val key = Any()
        menus.raised[key] = { current(menus.backdrop) }
        onDispose { menus.raised.remove(key) }
    }
}
