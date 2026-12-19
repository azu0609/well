package dev.well.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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
    CompositionLocalProvider(LocalStage provides stage) {
        Box(modifier) {
            Box(
                Modifier.veiled(surface) { stage.veil }.layerBackdrop(backdrop),
                propagateMinConstraints = true,
                content = { content() },
            )
            stage.menus.values.forEach { it() }
        }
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

// miuix draws sheets and menus in the window with the page, not in windows of their own, so a
// keyboard's focus would wander out from them and stay behind when they go. While `shown`, this
// holds it within, so keys come to them, Escape dismissing; from a keyboard, it takes it in onto
// the
// first thing, keeps it going round, and gives it back to `opener`, what it was opened from, after.
// From a touch, it holds it on the whole, showing on nothing in it, till a key moves it in.
// Shift+Tab from the first thing goes round to `last`, if it can be told.
@Composable
fun Modifier.modal(
    shown: Boolean,
    opener: FocusRequester?,
    last: FocusRequester? = null,
    onDismiss: () -> Unit,
): Modifier {
    val self = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val input = LocalInputModeManager.current
    val scope = rememberCoroutineScope()
    // Both read as focus moves, not as composed: it lets go before giving focus back, and doesn't
    // pull focus back in while handing it on, which, with nothing in it to take it, clears it.
    var held by remember { mutableStateOf(false) }
    var handing by remember { mutableStateOf(false) }
    var back by remember { mutableStateOf(false) }
    val holding = { held && input.inputMode == InputMode.Keyboard }
    LaunchedEffect(shown) {
        if (shown) {
            held = true
            // What it's drawn on comes in a frame or so after it's shown.
            repeat(10) {
                if (self.requestFocus(FocusDirection.Enter)) return@LaunchedEffect
                withFrameNanos {}
            }
            held = false
        } else if (held) {
            held = false
            if (input.inputMode == InputMode.Keyboard) opener?.requestFocus()
        }
    }
    return focusRequester(self)
        .onFocusChanged {
            if (!held || handing) return@onFocusChanged
            when {
                // Focus on the whole, as when taken in or Shift+Tabbed back to, goes on to the
                // first thing in it, in Tab's order.
                it.isFocused && holding() ->
                    scope.launch {
                        handing = true
                        if (back && last != null) last.requestFocus()
                        else focus.moveFocus(FocusDirection.Next)
                        handing = false
                        back = false
                    }
                // As when what had it goes, as a page of a sheet does, clearing focus as it does.
                !it.hasFocus -> scope.launch { self.requestFocus(FocusDirection.Enter) }
            }
        }
        // Moves out are held back, Tab's coming round to the start; a clear, as of what a covered
        // page had, is let be.
        .focusProperties {
            onExit = {
                if (holding() && requestedFocusDirection != FocusDirection.Exit) {
                    cancelFocusChange()
                    if (requestedFocusDirection == FocusDirection.Next) self.requestFocus()
                }
            }
        }
        .onPreviewKeyEvent {
            if (it.key == Key.Tab && it.type == KeyEventType.KeyDown) back = it.isShiftPressed
            false
        }
        // Compose takes Escape to clear focus, which is held, so it never comes back as Back.
        .onKeyEvent {
            (it.key == Key.Escape).also { escape ->
                if (escape && it.type == KeyEventType.KeyDown) onDismiss()
            }
        }
        .focusTarget()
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
