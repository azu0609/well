package computer.bake.well.composer

import android.graphics.RuntimeShader
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.dictation.Dictation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class Aim {
    Insert,
    Cancel,
    Send,
}

private val Thickness = 64.dp
private val Lift = 136.dp
private val Gap = 56.dp
private val Moat = 20.dp
private val Rise = 28.dp
private val Fade = 56.dp
private val ShowSpring = spring<Float>(dampingRatio = 0.82f, stiffness = 500f)
private val AimSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 520f)
private val FocusSpring = spring<Float>(dampingRatio = 0.85f, stiffness = 300f)

class Arcs(val width: Float, val height: Float, anchor: Offset, density: Density) {
    val thickness = with(density) { Thickness.toPx() }
    val radius = width.coerceAtLeast(1f) * 1.2f
    val crown = anchor.y - with(density) { Lift.toPx() }
    val center = Offset(width / 2f, crown + radius)
    private val gapWidth = with(density) { Gap.toPx() }
    val gap = degrees(asin((gapWidth / 2f / radius).coerceIn(-1f, 1f)))
    val cap = degrees(thickness / 2f / radius)
    val label = degrees(asin(((gapWidth + width) / 4f / radius).coerceIn(-1f, 1f)))
    val dome = radius - thickness / 2f - with(density) { Moat.toPx() }

    fun band(side: Float, grow: Float): Path {
        val half = thickness * (1f + 0.15f * grow) / 2f
        val near = 270f + side * (gap + cap)
        val edge = degrees(asin((width / 2f / (radius - half).coerceAtLeast(1f)).coerceIn(-1f, 1f)))
        val far = 270f + side * (edge + 6f)
        val tip = center + Offset(cos(radians(near)), sin(radians(near))) * radius
        return Path().apply {
            arcTo(Rect(center, radius + half), far, near - far, true)
            arcTo(Rect(tip, half), near, -side * 180f, false)
            arcTo(Rect(center, radius - half), near, far - near, false)
            close()
        }
    }

    val domed: Path by lazy {
        val edge = degrees(asin((width / 2f / dome.coerceAtLeast(1f)).coerceIn(-1f, 1f))) + 6f
        val bottom = maxOf(height + 8f, center.y - dome + 8f)
        Path().apply {
            arcTo(Rect(center, dome), 270f - edge, edge * 2f, true)
            lineTo(width + 8f, bottom)
            lineTo(-8f, bottom)
            close()
        }
    }

    fun aim(finger: Offset, last: Aim): Aim {
        val reach = finger - center
        val distance = reach.getDistance()
        val angle = degrees(atan2(reach.x, -reach.y))
        return when {
            distance < dome -> Aim.Insert
            distance < radius - thickness / 2f || abs(angle) < gap -> last
            angle < 0f -> Aim.Cancel
            else -> Aim.Send
        }
    }
}

@Composable
internal fun Modifier.holdToDictate(
    state: ComposerState,
    onSend: () -> Unit,
    onTap: (() -> Unit)? = null,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val send by rememberUpdatedState(onSend)
    val tap by rememberUpdatedState(onTap)
    var placed by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onPlaced { placed = it }
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val tapped = tap
                if (tapped != null) {
                    val ended =
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation() != null
                        }
                    if (ended == true) tapped()
                    if (ended != null) return@awaitEachGesture
                }
                if (state.transcribing || state.dictating) return@awaitEachGesture
                if (!state.dictation.permitted) {
                    state.dictation.askPermission()
                    return@awaitEachGesture
                }
                val coordinates = placed ?: return@awaitEachGesture
                fun PointerInputChange.inRoot() = coordinates.localToRoot(position)
                val held = currentEvent.changes.firstOrNull { it.id == down.id } ?: down
                val root = coordinates.findRootCoordinates().size
                val arcs = Arcs(root.width.toFloat(), root.height.toFloat(), held.inRoot(), this)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                val finish = state.dictate(arcs, send)
                var release = Aim.Cancel
                try {
                    while (true) {
                        val change =
                            awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) {
                            release = state.aim
                            break
                        }
                        val aim = arcs.aim(change.inRoot(), state.aim)
                        if (aim != state.aim) {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                        state.aim = aim
                    }
                } finally {
                    finish(release)
                }
            }
        }
}

@Composable
fun DictationOverlay(state: ComposerState, dictation: Dictation) {
    val shown by animateFloatAsState(if (state.dictating) 1f else 0f, ShowSpring)
    val arcs = state.arcs
    if (arcs == null || shown == 0f) return

    val partial by dictation.partial.collectAsState()
    var spoken by remember(arcs) { mutableStateOf("") }
    if (state.dictating && partial.isNotEmpty()) spoken = partial

    val flow = remember { mutableFloatStateOf(0f) }
    val voice = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(dictation) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
            val target = dictation.level.value
            val current = voice.floatValue
            val rate = if (target > current) 14f else 4.5f
            val next = current + (target - current) * (1f - exp(-rate * dt))
            voice.floatValue = next
            flow.floatValue += dt * (0.45f + 2.2f * next)
        }
    }

    val insert by animateFloatAsState(if (state.aim == Aim.Insert) 1f else 0f, AimSpring)
    val cancel by animateFloatAsState(if (state.aim == Aim.Cancel) 1f else 0f, AimSpring)
    val send by animateFloatAsState(if (state.aim == Aim.Send) 1f else 0f, AimSpring)
    val focus =
        animateFloatAsState(
            when (state.aim) {
                Aim.Cancel -> -1f
                Aim.Insert -> 0f
                Aim.Send -> 1f
            },
            FocusSpring,
        )

    val colors = MiuixTheme.colorScheme
    val styles = MiuixTheme.textStyles
    val dark = colors.surface.luminance() < 0.5f
    val measurer = rememberTextMeasurer()
    val resources = LocalResources.current
    val shader = remember { RuntimeShader(AuroraShader) }
    val basePalette = materialAurora()
    val cancelPalette =
        remember(colors.error, colors.errorContainer, basePalette, dark) {
            val err = if (dark) colors.error else lerp(colors.errorContainer, colors.error, 0.28f)
            AuroraPalette(
                core = err,
                drift = lerp(err, basePalette.drift, 0.30f),
                edge = lerp(err, basePalette.edge, 0.35f),
            )
        }
    val noopUnderlay: DrawScope.() -> Unit = remember { {} }
    val backdrop =
        rememberLayerBackdrop(backgroundColor = colors.surface, onDrawUnderlay = noopUnderlay)
    val material = remember(dark) { GlassMaterials.puredThinGlass(dark) }

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
        Canvas(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            drawRect(colors.surface, alpha = if (dark) 0.52f else 0.42f)
            aurora(
                shader = shader,
                horizon = arcs.crown + arcs.thickness * 0.45f,
                focus = focus.value,
                time = flow.floatValue,
                level = voice.floatValue,
                dark = dark,
                palette = basePalette.mix(cancelPalette, cancel),
            )
        }

        Box(Modifier.fillMaxSize().graphicsLayer { translationY = Rise.toPx() * (1f - shown) }) {
            ArcPane(arcs.domed, backdrop, material, dark, insert, colors.primary)
            ArcPane(arcs.band(-1f, cancel), backdrop, material, dark, cancel, colors.error)
            ArcPane(arcs.band(1f, send), backdrop, material, dark, send, colors.primary)

            Canvas(Modifier.fillMaxSize()) {
                fun write(
                    layout: TextLayoutResult,
                    color: Color,
                    angle: Float,
                    y: Float,
                    pivot: Float = 0.5f,
                    alpha: Float = 1f,
                ) =
                    rotate(angle, arcs.center) {
                        drawText(
                            layout,
                            color,
                            Offset(
                                arcs.center.x - layout.size.width / 2f,
                                y - layout.size.height * pivot,
                            ),
                            alpha,
                        )
                    }
                fun label(@StringRes text: Int, aimed: Float, tint: Color, angle: Float, y: Float) =
                    measurer.measure(resources.getString(text), styles.title4).also {
                        write(it, lerp(colors.onSurface, tint, aimed), angle, y)
                    }
                fun hint(
                    @StringRes text: Int,
                    aimed: Float,
                    tint: Color,
                    angle: Float,
                    y: Float,
                    pivot: Float,
                ) {
                    if (aimed <= 0f) return
                    write(
                        measurer.measure(resources.getString(text), styles.body2),
                        tint,
                        angle,
                        y,
                        pivot,
                        aimed.coerceAtMost(1f),
                    )
                }
                fun above(grow: Float) =
                    arcs.crown - arcs.thickness * (1f + 0.15f * grow) / 2f - 8.dp.toPx()

                val insertY = arcs.center.y - arcs.dome + 28.dp.toPx()
                val inserted = label(R.string.insert, insert, colors.primary, 0f, insertY)
                label(R.string.cancel, cancel, colors.error, -arcs.label, arcs.crown)
                label(R.string.send, send, colors.primary, arcs.label, arcs.crown)

                hint(
                    R.string.release_to_insert,
                    insert,
                    colors.primary,
                    0f,
                    insertY + inserted.size.height / 2f + 2.dp.toPx(),
                    0f,
                )
                hint(
                    R.string.release_to_cancel,
                    cancel,
                    colors.error,
                    -arcs.label,
                    above(cancel),
                    1f,
                )
                hint(R.string.release_to_send, send, colors.primary, arcs.label, above(send), 1f)
            }

            Transcript(spoken, arcs, alpha = 1f - 0.55f * cancel)
        }
    }
}

@Composable
private fun Transcript(text: String, arcs: Arcs, alpha: Float) {
    val ink = MiuixTheme.colorScheme.onSurface
    val style = MiuixTheme.textStyles.title4
    val measurer = rememberTextMeasurer()
    val line =
        remember(text, style, measurer) {
            measurer.measure(text.replace('\n', ' '), style, softWrap = false, maxLines = 1)
        }
    Canvas(Modifier.fillMaxSize()) {
        val fade = Fade.toPx()
        val width = line.size.width
        val head = minOf((size.width - width) / 2f, size.width - fade - width)
        val rtl = line.getParagraphDirection(0) == ResolvedTextDirection.Rtl
        val left = if (rtl) size.width - head - width else head
        val bottom = arcs.crown - arcs.thickness / 2f - 48.dp.toPx()
        val edge =
            Brush.horizontalGradient(
                listOf(ink.copy(alpha = 0f), ink),
                startX = (if (rtl) size.width else 0f) - left,
                endX = (if (rtl) size.width - fade else fade) - left,
            )
        drawText(line, edge, Offset(left, bottom - line.size.height), alpha)
    }
}

@Composable
private fun ArcPane(
    outline: Path,
    backdrop: Backdrop,
    material: GlassMaterial,
    dark: Boolean,
    aimed: Float,
    tint: Color,
) {
    val wash = if (dark) Color.White else MiuixTheme.colorScheme.surface
    val bounds = outline.getBounds()
    val local = Path().apply { addPath(outline, -bounds.topLeft) }
    Spacer(
        Modifier.layout { measurable, _ ->
                val placeable =
                    measurable.measure(
                        Constraints.fixed(
                            ceil(bounds.width).toInt().coerceAtLeast(1),
                            ceil(bounds.height).toInt().coerceAtLeast(1),
                        )
                    )
                layout(0, 0) {
                    placeable.place(bounds.left.roundToInt(), bounds.top.roundToInt())
                }
            }
            .clip(GenericShape { _, _ -> addPath(local) })
            .glass(backdrop, GlassShape(0.dp), material = material, shading = false)
            .drawBehind {
                if (aimed > 0f) {
                    drawPath(local, wash, alpha = (if (dark) 0.14f else 0.45f) * aimed)
                    drawPath(local, tint, alpha = 0.16f * aimed)
                }
                val rim =
                    lerp(
                        Color.White.copy(alpha = if (dark) 0.16f else 0.75f),
                        tint.copy(alpha = if (dark) 0.45f else 0.35f),
                        aimed,
                    )
                drawPath(local, rim, style = Stroke(1.6.dp.toPx()))
            }
    )
}

private fun degrees(radians: Float) = radians * 180f / PI.toFloat()

private fun radians(degrees: Float) = degrees * PI.toFloat() / 180f
