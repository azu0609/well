package computer.bake.well.design

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import computer.bake.well.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filter
import top.yukonga.miuix.kmp.basic.Icon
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
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun Sheet(
    show: Boolean,
    title: String,
    opener: FocusRequester?,
    onDismiss: () -> Unit,
    bottomAction: (@Composable Foot.() -> Unit)? = null,
    endAction: (@Composable () -> Unit)? = null,
    follow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Sheet(
        show,
        { SheetTitle(title) },
        opener,
        onDismiss,
        null,
        bottomAction = bottomAction,
        endAction = endAction,
    ) { viewport ->
        Page(viewport, follow = follow, content = content)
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
    modifier: Modifier = Modifier,
    bottomAction: (@Composable Foot.() -> Unit)? = null,
    onDismissFinished: (() -> Unit)? = null,
    endAction: (@Composable () -> Unit)? = null,
    menu: (@Composable BoxScope.(room: Dp) -> Unit)? = null,
    dim: Boolean = true,
    body: @Composable SheetBody.(viewport: Modifier) -> Unit,
) {
    val sheet = remember { SheetBody() }
    val cover = remember { Cover() }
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
        startAction = {
            Header(
                title,
                head,
                cover,
                onBack,
                onDismiss,
                endAction,
                menu?.let { { it(sheet.menuRoom()) } },
            )
        },
    ) { padding ->
        Box(Modifier.beneath(cover)) {
            Footed(bottomAction, sheet.scroll.canScrollForward) { viewport, room ->
                sheet.padding = padding
                sheet.room = room
                sheet.body(viewport.onSizeChanged { sheet.tall = it.height })
            }
        }
    }
}

@Stable
class SheetBody internal constructor() {
    internal var padding: PaddingValues = PaddingValues()
    internal var room: Dp = 0.dp
    internal var scroll by mutableStateOf<ScrollableState>(ScrollState(0))
    internal var tall by mutableIntStateOf(0)
    private var height by mutableIntStateOf(0)
    private var limit = Int.MAX_VALUE

    // The sheet clips its menus, and miuix flips one upward out of it unless it fits below the
    // header button it covers, so leave a little slack for rounding.
    @Composable
    internal fun menuRoom(): Dp {
        val bars = WindowInsets.navigationBars.exclude(WindowInsets.ime).asPaddingValues()
        val below = with(LocalDensity.current) { tall.toDp() } - padding.calculateTopPadding()
        return (below + GlassBottomSheetDefaults.ButtonSize - bars.calculateBottomPadding() - 2.dp)
            .coerceAtLeast(0.dp)
    }

    @Composable
    fun Page(
        modifier: Modifier = Modifier,
        active: Boolean = true,
        follow: Boolean = false,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val own = rememberScrollState()
        if (follow)
            LaunchedEffect(own) {
                var end = 0
                snapshotFlow { own.maxValue }
                    .filter { it != Int.MAX_VALUE }
                    .collect {
                        if (own.value >= end) own.scrollTo(it)
                        end = it
                    }
            }
        var natural by remember { mutableIntStateOf(0) }
        Scrolling(own, active, { natural }) { inside ->
            Column(
                modifier
                    .fillMaxWidth()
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
        Scrolling(own, active, { own.layoutInfo.natural() }) { inside ->
            LazyColumn(
                modifier.fillMaxWidth(),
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
        Scrolling(own, active, { own.layoutInfo.natural() }) { inside ->
            LazyVerticalGrid(
                columns,
                modifier.fillMaxWidth(),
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
        content: @Composable (inside: PaddingValues) -> Unit,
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
            content(inside)
        }
    }

    @Composable
    fun Pages(stack: NavBackStack, modifier: Modifier, routes: NavEntryBuilder.() -> Unit) {
        val fitted = remember { Animatable(0f) }
        LaunchedEffect(height) {
            if (height == 0) return@LaunchedEffect
            val target = height.coerceAtMost(limit).toFloat()
            if (fitted.value == 0f) fitted.snapTo(target)
            else fitted.animateTo(target, tween(500, easing = NavProgrammaticEasing))
        }
        NavDisplay(
            stack,
            modifier.fillMaxWidth().layout { measurable, constraints ->
                limit = constraints.maxHeight
                val tall = constraints.constrainHeight(fitted.value.roundToInt())
                val placeable =
                    measurable.measure(constraints.copy(minHeight = tall, maxHeight = tall))
                layout(placeable.width, tall) { placeable.place(0, 0) }
            },
            transition = remember(stack) { Push(PageTransition(stack)) },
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
private class Push(private val pages: PageTransition) : NavTransition by pages {
    override fun Modifier.transformEntry(scope: NavTransitionScope): Modifier =
        with(pages) { transformEntry(scope) }
            .drawWithContent {
                val covered = size.width * 0.75f * scope.relativeDepth.coerceIn(0f, 1f)
                if (scope.layoutDirection == LayoutDirection.Rtl) {
                    clipRect(left = covered) { this@drawWithContent.drawContent() }
                } else {
                    clipRect(right = size.width - covered) { this@drawWithContent.drawContent() }
                }
            }
}

@Composable
private fun Header(
    title: @Composable () -> Unit,
    head: FocusRequester,
    cover: Cover,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
    endAction: (@Composable () -> Unit)?,
    menu: (@Composable BoxScope.() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val beside = 12.dp + GlassBottomSheetDefaults.ButtonSize + 8.dp
    Box {
        Box(Modifier.fillMaxWidth().beneath(cover), contentAlignment = Alignment.Center) {
            GlassIconButton(
                onClick = onBack ?: onClose,
                modifier =
                    Modifier.align(Alignment.CenterStart)
                        .padding(start = 12.dp)
                        .focusRequester(head),
            ) {
                Crossfade(onBack != null) { back ->
                    Icon(
                        if (back) Solar.AltArrowLeftLinear else Solar.CloseLinear,
                        stringResource(if (back) R.string.back else R.string.close),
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
        }
        // miuix draws the header over the body, so menus opened from it hang from here to stay on
        // top.
        if (menu != null)
            CompositionLocalProvider(LocalCover provides cover) {
                Box(Modifier.align(Alignment.TopStart).spanWindow(), content = menu)
            }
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
