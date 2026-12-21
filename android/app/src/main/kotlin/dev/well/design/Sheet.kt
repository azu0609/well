package dev.well.design

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.runtime.NavProgrammaticEasing
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun Sheet(
    show: Boolean,
    title: String,
    opener: FocusRequester?,
    onDismiss: () -> Unit,
    bottomAction: (@Composable SheetFoot.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Sheet(show, { SheetTitle(title) }, opener, onDismiss, null, bottomAction) { viewport ->
        Page(viewport, content = content)
    }
}

// TODO: drop this for miuix's GlassBottomSheet once it has a footer, pages, and titles clear of its
// actions.
@Composable
fun Sheet(
    show: Boolean,
    title: @Composable () -> Unit,
    opener: FocusRequester?,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)?,
    bottomAction: (@Composable SheetFoot.() -> Unit)? = null,
    onDismissFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    endAction: (@Composable () -> Unit)? = null,
    menu: (@Composable BoxScope.() -> Unit)? = null,
    dim: Boolean = true,
    body: @Composable SheetBody.(viewport: Modifier) -> Unit,
) {
    val sheet = remember { SheetBody() }
    // miuix puts the header after the body, so Tab would reach it last; focus it explicitly.
    val head = remember { FocusRequester() }
    GlassBottomSheet(
        show = show,
        modifier = modifier.modal(show, opener, last = head, onDismiss = onDismiss),
        backdrop = StageBackdrop,
        enableWindowDim = dim,
        insideMargin = DpSize(0.dp, 0.dp),
        progressiveBlur = true,
        scrollOffset = { if (sheet.scroll.canScrollBackward) 1f else 0f },
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
        startAction = { Header(title, head, onBack, onDismiss, endAction, menu) },
    ) { padding ->
        Footed(bottomAction, sheet.scroll.canScrollForward) { viewport, room ->
            sheet.padding = padding
            sheet.room = room
            sheet.body(viewport)
        }
    }
}

@Stable
class SheetBody internal constructor() {
    internal var padding: PaddingValues = PaddingValues()
    internal var room: Dp = 0.dp
    internal var scroll by mutableStateOf<ScrollableState>(ScrollState(0))
    private var height by mutableIntStateOf(0)
    private var limit = Int.MAX_VALUE

    @Composable
    fun Page(
        modifier: Modifier = Modifier,
        active: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val own = rememberScrollState()
        var natural by remember { mutableIntStateOf(0) }
        Scrolling(own, active, { natural }) { inside, fence ->
            Column(
                modifier
                    .then(fence)
                    .verticalScroll(own)
                    .onSizeChanged { natural = it.height }
                    .padding(inside),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }

    @Composable
    fun ListPage(
        modifier: Modifier = Modifier,
        active: Boolean = true,
        spacing: Dp = 12.dp,
        content: LazyListScope.() -> Unit,
    ) {
        val own = rememberLazyListState()
        Scrolling(own, active, { own.layoutInfo.natural() }) { inside, fence ->
            LazyColumn(
                modifier.then(fence),
                own,
                inside,
                verticalArrangement = Arrangement.spacedBy(spacing),
                content = content,
            )
        }
    }

    @Composable
    fun GridPage(
        columns: GridCells,
        modifier: Modifier = Modifier,
        active: Boolean = true,
        content: LazyGridScope.() -> Unit,
    ) {
        val own = rememberLazyGridState()
        Scrolling(own, active, { own.layoutInfo.natural() }) { inside, fence ->
            LazyVerticalGrid(
                columns,
                modifier.then(fence),
                own,
                inside,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }

    // `natural` is how tall the content would like to be, Int.MAX_VALUE when that's more than
    // shown.
    @Composable
    private fun Scrolling(
        state: ScrollableState,
        active: Boolean,
        natural: () -> Int,
        content: @Composable (inside: PaddingValues, fence: Modifier) -> Unit,
    ) {
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val clear =
            remember(padding, room, density) {
                with(density) { Clear(padding.calculateTopPadding().toPx(), room.toPx()) }
            }
        val wants = remember { derivedStateOf(natural) }.value
        if (active)
            SideEffect {
                scroll = state
                height = wants
            }
        val inside =
            PaddingValues(
                start = padding.calculateStartPadding(direction) + 12.dp,
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(direction) + 12.dp,
                bottom = padding.calculateBottomPadding() + room,
            )
        CompositionLocalProvider(LocalBringIntoViewSpec provides clear) {
            content(
                inside,
                Modifier.fillMaxWidth()
                    // miuix-nav keeps inactive pages composed, so block focus from entering them.
                    .focusProperties { onEnter = { if (!active) cancelFocusChange() } }
                    .focusGroup(),
            )
        }
    }

    @Composable
    fun Pages(stack: NavBackStack, viewport: Modifier, routes: NavEntryBuilder.() -> Unit) {
        val fitted = remember { Animatable(0f) }
        LaunchedEffect(height) {
            if (height == 0) return@LaunchedEffect
            val target = height.coerceAtMost(limit).toFloat()
            if (fitted.value == 0f) fitted.snapTo(target)
            else fitted.animateTo(target, tween(500, easing = NavProgrammaticEasing))
        }
        NavDisplay(
            stack,
            viewport.fillMaxWidth().layout { measurable, constraints ->
                limit = constraints.maxHeight
                val tall = constraints.constrainHeight(fitted.value.roundToInt())
                val placeable =
                    measurable.measure(constraints.copy(minHeight = tall, maxHeight = tall))
                layout(placeable.width, tall) { placeable.place(0, 0) }
            },
            transition = Push,
            effects = NavDisplayEffects(dimAmount = 0f),
            content = routes,
        )
    }
}

private fun LazyListLayoutInfo.natural(): Int {
    val last = visibleItemsInfo.lastOrNull() ?: return beforeContentPadding + afterContentPadding
    val whole = visibleItemsInfo.first().index == 0 && last.index == totalItemsCount - 1
    return if (whole) beforeContentPadding + last.offset + last.size + afterContentPadding
    else Int.MAX_VALUE
}

private fun LazyGridLayoutInfo.natural(): Int {
    val shown = visibleItemsInfo
    if (shown.isEmpty()) return beforeContentPadding + afterContentPadding
    val whole = shown.first().index == 0 && shown.last().index == totalItemsCount - 1
    return if (whole)
        beforeContentPadding + shown.maxOf { it.offset.y + it.size.height } + afterContentPadding
    else Int.MAX_VALUE
}

// Clip each page where the next one covers it, so content doesn't show through the glass.
private val Push =
    object : NavTransition by NavTransitions.MiuixDefault {
        override fun Modifier.transformEntry(scope: NavTransitionScope): Modifier =
            with(NavTransitions.MiuixDefault) { transformEntry(scope) }
                .drawWithContent {
                    val covered = size.width * 0.75f * scope.relativeDepth.coerceIn(0f, 1f)
                    if (scope.layoutDirection == LayoutDirection.Rtl) {
                        clipRect(left = covered) { this@drawWithContent.drawContent() }
                    } else {
                        clipRect(right = size.width - covered) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }
    }

@Composable
private fun Header(
    title: @Composable () -> Unit,
    head: FocusRequester,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
    endAction: (@Composable () -> Unit)?,
    menu: (@Composable BoxScope.() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val beside = 12.dp + GlassBottomSheetDefaults.ButtonSize + 8.dp
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassIconButton(
            onClick = onBack ?: onClose,
            modifier =
                Modifier.align(Alignment.CenterStart).padding(start = 12.dp).focusRequester(head),
        ) {
            Crossfade(onBack != null) { back ->
                Icon(
                    if (back) Solar.AltArrowLeftLinear else Solar.CloseLinear,
                    if (back) "Back" else "Close",
                    Modifier.size(24.dp),
                    tint = colors.onSurface,
                )
            }
        }
        Box(Modifier.padding(horizontal = beside)) { title() }
        if (endAction != null)
            Box(
                Modifier.fillMaxWidth().padding(start = beside, end = 12.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                endAction()
            }
        // miuix draws the header over the body, so menus opened from it hang from here to stay on
        // top.
        if (menu != null) Box(Modifier.align(Alignment.TopStart).spanWindow(), content = menu)
    }
}

// miuix's popups learn where their host is a frame after opening, assuming the window's origin
// until then, so put the host there.
@Composable
private fun Modifier.spanWindow(): Modifier {
    val window = LocalWindowInfo.current.containerSize
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    return onGloballyPositioned { origin = it.positionInWindow().round() }
        .layout { measurable, _ ->
            val placeable = measurable.measure(Constraints.fixed(window.width, window.height))
            layout(0, 0) { placeable.place(-origin) }
        }
}

@Composable
fun SheetTitle(title: String, modifier: Modifier = Modifier) {
    Box(modifier) { Heading(title, size = MiuixTheme.textStyles.title4.fontSize) }
}

private class Clear(val top: Float, val bottom: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val above = offset - top
        val below = offset + size - (containerSize - bottom)
        return when {
            above >= 0f && below <= 0f -> 0f
            above < 0f && below > 0f -> 0f
            abs(above) < abs(below) -> above
            else -> below
        }
    }
}

// `backdrop` is the body beneath, for glass over it.
class SheetFoot internal constructor(val backdrop: Backdrop)

@Composable
private fun Footed(
    foot: (@Composable SheetFoot.() -> Unit)?,
    under: Boolean,
    body: @Composable (viewport: Modifier, room: Dp) -> Unit,
) {
    if (foot == null)
        return body(
            Modifier,
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
        )
    val surface = MiuixTheme.colorScheme.background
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
            Band(layer, under, Modifier.matchParentSize())
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = 12.dp, top = 12.dp, end = 12.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                SheetFoot(layer).foot()
            }
        }
    }
}

@Composable
private fun Band(layer: LayerBackdrop, shown: Boolean, modifier: Modifier) {
    val shade = MiuixTheme.colorScheme.background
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
