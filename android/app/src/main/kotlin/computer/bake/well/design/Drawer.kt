package computer.bake.well.design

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.lerp
import androidx.window.core.layout.WindowSizeClass.Companion.HEIGHT_DP_MEDIUM_LOWER_BOUND
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_EXPANDED_LOWER_BOUND
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_MEDIUM_LOWER_BOUND
import computer.bake.well.R
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
class DrawerState
internal constructor(
    private val scope: CoroutineScope,
    internal val anchored: AnchoredDraggableState<DrawerValue>,
    internal val fling: FlingBehavior,
) {
    internal val offset
        get() = anchored.offset.takeUnless(Float::isNaN) ?: 0f

    val isOpen: Boolean
        get() =
            anchored.currentValue == DrawerValue.Open || anchored.targetValue == DrawerValue.Open

    fun open() = settle(DrawerValue.Open)

    fun close() = settle(DrawerValue.Closed)

    fun toggle() = if (isOpen) close() else open()

    internal fun drag(delta: Float) = anchored.dispatchRawDelta(delta)

    internal suspend fun release(velocity: Float) {
        anchored.anchoredDrag {
            val scope =
                object : ScrollScope {
                    override fun scrollBy(pixels: Float): Float {
                        val from = anchored.offset
                        dragTo(from + pixels)
                        return anchored.offset - from
                    }
                }
            with(fling) { scope.performFling(velocity) }
        }
    }

    private fun settle(value: DrawerValue) {
        scope.launch { anchored.animateTo(value, Motion) }
    }
}

@Composable
fun rememberDrawerState(): DrawerState {
    val scope = rememberCoroutineScope()
    val anchored = remember { AnchoredDraggableState(DrawerValue.Closed) }
    val fling = AnchoredDraggableDefaults.flingBehavior(anchored)
    return remember(fling) { DrawerState(scope, anchored, fling) }
}

data class Dock(val width: Dp, val seam: Dp = 0.dp)

private val InsetGap = 8.dp
internal val InsetCorner = 20.dp
private val InsetElevation = 4.dp

data class Workspace(val dock: Dock?, val strip: Boolean) {
    val framed
        get() = dock != null || strip

    val bottom
        get() = if (strip) 12.dp else NavBarHeight
}

@Composable
fun currentWorkspace(): Workspace {
    val window = currentWindowAdaptiveInfoV2()
    val hinge = window.windowPosture.separatingVerticalHingeBounds.firstOrNull()
    val size = window.windowSizeClass
    val tall = size.isHeightAtLeastBreakpoint(HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val dock =
        when {
            hinge != null ->
                with(LocalDensity.current) { Dock(hinge.left.toDp(), hinge.width.toDp()) }
            tall && size.isWidthAtLeastBreakpoint(WIDTH_DP_EXPANDED_LOWER_BOUND) -> Dock(360.dp)
            else -> null
        }
    return Workspace(dock, tall && size.isWidthAtLeastBreakpoint(WIDTH_DP_MEDIUM_LOWER_BOUND))
}

// The drawer only translates layers, so the inactive pane must have input, focus and semantics
// hidden. Docked, the sidebar instead animates its width beside the elevated, inset content.
@Composable
fun Drawer(
    state: DrawerState,
    workspace: Workspace,
    sidebar: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    blur: () -> Dp = { 0.dp },
    content: @Composable BoxScope.() -> Unit,
) {
    val dock = workspace.dock
    val anchored = state.anchored
    val modal = state.isOpen && dock == null
    val focusManager = LocalFocusManager.current
    LaunchedEffect(modal) { if (modal) focusManager.clearFocus() }
    val sidebarFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = MiuixTheme.colorScheme.backdrop
    val dim = MiuixTheme.colorScheme.surfaceContainerHighest
    val corner = rememberNavSystemCornerRadius()
    val spill = remember(state) { Spill(state) }

    BoxWithConstraints(
        modifier
            // At rest, a modal page's clipped corners must blend in with the page.
            .drawBehind {
                drawRect(if (workspace.framed || anchored.offset > 0f) backdrop else surface)
            }
            .anchoredDraggable(
                anchored,
                Orientation.Horizontal,
                enabled = dock == null,
                flingBehavior = state.fling,
            )
    ) {
        val sidebarWidth = dock?.width ?: if (workspace.strip) 400.dp else maxWidth * 0.84f
        val width = with(LocalDensity.current) { sidebarWidth.toPx() }
        SideEffect {
            anchored.updateAnchors(
                DraggableAnchors {
                    DrawerValue.Closed at 0f
                    DrawerValue.Open at width
                },
                if (dock != null) DrawerValue.Open else DrawerValue.Closed,
            )
        }
        val progress = { if (width == 0f) 0f else (state.offset / width).coerceIn(0f, 1f) }
        val scrim = { if (dock == null) progress() else 0f }

        PredictiveBackHandler(
            enabled = modal,
            onProgress = { events ->
                anchored.anchoredDrag { events.collect { dragTo(width * (1f - it.progress)) } }
            },
            onCommit = state::close,
            onCancel = state::open,
        )

        sidebar(
            (if (dock == null) Modifier.width(sidebarWidth)
                else Modifier.dock(dock.width, progress))
                .then(
                    if (dock == null)
                        Modifier.nestedScroll(spill).graphicsLayer {
                            translationX = (state.offset - width) * 0.3f
                            alpha = progress()
                        }
                    else Modifier.consumeWindowInsets(Sides.only(WindowInsetsSides.End))
                )
                .pane(
                    active = state.isOpen,
                    self = sidebarFocus,
                    fallback = contentFocus,
                )
        )

        Box(
            Modifier.fillMaxSize()
                .then(
                    if (dock != null) Modifier.inset(dock, progress)
                    else
                        Modifier.graphicsLayer {
                                translationX = state.offset
                                shape = RoundedCornerShape(corner)
                                shadowElevation = 16.dp.toPx() * scrim()
                            }
                            .squircleClip(corner)
                )
                .graphicsLayer {
                    val blur = blur().toPx()
                    renderEffect = if (blur > 0f) BlurEffect(blur, blur, TileMode.Decal) else null
                }
                .drawWithContent {
                    drawContent()
                    drawRect(dim, alpha = 0.2f * scrim())
                }
                .background(if (workspace.framed) backdrop else surface)
                // Consume pointer events: otherwise taps on empty content fall through to the
                // sidebar.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        ) {
            Column(
                Modifier.fillMaxSize()
                    .pane(active = !modal, self = contentFocus, fallback = sidebarFocus)
                    .then(
                        if (dock == null && workspace.strip) Modifier.windowInsetsPadding(Frame)
                        else Modifier
                    )
            ) {
                header()
                val panel =
                    if (workspace.framed)
                        Modifier.graphicsLayer {
                                shape = RoundedCornerShape(InsetCorner)
                                shadowElevation = InsetElevation.toPx()
                            }
                            .squircleClip(InsetCorner)
                            .background(surface)
                    else Modifier
                Box(Modifier.fillMaxSize().then(panel), content = content)
            }
            if (modal) {
                val close = stringResource(R.string.close_sidebar)
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { state.close() } }
                        .semantics {
                            contentDescription = close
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

private val Frame
    @Composable
    get() =
        WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .union(WindowInsets(InsetGap, InsetGap, InsetGap, InsetGap))

// A docked sidebar keeps its full width, so its rows don't reflow while it slides past its own
// edge.
private fun Modifier.dock(width: Dp, progress: () -> Float) =
    clipToBounds()
        .layout { measurable, constraints ->
            val full = width.roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
            val placeable = measurable.measure(constraints.copy(minWidth = full, maxWidth = full))
            layout((full * progress()).roundToInt(), placeable.height) { placeable.place(0, 0) }
        }
        .graphicsLayer { translationX = (progress() - 1f) * width.toPx() }

@Composable
private fun Modifier.inset(dock: Dock, progress: () -> Float): Modifier {
    val frame = Frame
    return layout { measurable, constraints ->
            val closed = frame.getLeft(this, layoutDirection)
            val open = (dock.width + dock.seam).roundToPx()
            val start = lerp(closed, open, progress())
            val placeable = measurable.measure(constraints.offset(horizontal = -start))
            layout(placeable.width + start, placeable.height) { placeable.place(start, 0) }
        }
        .consumeWindowInsets(frame.only(WindowInsetsSides.Start))
        .windowInsetsPadding(frame.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
}

private class Spill(val drawer: DrawerState) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource) =
        if (available.x > 0f) Offset(drawer.drag(available.x), 0f) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (source == NestedScrollSource.UserInput) Offset(drawer.drag(available.x), 0f)
        else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (drawer.offset == drawer.anchored.anchors.maxPosition()) return Velocity.Zero
        drawer.release(available.x)
        return available
    }
}

private fun Modifier.pane(active: Boolean, self: FocusRequester, fallback: FocusRequester) =
    then(if (active) Modifier else Modifier.clearAndSetSemantics {})
        .focusRequester(self)
        .focusProperties { onEnter = { if (!active) fallback.requestFocus() } }
        .focusGroup()
