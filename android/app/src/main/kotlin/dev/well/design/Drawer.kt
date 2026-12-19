package dev.well.design

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.separatingVerticalHingeBounds
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.window.core.layout.WindowSizeClass.Companion.HEIGHT_DP_MEDIUM_LOWER_BOUND
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_EXPANDED_LOWER_BOUND
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.DividerDefaults
import top.yukonga.miuix.kmp.basic.VerticalDivider
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.gesture.PredictiveBackHandler
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class DrawerValue {
    Closed,
    Open,
}

private val Motion = spring<Float>(dampingRatio = 0.9f, stiffness = 500f)

@Stable
class DrawerState internal constructor(private val scope: CoroutineScope) {
    internal val anchored = AnchoredDraggableState(DrawerValue.Closed)

    val isOpen: Boolean
        get() =
            anchored.currentValue == DrawerValue.Open || anchored.targetValue == DrawerValue.Open

    fun open() = settle(DrawerValue.Open)

    fun close() = settle(DrawerValue.Closed)

    private fun settle(value: DrawerValue) {
        scope.launch { anchored.animateTo(value, Motion) }
    }
}

@Composable
fun rememberDrawerState(): DrawerState {
    val scope = rememberCoroutineScope()
    return remember { DrawerState(scope) }
}

// Where a wide window keeps the sidebar beside the content: left of the fold, when one splits it.
class Dock(val width: Dp, val seam: Dp)

@Composable
fun currentDock(): Dock? {
    val window = currentWindowAdaptiveInfoV2()
    val hinge = window.windowPosture.separatingVerticalHingeBounds.firstOrNull()
    val size = window.windowSizeClass
    return when {
        hinge != null ->
            with(LocalDensity.current) {
                Dock(hinge.left.toDp(), max(hinge.width.toDp(), DividerDefaults.Thickness))
            }
        size.isWidthAtLeastBreakpoint(WIDTH_DP_EXPANDED_LOWER_BOUND) &&
            size.isHeightAtLeastBreakpoint(HEIGHT_DP_MEDIUM_LOWER_BOUND) ->
            Dock(360.dp, DividerDefaults.Thickness)
        else -> null
    }
}

// The drawer's state only moves layers around visually, so input, focus and semantics of whichever
// pane is inactive have to be shut off explicitly here. Given a `dock`, both stay in place, side by
// side.
@Composable
fun Drawer(
    state: DrawerState,
    sidebar: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    dock: Dock? = null,
    blur: () -> Dp = { 0.dp },
    content: @Composable BoxScope.() -> Unit,
) {
    val anchored = state.anchored
    val open = state.isOpen && dock == null
    val focusManager = LocalFocusManager.current
    LaunchedEffect(open) { focusManager.clearFocus() }
    val sidebarFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val surface = MiuixTheme.colorScheme.surface
    val dim = MiuixTheme.colorScheme.surfaceContainerHighest
    val corner = rememberNavSystemCornerRadius()
    val fling = AnchoredDraggableDefaults.flingBehavior(anchored)
    val spill = remember(fling) { Spill(anchored, fling) }

    BoxWithConstraints(
        modifier
            .background(surface)
            .anchoredDraggable(
                anchored,
                Orientation.Horizontal,
                enabled = dock == null,
                flingBehavior = fling,
            )
    ) {
        val sidebarWidth = dock?.width ?: (maxWidth * 0.84f)
        val width = with(LocalDensity.current) { sidebarWidth.toPx() }
        SideEffect {
            anchored.updateAnchors(
                DraggableAnchors {
                    DrawerValue.Closed at 0f
                    DrawerValue.Open at width
                }
            )
        }
        val offset = { anchored.offset.takeUnless(Float::isNaN) ?: 0f }
        val progress = { if (dock == null) (offset() / width).coerceIn(0f, 1f) else 0f }

        PredictiveBackHandler(
            enabled = open,
            onProgress = { events ->
                anchored.anchoredDrag { events.collect { dragTo(width * (1f - it.progress)) } }
            },
            onCommit = state::close,
            onCancel = state::open,
        )

        sidebar(
            Modifier.width(sidebarWidth)
                .then(
                    if (dock == null)
                        Modifier.nestedScroll(spill).graphicsLayer {
                            translationX = (offset() - width) * 0.3f
                            alpha = progress()
                        }
                    else Modifier.consumeWindowInsets(Sides.only(WindowInsetsSides.End))
                )
                .pane(
                    active = open || dock != null,
                    self = sidebarFocus,
                    fallback = contentFocus,
                )
        )

        if (dock != null) VerticalDivider(Modifier.padding(start = dock.width), dock.seam)

        Box(
            Modifier.fillMaxSize()
                .then(
                    if (dock == null)
                        Modifier.graphicsLayer {
                                translationX = offset()
                                shape = RoundedCornerShape(corner)
                                shadowElevation = 16.dp.toPx() * progress()
                            }
                            .squircleClip(corner)
                    else
                        Modifier.padding(start = dock.width + dock.seam)
                            .consumeWindowInsets(Sides.only(WindowInsetsSides.Start))
                )
                .graphicsLayer {
                    val blur = blur().toPx()
                    renderEffect = if (blur > 0f) BlurEffect(blur, blur, TileMode.Decal) else null
                }
                .drawWithContent {
                    drawContent()
                    drawRect(dim, alpha = 0.4f * progress())
                }
                .background(surface)
                // Compose hit-testing skips layouts without pointer input, so without this, taps on
                // empty content fall through to the sidebar underneath.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        ) {
            Box(
                Modifier.fillMaxSize()
                    .pane(active = !open, self = contentFocus, fallback = sidebarFocus),
                content = content,
            )
            if (open) {
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { state.close() } }
                        .semantics {
                            contentDescription = "Close sidebar"
                            onClick {
                                state.close()
                                true
                            }
                        }
                )
            }
        }
    }
}

private val Sides
    @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

// Carries the sidebar's horizontal scrolls on into the drawer once they run out, and takes them
// back
// first while it's off its open anchor.
private class Spill(
    val anchored: AnchoredDraggableState<DrawerValue>,
    val fling: FlingBehavior,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource) =
        if (available.x > 0f) Offset(anchored.dispatchRawDelta(available.x), 0f) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (source == NestedScrollSource.UserInput)
            Offset(anchored.dispatchRawDelta(available.x), 0f)
        else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (anchored.offset == anchored.anchors.maxPosition()) return Velocity.Zero
        anchored.anchoredDrag {
            val scope =
                object : ScrollScope {
                    override fun scrollBy(pixels: Float): Float {
                        val from = anchored.offset
                        dragTo(from + pixels)
                        return anchored.offset - from
                    }
                }
            with(fling) { scope.performFling(available.x) }
        }
        return available
    }
}

private fun Modifier.pane(active: Boolean, self: FocusRequester, fallback: FocusRequester) =
    then(if (active) Modifier else Modifier.clearAndSetSemantics {})
        .focusRequester(self)
        .focusProperties { onEnter = { if (!active) fallback.requestFocus() } }
        .focusGroup()
