package computer.bake.well.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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

// TODO: use Modifier.enableUserInteraction here once Compose ships it (absent in 1.13.0). It also
// blocks focus, so `modal` could likely drop its focus trap, and Shift+Tab would wrap.
// Counts the modals over some content, to hide it from accessibility services beneath them.
internal class Cover {
    var modals by mutableIntStateOf(0)
}

internal val LocalCover = staticCompositionLocalOf<Cover?> { null }

internal fun Modifier.beneath(cover: Cover) =
    then(if (cover.modals > 0) Modifier.clearAndSetSemantics {} else Modifier)

@Composable
internal fun CoverBeneath() {
    val cover = LocalCover.current ?: return
    DisposableEffect(cover) {
        cover.modals++
        onDispose { cover.modals-- }
    }
}

private val Blur = 24.dp
private const val Wash = 0.5f

private val LocalStage = staticCompositionLocalOf<Stage?> { null }

internal val StageBackdrop: Backdrop?
    @Composable get() = LocalStage.current?.backdrop

// miuix's glass menus take outside taps only within their own Box, so all menus render here.
@Composable
fun Stage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val backdrop = rememberLayerBackdrop()
    val stage = remember(backdrop) { Stage(backdrop) }
    val cover = remember { Cover() }
    val surface = MiuixTheme.colorScheme.surface
    CompositionLocalProvider(LocalStage provides stage, LocalCover provides cover) {
        Box(modifier) {
            Box(
                Modifier.veiled(surface) { stage.veil }.layerBackdrop(backdrop).beneath(cover),
                propagateMinConstraints = true,
                content = { content() },
            )
            stage.menus.forEach { (key, menu) -> key(key) { menu() } }
        }
    }
}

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

// miuix draws sheets in the same window, so while shown, hide what's beneath from accessibility
// services and trap keyboard focus inside, giving it back to `opener` afterward. On touch, focus
// stays on the container, or `first` if given, until a key moves it in.
@Composable
fun Modifier.modal(
    shown: Boolean,
    opener: FocusRequester?,
    first: FocusRequester? = null,
    last: FocusRequester? = null,
    onDismiss: () -> Unit,
): Modifier {
    val self = remember { FocusRequester() }
    val home = first ?: self
    val focus = LocalFocusManager.current
    val input = LocalInputModeManager.current
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    var handing by remember { mutableStateOf(false) }
    var back by remember { mutableStateOf(false) }
    var fresh by remember { mutableStateOf(false) }
    val holding = { held && input.inputMode == InputMode.Keyboard }
    if (shown) CoverBeneath()
    LaunchedEffect(shown) {
        if (shown) {
            held = true
            fresh = false
            // The focus target may not exist until a frame after shown.
            repeat(10) {
                if (home.requestFocus(FocusDirection.Enter)) return@LaunchedEffect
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
            if (!shown || !held || handing) return@onFocusChanged
            when {
                it.isFocused && holding() ->
                    scope.launch {
                        handing = true
                        if (back && last != null) last.requestFocus()
                        else focus.moveFocus(FocusDirection.Next)
                        handing = false
                        back = false
                    }
                !it.hasFocus -> scope.launch { home.requestFocus(FocusDirection.Enter) }
            }
        }
        .focusProperties {
            onExit = {
                if (holding() && requestedFocusDirection != FocusDirection.Exit) {
                    cancelFocusChange()
                    if (requestedFocusDirection == FocusDirection.Next) self.requestFocus()
                }
            }
        }
        // The key that opened this may still be held, and its repeats would press whatever has
        // focus.
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) {
                if (it.nativeKeyEvent.repeatCount == 0) fresh = true
                if (it.key == Key.Tab) back = it.isShiftPressed
            }
            !fresh
        }
        // Compose consumes Escape as clear-focus, so handle it here before it becomes Back.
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
