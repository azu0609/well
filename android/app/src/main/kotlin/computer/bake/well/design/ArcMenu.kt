package computer.bake.well.design

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibratorManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.getScrollViewportLength
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

class Slice(val label: String, val selected: Boolean, val strength: Float? = null)

private const val StartAngle = 98f
private const val SweepAngle = 96f
private const val GapHalfAngle = (360f - SweepAngle) / 2f

private const val EdgeScrollSpeed = 5f
private const val EdgeScrollAcceleration = 6f
private const val MaxEdgeScrollSpeed = 20f
private const val EdgeScrollZone = 0.75f
private const val FlingFriction = 4f
private const val MinFlingSpeed = 0.05f

private val HubRadius = 28.dp
private val InnerRadius = 85.dp
private val OuterRadius = InnerRadius + 140.dp
private val OuterThickness = 80.dp
private val RowArcHeight = 30.dp
private val BandPadding = 16.dp
private val BandCorner = 18.dp
private val ScreenMargin = 12.dp
private val FadeBlur = 6.dp

private val InnerSlotAngle = degrees(RowArcHeight / InnerRadius)
private val OuterSlotAngle = degrees(RowArcHeight / OuterRadius)
private val InnerSlots = SweepAngle / InnerSlotAngle

private data class Hit(val outer: Boolean, val index: Int)

private val Activators = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

@Stable
private class ArcMenuState(private val density: Density) {
    var open by mutableStateOf(false)
    var hubInWindow by mutableStateOf(Offset.Zero)
    var overlayBounds by mutableStateOf(Rect.Zero)
    var inner by mutableStateOf(emptyList<Slice>())
    var outer by mutableStateOf(emptyList<Slice>())
    var onPick: (Int, Int?) -> Unit = { _, _ -> }

    var scroll by mutableFloatStateOf(0f)
    var flingVelocity by mutableFloatStateOf(0f)
    var finger by mutableStateOf<Offset?>(null)
    var keyed by mutableStateOf<Hit?>(null)
    var latchedInner by mutableStateOf<Int?>(null)

    var edgeScrollEnabled = false
    private var edgeHeldSeconds = 0f
    private var outerAnchor = 0
    private var funnelActive = false

    private val Dp.px
        get() = with(density) { toPx() }

    val hub
        get() = hubInWindow - overlayBounds.topLeft

    val maxScroll
        get() = max(0f, inner.size - InnerSlots)

    val outerMaxAngle: Float
        get() {
            if (overlayBounds.isEmpty) return SweepAngle
            val reach =
                (overlayBounds.right - hubInWindow.x - ScreenMargin.px) /
                    (OuterRadius + OuterThickness).px
            return if (reach >= 1f) SweepAngle
            else (StartAngle - degrees(acos(reach.coerceAtLeast(-1f)))).coerceIn(0f, SweepAngle)
        }

    val outerStartAngle: Float
        get() {
            val span = outer.size * OuterSlotAngle
            val center = (outerAnchor + 0.5f - scroll) * InnerSlotAngle
            return (center - span / 2f).coerceIn(0f, max(0f, outerMaxAngle - span))
        }

    val aimed by derivedStateOf { finger?.let(::hitTest) ?: keyed }

    val edgePull by derivedStateOf {
        val offset = finger?.takeIf { edgeScrollEnabled } ?: return@derivedStateOf 0f
        val radius = offset.getDistance()
        if (radius < HubRadius.px || radius >= OuterRadius.px) return@derivedStateOf 0f
        val angle = angleAlong(offset)
        val zone = InnerSlotAngle * EdgeScrollZone
        when {
            angle < zone && scroll > 0f -> -min(1f, 1f - angle / zone)
            angle > SweepAngle - zone && scroll < maxScroll ->
                min(1f, 1f - (SweepAngle - angle) / zone)
            else -> 0f
        }
    }

    fun slice(hit: Hit) = (if (hit.outer) outer else inner).getOrNull(hit.index)

    fun hitTest(offset: Offset): Hit? {
        val radius = offset.getDistance()
        val angle = angleAlong(offset)
        return when {
            radius < HubRadius.px || angle !in 0f..SweepAngle -> null
            radius < OuterRadius.px ->
                Hit(
                    false,
                    funnelIndex(radius, angle) ?: floor(angle / InnerSlotAngle + scroll).toInt(),
                )
            latchedInner != null && radius < (OuterRadius + OuterThickness).px ->
                Hit(true, floor((angle - outerStartAngle) / OuterSlotAngle).toInt())
            else -> null
        }?.takeIf { slice(it) != null }
    }

    private val selected
        get() = inner.indexOfFirst { it.selected }.coerceAtLeast(0)

    fun open() {
        open = true
        latchedInner = null
        keyed = null
        flingVelocity = 0f
        scroll = (selected + 0.5f - InnerSlots / 2f).coerceIn(0f, maxScroll)
    }

    fun pick(hit: Hit, stay: Boolean) {
        val latched = latchedInner
        if (hit.outer && latched != null) onPick(latched, hit.index) else onPick(hit.index, null)
        if (hit.outer || !stay) close()
    }

    fun activate(hit: Hit) {
        aim(hit)
        pick(hit, stay = true)
        if (!hit.outer) aimOuter()
    }

    fun key(key: Key): Boolean {
        if (!open) {
            if (key !in Activators) return false
            open()
            aim(Hit(false, selected))
            return true
        }
        val at = keyed ?: Hit(false, selected)
        when (key) {
            Key.DirectionUp,
            Key.DirectionDown -> {
                val step = if (key == Key.DirectionDown) 1 else -1
                aim(Hit(at.outer, at.index + step))
            }
            Key.DirectionRight -> if (!at.outer) aimOuter()
            Key.DirectionLeft -> if (at.outer) aim(Hit(false, latchedInner ?: selected))
            in Activators -> if (slice(at) != null) pick(at, stay = false)
            Key.Escape -> close()
            Key.Tab -> {}
            else -> return false
        }
        return true
    }

    private fun aimOuter() = aim(Hit(true, outer.indexOfFirst { it.selected }.coerceAtLeast(0)))

    private fun aim(hit: Hit) {
        if (slice(hit) == null) return
        keyed = hit
        if (hit.outer) return
        latch(hit.index)
        scroll =
            scroll.coerceIn(hit.index + 1 - InnerSlots, hit.index.toFloat()).coerceIn(0f, maxScroll)
    }

    fun wheel(notches: Float) {
        flingVelocity += FlingFriction * notches
    }

    fun close() {
        open = false
        flingVelocity = 0f
    }

    fun track(offset: Offset?) {
        finger = offset
        if (edgePull == 0f) edgeHeldSeconds = 0f
        if (offset == null) {
            funnelActive = false
            return
        }
        val hit = aimed
        when {
            hit?.outer == false -> {
                latch(hit.index)
                funnelActive = true
            }
            offset.getDistance() < HubRadius.px -> latchedInner = null
        }
    }

    fun dragBy(from: Offset, to: Offset) {
        val delta = (angleAlong(to) - angleAlong(from) + 180f).mod(360f) - 180f
        scrollBy(-delta / InnerSlotAngle)
    }

    fun scrollBy(slots: Float): Boolean {
        val before = scroll
        scroll = (before + slots).coerceIn(0f, maxScroll)
        return scroll != before
    }

    fun SemanticsPropertyReceiver.innerScroll() {
        val slot = RowArcHeight.px
        verticalScrollAxisRange = ScrollAxisRange({ scroll * slot }, { maxScroll * slot })
        getScrollViewportLength { InnerSlots * slot }
        scrollBy { _, y -> scrollBy(y / slot) }
    }

    fun advanceScroll(seconds: Float) {
        val edgeSpeed =
            min(EdgeScrollSpeed + EdgeScrollAcceleration * edgeHeldSeconds, MaxEdgeScrollSpeed)
        val next = scroll + (edgePull * edgeSpeed + flingVelocity) * seconds
        scroll = next.coerceIn(0f, maxScroll)
        flingVelocity =
            if (scroll != next || abs(flingVelocity) < MinFlingSpeed) 0f
            else flingVelocity * exp(-FlingFriction * seconds)
        if (edgePull != 0f) {
            edgeHeldSeconds += seconds
            aimed?.takeUnless { it.outer }?.let { latch(it.index) }
        }
    }

    private fun latch(index: Int) {
        latchedInner = index
        outerAnchor = index
    }

    private fun funnelIndex(radius: Float, angle: Float): Int? {
        val index = latchedInner?.takeIf { funnelActive && outer.isNotEmpty() } ?: return null
        val t = ((radius - InnerRadius.px) / (OuterRadius - InnerRadius).px).coerceIn(0f, 1f)
        val sliceStart = (index - scroll) * InnerSlotAngle
        val from = lerp(sliceStart, outerStartAngle, t)
        val to = lerp(sliceStart + InnerSlotAngle, outerStartAngle + outer.size * OuterSlotAngle, t)
        return index.takeIf { angle in from..to }
    }
}

@Composable
fun ArcMenu(
    inner: List<Slice>,
    outer: List<Slice>,
    onPick: (inner: Int, outer: Int?) -> Unit,
    innerTitle: String,
    outerTitle: String,
    enabled: Boolean = true,
    trigger: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val state = remember(density) { ArcMenuState(density) }
    SideEffect {
        state.inner = inner
        state.outer = outer
        state.onPick = onPick
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(36.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                stateDescription = (inner + outer).filter { it.selected }.joinToString { it.label }
                if (!enabled) disabled()
                onClick {
                    state.open()
                    true
                }
            }
            .then(
                if (enabled)
                    Modifier.clip(CircleShape)
                        .indication(interaction, LocalIndication.current)
                        .hoverable(interaction)
                        .onGloballyPositioned { state.hubInWindow = it.boundsInWindow().center }
                        .pointerInput(state) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                state.open()
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                trackGesture(
                                    state,
                                    down,
                                    size.center.toOffset(),
                                    haptics,
                                    sticky = false,
                                )
                            }
                        }
                        .onKeyEvent { it.type == KeyEventType.KeyDown && state.key(it.key) }
                        .focusable(interactionSource = interaction)
                else Modifier
            ),
        Alignment.Center,
    ) {
        trigger()
    }
    val shown = animateFloatAsState(if (state.open) 1f else 0f, spring(0.7f, 600f))
    Menu(veil = { shown.value }) { backdrop ->
        ArcOverlay(state, innerTitle, outerTitle, shown.value, backdrop)
    }
}

@Composable
private fun BoxScope.ArcOverlay(
    state: ArcMenuState,
    innerTitle: String,
    outerTitle: String,
    shown: Float,
    backdrop: Backdrop?,
) {
    if (!state.open && shown == 0f) return
    if (state.open) CoverBeneath()
    val outerOpen by animateFloatAsState(if (state.open && state.latchedInner != null) 1f else 0f)
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current

    BackHandler(state.open, state::close)

    LaunchedEffect(state) {
        val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
        val supportsClick = vibrator.areAllPrimitivesSupported(PRIMITIVE_CLICK)
        val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        snapshotFlow { state.aimed }
            .drop(1)
            .collect { hit ->
                val slice = hit?.let(state::slice) ?: return@collect
                val strength = slice.strength?.coerceIn(0f, 1f)
                if (strength != null && supportsClick) {
                    vibrator.vibrate(
                        VibrationEffect.startComposition()
                            .addPrimitive(PRIMITIVE_CLICK, strength)
                            .compose(),
                        touch,
                    )
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
    }

    LaunchedEffect(state) {
        snapshotFlow { state.edgePull != 0f || state.flingVelocity != 0f }
            .collectLatest { scrolling ->
                if (!scrolling) return@collectLatest
                var previous = withFrameNanos { it }
                while (true) withFrameNanos { now ->
                    state.advanceScroll(((now - previous) / 1e9f).coerceAtMost(0.1f))
                    previous = now
                }
            }
    }

    Box(
        Modifier.matchParentSize()
            .onGloballyPositioned { state.overlayBounds = it.boundsInWindow() }
            .then(
                if (!state.open) Modifier
                else
                    Modifier.pointerInput(state) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                trackGesture(state, down, state.hub, haptics, sticky = true)
                            }
                        }
                        .pointerInput(state) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type != PointerEventType.Scroll) continue
                                    event.changes.forEach {
                                        state.wheel(it.scrollDelta.y)
                                        it.consume()
                                    }
                                }
                            }
                        }
            )
    ) {
        val hub = state.hub
        // Compose drops accessibility nodes whose bounds a later sibling covers, as the outer
        // band's bounds do the inner slices, so expose one band at a time.
        val onOuter = state.keyed?.outer == true
        ArcBand(
            title = innerTitle,
            exposed = state.open && !onOuter,
            onActivate = { state.activate(Hit(false, it)) },
            hub = hub,
            slices = state.inner,
            inner = InnerRadius * shown,
            outer = OuterRadius * shown,
            slotAngle = InnerSlotAngle,
            firstSliceAngle = -state.scroll * InnerSlotAngle,
            startAngle = 0f,
            endAngle = SweepAngle,
            alpha = shown,
            highlighted = state.latchedInner ?: state.aimed?.takeUnless { it.outer }?.index,
            backdrop = backdrop,
            labelWidth = OuterRadius - InnerRadius - BandPadding * 2,
            fadeStart = state.scroll > 0f,
            fadeEnd = state.scroll < state.maxScroll,
            scrolling = { with(state) { innerScroll() } },
        )
        if (outerOpen > 0f) {
            val outerStart by animateFloatAsState(state.outerStartAngle)
            val outerEnd = outerStart + state.outer.size * OuterSlotAngle
            ArcBand(
                title = outerTitle,
                exposed = state.open && onOuter,
                onActivate = { state.activate(Hit(true, it)) },
                hub = hub,
                slices = state.outer,
                inner = OuterRadius,
                outer = OuterRadius + OuterThickness * outerOpen,
                slotAngle = OuterSlotAngle,
                firstSliceAngle = outerStart,
                startAngle = outerStart,
                endAngle = min(outerEnd, state.outerMaxAngle),
                alpha = outerOpen,
                highlighted = state.aimed?.takeIf { it.outer }?.index,
                backdrop = backdrop,
                labelWidth = OuterThickness,
                fadeEnd = outerEnd > state.outerMaxAngle,
                centered = true,
            )
        }
    }
}

@Composable
private fun ArcBand(
    title: String,
    exposed: Boolean,
    onActivate: (Int) -> Unit,
    hub: Offset,
    slices: List<Slice>,
    inner: Dp,
    outer: Dp,
    slotAngle: Float,
    firstSliceAngle: Float,
    startAngle: Float,
    endAngle: Float,
    alpha: Float,
    highlighted: Int?,
    backdrop: Backdrop?,
    labelWidth: Dp,
    fadeStart: Boolean = false,
    fadeEnd: Boolean = false,
    centered: Boolean = false,
    scrolling: SemanticsPropertyReceiver.() -> Unit = {},
) {
    val bandFrom = if (fadeStart) startAngle - slotAngle / 2f else startAngle
    val bandTo = if (fadeEnd) endAngle + slotAngle / 2f else endAngle
    if (outer <= inner || bandTo <= bandFrom) return

    val density = LocalDensity.current
    val visuals = GlassPopupDefaults.visuals()
    val colors = MiuixTheme.colorScheme
    val pressedColor = GlassPopupDefaults.itemPressedColor()
    val textStyle = MiuixTheme.textStyles.footnote1
    val textMeasurer = rememberTextMeasurer(cacheSize = 32)
    val blurred = rememberGraphicsLayer()

    val shadow = visuals.shadow
    val scale = density.density / GlassDefaults.SourceDensity
    val innerPx = with(density) { inner.toPx() }
    val outerPx = with(density) { outer.toPx() }
    val cornerPx = with(density) { BandCorner.toPx() }
    val padPx = with(density) { BandPadding.toPx() }
    val spread = (shadow?.radius ?: 0f) * scale + padPx
    val maxLabelPx = with(density) { ceil(labelWidth.toPx()).toInt().coerceAtLeast(0) }
    val labelRadius = if (centered) innerPx else innerPx + padPx
    val blurPx = with(density) { FadeBlur.toPx() }

    val band =
        remember(innerPx, outerPx, bandFrom, bandTo, cornerPx, spread) {
            Sector(innerPx, outerPx, bandFrom, bandTo, cornerPx, spread)
        }
    val center = band.center
    val shadowPaint =
        remember(shadow, scale) {
            shadow?.let {
                Paint().apply {
                    color = it.color.toArgb()
                    if (it.radius > 0f)
                        maskFilter = BlurMaskFilter(it.radius * scale, BlurMaskFilter.Blur.NORMAL)
                }
            }
        }
    val blurEffect = remember(blurPx) { BlurEffect(blurPx, blurPx, TileMode.Decal) }

    Box(
        Modifier.place(band, hub)
            .graphicsLayer {
                this.alpha = alpha.coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .semantics {
                if (!exposed) return@semantics
                paneTitle = title
                collectionInfo = CollectionInfo(rowCount = slices.size, columnCount = 1)
                scrolling()
            }
            .drawWithContent {
                drawContent()
                if (!fadeStart && !fadeEnd) return@drawWithContent
                fun stop(angle: Float) = (angle + GapHalfAngle) / 360f
                val mid = (bandFrom + bandTo) / 2f
                val mask =
                    Brush.sweepGradient(
                        stop(bandFrom) to if (fadeStart) Color.Transparent else Color.Black,
                        stop(if (fadeStart) min(bandFrom + slotAngle, mid) else bandFrom) to
                            Color.Black,
                        stop(if (fadeEnd) max(bandTo - slotAngle, mid) else bandTo) to Color.Black,
                        stop(bandTo) to if (fadeEnd) Color.Transparent else Color.Black,
                        center = center,
                    )
                val radius = (outerPx + spread) * 2f
                fun maskSweep() =
                    rotate(-(StartAngle + GapHalfAngle), center) {
                        drawCircle(mask, radius, center, blendMode = BlendMode.DstIn)
                    }
                maskSweep()
                blurred.renderEffect = blurEffect
                blurred.blendMode = BlendMode.DstOver
                blurred.record { this@drawWithContent.drawContent() }
                drawLayer(blurred)
                maskSweep()
            }
            .drawBehind {
                if (shadow != null && shadowPaint != null) {
                    translate(shadow.offsetX * scale, shadow.offsetY * scale) {
                        drawIntoCanvas {
                            it.nativeCanvas.drawPath(band.outline.asAndroidPath(), shadowPaint)
                        }
                    }
                }
            }
            .clip(band.shape)
            .then(
                if (backdrop == null) Modifier.background(visuals.containerColor)
                else
                    Modifier.glass(
                        backdrop,
                        GlassShape(0.dp),
                        visuals.style,
                        visuals.alpha,
                        material = visuals.material,
                        shading = false,
                    )
            )
            .drawBehind {
                val inset = GlassPopupDefaults.ItemPressInset.toPx()
                if (highlighted != null && outerPx - innerPx > inset * 2f) {
                    val sliceFrom = firstSliceAngle + highlighted * slotAngle
                    val pad = degrees(inset / max(innerPx, inset)) / 2f
                    if (pad * 2f < slotAngle) {
                        drawPath(
                            sectorPath(
                                center,
                                innerPx + inset,
                                outerPx - inset,
                                sliceFrom + pad,
                                sliceFrom + slotAngle - pad,
                                GlassPopupDefaults.ItemPressRadius.toPx(),
                            ),
                            pressedColor,
                        )
                    }
                }
                if (outerPx - innerPx > padPx * 2f) {
                    val thickness = GlassPopupDefaults.DividerThickness.toPx()
                    for (row in 1 until slices.size) {
                        val angle = firstSliceAngle + row * slotAngle
                        if (
                            angle !in bandFrom..bandTo ||
                                row == highlighted ||
                                row == highlighted?.plus(1)
                        )
                            continue
                        val dir = direction(angle)
                        drawLine(
                            colors.dividerLine,
                            center + dir * (innerPx + padPx),
                            center + dir * (outerPx - padPx),
                            thickness,
                        )
                    }
                }
                for (index in slices.indices) {
                    val angle = firstSliceAngle + (index + 0.5f) * slotAngle
                    if (angle !in (bandFrom - slotAngle)..(bandTo + slotAngle)) continue
                    val slice = slices[index]
                    val layout =
                        textMeasurer.measure(
                            slice.label,
                            textStyle,
                            TextOverflow.MiddleEllipsis,
                            maxLines = 1,
                            constraints = Constraints(maxWidth = maxLabelPx),
                        )
                    val offset =
                        labelRadius + if (centered) (maxLabelPx - layout.size.width) / 2f else 0f
                    rotate(angle - StartAngle, center) {
                        drawText(
                            layout,
                            if (slice.selected) colors.primary else colors.onSurfaceContainer,
                            Offset(center.x + offset, center.y - layout.size.height / 2f),
                        )
                    }
                }
                visuals.stroke?.let {
                    drawPath(band.outline, it.color, style = Stroke(it.width.toPx() * 2f))
                }
            }
    ) {
        if (!exposed) return@Box
        slices.forEachIndexed { index, slice ->
            val from = firstSliceAngle + index * slotAngle
            if (from + slotAngle / 2f !in startAngle..endAngle) return@forEachIndexed
            key(index) {
                val sector =
                    remember(innerPx, outerPx, from, slotAngle) {
                        Sector(innerPx, outerPx, from, from + slotAngle)
                    }
                Spacer(
                    Modifier.place(sector, center).clip(sector.shape).semantics {
                        contentDescription = slice.label
                        selected = slice.selected
                        traversalIndex = index.toFloat()
                        collectionItemInfo = CollectionItemInfo(index, 1, 0, 1)
                        onClick {
                            onActivate(index)
                            true
                        }
                    }
                )
            }
        }
    }
}

private class Sector(
    inner: Float,
    outer: Float,
    from: Float,
    to: Float,
    corner: Float = 0f,
    spread: Float = 0f,
) {
    val outline = sectorPath(Offset.Zero, inner, outer, from, to, corner)
    private val bounds = outline.getBounds().inflate(spread)
    val size = bounds.size
    val center = -bounds.topLeft
    val shape = GenericShape { _, _ -> addPath(outline) }

    init {
        outline.translate(center)
    }
}

private fun Modifier.place(sector: Sector, center: Offset) = layout { measurable, _ ->
    val placeable =
        measurable.measure(
            Constraints.fixed(
                ceil(sector.size.width).toInt().coerceAtLeast(1),
                ceil(sector.size.height).toInt().coerceAtLeast(1),
            )
        )
    layout(0, 0) { placeable.place((center - sector.center).round()) }
}

private suspend fun AwaitPointerEventScope.trackGesture(
    state: ArcMenuState,
    down: PointerInputChange,
    hub: Offset,
    haptics: HapticFeedback,
    sticky: Boolean,
) {
    down.consume()
    state.keyed = null
    state.edgeScrollEnabled = !sticky
    state.flingVelocity = 0f
    val start = down.position - hub
    val hubPx = HubRadius.toPx()
    var dragging =
        if (sticky && state.maxScroll > 0f && state.hitTest(start)?.outer == false) null else false
    if (dragging == false) state.track(start)
    val velocity = VelocityTracker1D(isDataDifferential = false)
    var last = start
    var leftHub = start.getDistance() > hubPx
    try {
        while (true) {
            val change = awaitPointerEvent().changes.find { it.id == down.id } ?: continue
            change.consume()
            val finger = change.position - hub
            val slipped = (finger - start).getDistance() > viewConfiguration.touchSlop
            if (dragging == null && (slipped || !change.pressed)) {
                dragging = change.pressed && isTangential(start, finger)
                if (dragging == false) state.track(start)
            }
            when (dragging) {
                true -> {
                    state.dragBy(last, finger)
                    velocity.addDataPoint(change.uptimeMillis, state.scroll)
                }
                false -> state.track(finger)
                null -> {}
            }
            last = finger
            leftHub = leftHub || finger.getDistance() > hubPx
            if (!change.pressed) break
        }
        if (dragging == true) {
            state.flingVelocity = velocity.calculateVelocity()
            return
        }
        val hit = state.aimed
        if (hit == null) {
            if (leftHub || sticky) state.close()
            return
        }
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        state.pick(hit, stay = sticky)
    } finally {
        state.track(null)
    }
}

private fun isTangential(from: Offset, to: Offset): Boolean {
    val delta = to - from
    return abs(from.x * delta.y - from.y * delta.x) > abs(from.x * delta.x + from.y * delta.y)
}

private fun sectorPath(
    center: Offset,
    inner: Float,
    outer: Float,
    from: Float,
    to: Float,
    corner: Float,
): Path {
    val r = min(corner, (outer - inner) / 2f)
    val half = (to - from) / 2f
    val outerPad = min(degrees(r / outer), half)
    val innerPad = min(degrees(r / max(inner, r)), half)
    fun point(angle: Float, radius: Float) = center + direction(angle) * radius
    fun Path.corner(control: Offset, end: Offset) = quadraticTo(control.x, control.y, end.x, end.y)
    fun Path.arc(radius: Float, start: Float, end: Float) =
        arcTo(Rect(center, radius), start - StartAngle, end - start, false)
    return Path().apply {
        val start = point(from + outerPad, outer)
        moveTo(start.x, start.y)
        arc(outer, from + outerPad, to - outerPad)
        corner(point(to, outer), point(to, outer - r))
        point(to, inner + r).let { lineTo(it.x, it.y) }
        corner(point(to, inner), point(to - innerPad, inner))
        arc(inner, to - innerPad, from + innerPad)
        corner(point(from, inner), point(from, inner + r))
        point(from, outer - r).let { lineTo(it.x, it.y) }
        corner(point(from, outer), start)
        close()
    }
}

private fun direction(along: Float): Offset {
    val rad = (along - StartAngle) * PI.toFloat() / 180f
    return Offset(cos(rad), sin(rad))
}

private fun angleAlong(offset: Offset) =
    (degrees(atan2(offset.y, offset.x)) + StartAngle + GapHalfAngle).mod(360f) - GapHalfAngle

private fun degrees(radians: Float) = radians * 180f / PI.toFloat()
