package computer.bake.well.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem

private val Gap = 8.dp
private val Motion = spring<Float>(stiffness = 600f)
private const val Fade = 0.2f

@Stable
class ContextMenuState internal constructor(internal val layer: GraphicsLayer) {
    internal val lift = Animatable(0f)
    internal var placed: LayoutCoordinates? = null

    internal var bounds by mutableStateOf(Rect.Zero)
        private set

    internal var press by mutableStateOf(Rect.Zero)
        private set

    internal var open by mutableStateOf(false)
        private set

    val interactions: MutableInteractionSource = Holding(MutableInteractionSource()) { open }

    internal val lifted by derivedStateOf { open || lift.value > 0f }

    // The lifted copy fades only while the stage is sharp, so just what covers the bars seems to.
    internal val solid
        get() = (lift.value / Fade).coerceIn(0f, 1f)

    internal val veil
        get() = ((lift.value - Fade) / (1f - Fade)).coerceIn(0f, 1f)

    fun open(at: Offset = Offset.Zero) {
        val trigger = placed ?: return
        track(trigger)
        press = Rect(trigger.localToWindow(at), Size.Zero)
        open = true
    }

    internal fun track(trigger: LayoutCoordinates) {
        bounds = Rect(trigger.positionInWindow(), trigger.size.toSize())
    }

    internal fun close() {
        open = false
    }
}

// Keeps the trigger looking pressed until its menu closes, even once the finger is up.
private class Holding(
    private val source: MutableInteractionSource,
    private val held: () -> Boolean,
) : MutableInteractionSource by source {
    override suspend fun emit(interaction: Interaction) {
        if (interaction is PressInteraction.Release || interaction is PressInteraction.Cancel)
            snapshotFlow(held).first { !it }
        source.emit(interaction)
    }
}

@Composable
fun rememberContextMenuState(): ContextMenuState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { ContextMenuState(layer) }
}

fun Modifier.contextMenuTrigger(state: ContextMenuState) =
    onGloballyPositioned {
            state.placed = it
            if (state.lifted) state.track(it)
        }
        .drawWithContent {
            if (state.lifted) state.layer.record { this@drawWithContent.drawContent() }
            if (state.solid < 1f) drawContent()
        }

// The veil blurs the whole stage, so the trigger is drawn above it instead. `plate` styles it
// there, for triggers that have no background of their own.
@Composable
fun ContextMenu(
    state: ContextMenuState,
    items: List<DropdownItem>,
    plate: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
) {
    LaunchedEffect(state.open) { state.lift.animateTo(if (state.open) 1f else 0f, Motion) }
    Menu(veil = { state.veil }) { backdrop ->
        if (state.lifted) Lifted(state, plate)
        GlassPopup(
            show = state.open,
            onDismissRequest = state::close,
            modifier = Modifier.modal(state.open, null, onDismiss = state::close),
            anchorBounds = anchor(state, items.size),
            backdrop = backdrop,
            horizontalAlignment = alignment,
        ) {
            items.forEach { item ->
                GlassPopupItem(
                    item.text,
                    onClick = {
                        state.close()
                        item.onClick?.invoke()
                    },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.Lifted(state: ContextMenuState, plate: Modifier) {
    val size = with(LocalDensity.current) { state.bounds.size.toDpSize() }
    Box(
        Modifier.align(AbsoluteAlignment.TopLeft)
            .absoluteOffset { state.bounds.topLeft.round() }
            .size(size)
            .graphicsLayer { alpha = state.solid }
            .then(plate)
            .drawBehind { drawLayer(state.layer) }
    )
}

@Composable
private fun anchor(state: ContextMenuState, items: Int): Rect {
    val window = LocalWindowInfo.current.containerSize
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return with(LocalDensity.current) {
        val beside = state.bounds.beside(Gap.toPx())
        val menu =
            GlassPopupDefaults.ItemMinHeight * items + GlassPopupDefaults.ContentPaddingVertical * 2
        val room = (menu + GlassPopupDefaults.SafeMargin).toPx()
        val below = window.height - insets.getBottom(this) - beside.top
        val above = beside.bottom - insets.getTop(this)
        if (maxOf(below, above) >= room) beside else state.press
    }
}

// GlassPopup covers its anchor, hanging from its top or standing on its bottom. Swapping the two
// makes it hang below the trigger or stand above it instead.
private fun Rect.beside(gap: Float) = Rect(left, bottom + gap, right, top - gap)
