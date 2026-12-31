package computer.bake.well.home

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import computer.bake.well.composer.Composer
import computer.bake.well.design.DrawerState
import computer.bake.well.design.FootBand
import computer.bake.well.design.readable
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Gap = 16.dp
private val Slide =
    spring<Float>(dampingRatio = 0.95f, stiffness = 420f, visibilityThreshold = 0.001f)

@Stable
internal class DeckState(
    val well: Well,
    val home: Tab,
    val pull: HomeSlide,
    private val drawer: DrawerState?,
) {
    val current
        get() = well.selected ?: home

    private val pages
        get() = well.opened.ifEmpty { listOf(home) }

    private var track by mutableStateOf(pages)
    private var position by mutableFloatStateOf(track.indexOf(current).toFloat())
    private var speed = 0f
    var stride by mutableFloatStateOf(1f)
    var moving by mutableStateOf(false)
        private set

    val visible by derivedStateOf {
        track.subList(position.toInt(), ceil(position).toInt() + 1)
    }

    val drag = DraggableState { delta ->
        val revealed = drawer?.offset ?: 0f
        val x = revealed - position * stride + delta
        if (x > 0f || revealed > 0f) drawer?.drag(x - revealed)
        position = (-x / stride).coerceIn(0f, track.lastIndex.toFloat())
    }

    fun offset(tab: Tab) = (track.indexOf(tab) - position) * stride

    private fun center(tab: Tab) {
        track = pages
        position = track.indexOf(tab).coerceAtLeast(0).toFloat()
        speed = 0f
    }

    suspend fun snap(tab: Tab) {
        pull.show(tab.draft != null, snap = true)
        drag.drag(MutatePriority.UserInput) { center(current) }
    }

    suspend fun slide() = drag.drag {
        val tabs = pages
        val tab = current
        val shown = visible
        if (
            well.tab === home ||
                pull.progress == 1f ||
                shown.singleOrNull() === tab ||
                shown.any { it !in tabs }
        ) {
            center(tab)
            return@drag
        }

        // Skip distant tabs without moving either page already on screen.
        val path =
            when {
                tab in shown -> shown
                tabs.indexOf(tab) > tabs.indexOf(shown.last()) -> shown + tab
                else -> listOf(tab) + shown
            }
        val indices = path.map(tabs::indexOf)
        track = tabs.take(indices.min()) + path + tabs.drop(indices.max() + 1)
        position = track.indexOf(shown.first()) + position % 1f
        settle(tab, speed)
    }

    suspend fun release(velocity: Float, threshold: Float) {
        drag.drag {
            val index =
                when {
                    velocity < -threshold -> ceil(position).toInt()
                    velocity > threshold -> floor(position).toInt()
                    else -> position.roundToInt()
                }
            val tab = track[index]
            settle(tab, -velocity / stride)
            if (tab in well.opened && tab !== current && well.tab !== home) well.select(tab)
        }
        if (drawer != null && drawer.offset > 0f) drawer.release(velocity)
    }

    private suspend fun settle(tab: Tab, velocity: Float) {
        val end = track.indexOf(tab).toFloat()
        if (position != end) {
            moving = true
            try {
                val forward = end > position
                AnimationState(position, velocity).animateTo(end, Slide) {
                    val arrived = if (forward) value >= end else value <= end
                    if (arrived) cancelAnimation()
                    else {
                        position = value.coerceIn(0f, track.lastIndex.toFloat())
                        speed = this.velocity
                    }
                }
            } finally {
                moving = false
            }
        }
        center(tab)
    }
}

@Composable
internal fun Modifier.slidesDeck(deck: DeckState, enabled: Boolean, drawerEdge: Dp): Modifier {
    val threshold = with(LocalDensity.current) { 125.dp.toPx() }
    // Shift only the drag hit area, leaving the page and its controls in place.
    return absoluteOffset(x = drawerEdge)
        .draggable(
            deck.drag,
            Orientation.Horizontal,
            enabled = enabled,
            startDragImmediately = deck.moving,
            onDragStopped = { velocity -> deck.release(velocity, threshold) },
        )
        .absoluteOffset(x = -drawerEdge)
}

@Composable
internal fun Deck(
    deck: DeckState,
    active: Boolean,
    corner: Dp,
    bottom: Dp,
    modifier: Modifier = Modifier,
    page: @Composable (Tab, Boolean, Dp) -> Unit,
) {
    val well = deck.well
    val home = deck.home
    val current = deck.current
    val atHome = well.tab === home
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val rising by
        remember(deck) { derivedStateOf { deck.pull.progress > 0f && deck.pull.progress < 1f } }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val stride = with(density) { (maxWidth + Gap).toPx() }
        val height = constraints.maxHeight.toFloat()
        val room = with(density) { bottom.toPx() }
        val travel = {
            (height - (ime.getBottom(density) - room).coerceAtLeast(0f)).coerceAtLeast(1f)
        }
        val trigger = with(density) { 120.dp.toPx() }
        SideEffect {
            deck.pull.size(travel, trigger)
            deck.pull.show(atHome)
            deck.stride = stride
        }
        LaunchedEffect(deck, current, well.opened, atHome) { deck.slide() }
        for (tab in deck.visible) {
            key(tab) {
                val destination = if (atHome && tab === current) home else tab
                Panel(
                    well,
                    destination,
                    active && destination === well.tab,
                    bottom,
                    rising,
                    Modifier.fillMaxSize().graphicsLayer {
                        translationX = deck.offset(tab)
                        clip = translationX != 0f
                        shape = RoundedCornerShape(corner)
                    },
                ) { covered ->
                    if (tab !== home) {
                        Box(Modifier.fillMaxSize().rise(deck.pull, false, travel)) {
                            page(tab, !atHome && !rising, covered)
                        }
                    }
                    if (tab === current && (atHome || rising)) {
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
    well: Well,
    tab: Tab,
    active: Boolean,
    bottom: Dp,
    rising: Boolean,
    modifier: Modifier,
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
                Composer(
                    well,
                    tab,
                    active,
                    backdrop,
                    Modifier.windowInsetsPadding(bar.union(ime.add(WindowInsets(bottom = 8.dp))))
                        .readable(),
                )
                FootBand(
                    backdrop,
                    rising && ime.getBottom(LocalDensity.current) == 0,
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

private fun Modifier.rise(pull: HomeSlide, home: Boolean, travel: () -> Float) = graphicsLayer {
    val progress = pull.progress
    compositingStrategy =
        if (progress > 0f && progress < 1f) CompositingStrategy.Offscreen
        else CompositingStrategy.Auto
    val shift = (if (home) 1f else 0f) - progress
    translationY = if (shift == 0f) 0f else shift * travel()
}
