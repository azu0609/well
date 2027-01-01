package computer.bake.well.home

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import computer.bake.well.design.FootBand
import computer.bake.well.design.readable
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Gap = 16.dp
private val Slide = spring<Float>(dampingRatio = 0.95f, stiffness = 420f)

private class Leaving(val tab: Tab, val beside: Tab, val shift: Float)

// Tabs lie side by side. However far apart two are, switching slides one straight to the other.
@Stable
internal class DeckState(tab: Tab, val pull: HomeSlide) {
    val drag = AnchoredDraggableState(tab)
    private var stride by mutableFloatStateOf(1f)
    private var leaving by mutableStateOf<Leaving?>(null)

    fun lay(tabs: List<Tab>, current: Tab, stride: Float) {
        this.stride = stride
        val at = if (drag.isAnimationRunning) drag.targetValue else drag.currentValue
        drag.updateAnchors(
            DraggableAnchors { tabs.forEachIndexed { i, tab -> tab at -stride * i } },
            at.takeIf { it in tabs } ?: current,
        )
    }

    fun near(tabs: List<Tab>, current: Tab): List<Tab> {
        val at = tabs.indexOf(current)
        return tabs.filterIndexed { i, tab ->
            abs(i - at) <= 1 || tab === drag.targetValue || tab === leaving?.tab
        }
    }

    suspend fun snap(tab: Tab) {
        pull.show(tab.draft != null, snap = true)
        if (tab.chat != null) drag.snapTo(tab)
    }

    suspend fun slide(tab: Tab) {
        val from = drag.targetValue
        if (from === tab) return
        if (pull.progress == 1f) return drag.snapTo(tab)
        val forward = drag.anchors.positionOf(tab) < drag.anchors.positionOf(from)
        val left = Leaving(from, tab, if (forward) -stride else stride)
        var x = -left.shift
        leaving = left
        try {
            drag.anchoredDrag(tab, MutatePriority.UserInput) { anchors, target ->
                val rest = anchors.positionOf(target)
                dragTo(rest + x)
                animate(x, 0f, animationSpec = Slide) { value, velocity ->
                    x = value
                    dragTo(rest + value, velocity)
                }
            }
        } finally {
            if (leaving === left) leaving = null
        }
    }

    fun x(tab: Tab): Float {
        val left = leaving
        return when (tab) {
            left?.tab -> drag.offset - drag.anchors.positionOf(left.beside) + left.shift
            else -> drag.offset - drag.anchors.positionOf(tab)
        }
    }

    fun shows(tab: Tab): Boolean {
        val left = leaving
        return (left == null || tab === left.tab || tab === left.beside) && abs(x(tab)) < stride
    }
}

@Composable
internal fun Modifier.slidesDeck(deck: DeckState) =
    anchoredDraggable(
        deck.drag,
        reverseDirection = false,
        Orientation.Horizontal,
        flingBehavior = AnchoredDraggableDefaults.flingBehavior(deck.drag, animationSpec = Slide),
    )

@Composable
internal fun Deck(
    deck: DeckState,
    well: Well,
    home: Tab,
    corner: Dp,
    bottom: Dp,
    modifier: Modifier = Modifier,
    composer: @Composable (Tab, Backdrop, Modifier) -> Unit,
    page: @Composable (Tab, Boolean, Dp) -> Unit,
) {
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val homeVisible by remember(deck) { derivedStateOf { deck.pull.progress > 0f } }
    val moving by
        remember(deck) { derivedStateOf { deck.pull.progress > 0f && deck.pull.progress < 1f } }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val stride = with(density) { (maxWidth + Gap).toPx() }
        val height = constraints.maxHeight.toFloat()
        val room = with(density) { bottom.toPx() }
        val travel = {
            (height - (ime.getBottom(density) - room).coerceAtLeast(0f)).coerceAtLeast(1f)
        }
        val trigger = with(density) { 120.dp.toPx() }
        val tabs = well.opened.ifEmpty { listOf(home) }
        val current = well.selected ?: home
        val atHome = well.tab === home
        SideEffect {
            deck.pull.size(travel, trigger)
            deck.pull.show(atHome)
            deck.lay(tabs, current, stride)
        }
        LaunchedEffect(deck, current) { deck.slide(current) }
        LaunchedEffect(deck) {
            snapshotFlow { deck.drag.settledValue }
                .collect {
                    if (well.tab !== home && it !== well.selected && it in well.opened)
                        well.select(it)
                }
        }
        for (tab in deck.near(tabs, current)) {
            key(tab) {
                val placed by remember(deck) { derivedStateOf { deck.shows(tab) } }
                Panel(
                    if (atHome && tab === current) home else tab,
                    bottom,
                    moving,
                    Modifier.fillMaxSize().dealt(deck, tab, placed, corner),
                    composer,
                ) { covered ->
                    if (tab !== home) {
                        Box(Modifier.fillMaxSize().rise(deck.pull, false, travel)) {
                            page(tab, placed && !atHome && !moving, covered)
                        }
                    }
                    if (tab === current && homeVisible) {
                        Box(Modifier.fillMaxSize().rise(deck.pull, true, travel)) {
                            page(home, false, covered)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel(
    tab: Tab,
    bottom: Dp,
    moving: Boolean,
    modifier: Modifier,
    composer: @Composable (Tab, Backdrop, Modifier) -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    val backdrop = rememberLayerBackdrop()
    val bar = WindowInsets.navigationBars.add(WindowInsets(bottom = bottom))
    val ime = WindowInsets.ime
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            Box {
                composer(
                    tab,
                    backdrop,
                    Modifier.windowInsetsPadding(bar.union(ime.add(WindowInsets(bottom = 8.dp))))
                        .readable(),
                )
                FootBand(
                    backdrop,
                    moving && ime.getBottom(LocalDensity.current) == 0,
                    MiuixTheme.colorScheme.surface,
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsBottomHeight(bar),
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            content(padding.calculateBottomPadding())
        }
    }
}

private fun Modifier.dealt(deck: DeckState, tab: Tab, placed: Boolean, corner: Dp) =
    if (!placed) layout { _, constraints -> layout(constraints.maxWidth, constraints.maxHeight) {} }
    else
        graphicsLayer {
            translationX = deck.x(tab)
            clip = translationX != 0f
            shape = RoundedCornerShape(corner)
        }

private fun Modifier.rise(pull: HomeSlide, home: Boolean, travel: () -> Float) = graphicsLayer {
    val progress = pull.progress
    compositingStrategy =
        if (progress > 0f && progress < 1f) CompositingStrategy.Offscreen
        else CompositingStrategy.Auto
    val shift = (if (home) 1f else 0f) - progress
    translationY = if (shift == 0f) 0f else shift * travel()
}
