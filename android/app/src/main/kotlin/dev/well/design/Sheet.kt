package dev.well.design

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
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

// A glass sheet over `backdrop`, of cards in a column that scrolls under its header and, given a
// `bottomAction`, under that too, pinned to its foot.
@Composable
fun Sheet(
    show: Boolean,
    title: String,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    bottomAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Sheet(show, title, backdrop, onDismiss, null, bottomAction) { viewport ->
        Page(viewport, content = content)
    }
}

// A glass sheet whose body, on the `viewport` it's given, is a Page or Pages of them, between a
// header and foot that stay put. Its header's button goes back with `onBack`, if any, or closes.
// TODO: miuix's GlassBottomSheet has no footer, nor pages, and lets a long title run under its
//  actions, so all are built here; drop them for its own once it has them.
@Composable
fun Sheet(
    show: Boolean,
    title: String,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)?,
    bottomAction: (@Composable () -> Unit)? = null,
    onDismissFinished: (() -> Unit)? = null,
    body: @Composable SheetBody.(viewport: Modifier) -> Unit,
) {
    val sheet = remember { SheetBody() }
    GlassBottomSheet(
        show = show,
        backdrop = backdrop,
        insideMargin = DpSize(0.dp, 0.dp),
        progressiveBlur = true,
        scrollOffset = { sheet.scroll.value.toFloat() },
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
        startAction = { Header(title, onBack, onDismiss) },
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
    internal var room: Modifier = Modifier
    internal var scroll by mutableStateOf(ScrollState(0))
    private var height by mutableIntStateOf(0)

    // A column of cards that scrolls on its own. The sheet's header and foot follow the `active`
    // one, and Pages fit it.
    @Composable
    fun Page(
        modifier: Modifier = Modifier,
        active: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val own = rememberScrollState()
        var natural by remember { mutableIntStateOf(0) }
        val fits = natural
        if (active)
            SideEffect {
                scroll = own
                height = fits
            }
        Column(
            modifier
                .fillMaxWidth()
                .verticalScroll(own)
                .onSizeChanged { natural = it.height }
                .padding(padding)
                .then(room)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }

    // miuix-nav's pages on `stack`, as tall as the active one's content.
    @Composable
    fun Pages(stack: NavBackStack, viewport: Modifier, routes: NavEntryBuilder.() -> Unit) {
        val fitted = remember { Animatable(0f) }
        LaunchedEffect(height) {
            if (height == 0) return@LaunchedEffect
            if (fitted.value == 0f) fitted.snapTo(height.toFloat())
            else fitted.animateTo(height.toFloat(), tween(500, easing = NavProgrammaticEasing))
        }
        NavDisplay(
            stack,
            viewport.fillMaxWidth().layout { measurable, constraints ->
                val tall = constraints.constrainHeight(fitted.value.roundToInt())
                val placeable =
                    measurable.measure(constraints.copy(minHeight = tall, maxHeight = tall))
                layout(placeable.width, tall) { placeable.place(0, 0) }
            },
            // Stock, the page pushed over shows through the glass above it, dimmed all over.
            transition = Push,
            effects = NavDisplayEffects(dimAmount = 0f),
            content = routes,
        )
    }
}

// miuix-nav's push, with the page pushed over cut off where the one over it begins, as the glass
// would let it show through.
private val Push =
    object : NavTransition by NavTransitions.MiuixDefault {
        override fun Modifier.transformEntry(scope: NavTransitionScope): Modifier =
            with(NavTransitions.MiuixDefault) { transformEntry(scope) }
                .drawWithContent {
                    // It drifts a quarter of the way out as the other comes all the way in.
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

// Given as the start action, as that's the only way in, filling the row the title would.
@Composable
private fun Header(title: String, onBack: (() -> Unit)?, onClose: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassIconButton(
            onClick = onBack ?: onClose,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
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
        Text(
            title,
            Modifier.padding(horizontal = 12.dp + GlassBottomSheetDefaults.ButtonSize + 8.dp),
            color = colors.onSurface,
            fontSize = MiuixTheme.textStyles.title4.fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// The body, given what goes on its viewport and what makes room at the end of what scrolls in it.
// It fades out under the foot as the foot fades in its blur of it, as the header shows it.
@Composable
private fun Footed(
    foot: (@Composable () -> Unit)?,
    under: Boolean,
    body: @Composable (viewport: Modifier, room: Modifier) -> Unit,
) {
    if (foot == null)
        return body(Modifier, Modifier.navigationBarsPadding().padding(bottom = 16.dp))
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
            Modifier.padding(bottom = with(LocalDensity.current) { height.toDp() }),
        )
        Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { height = it.height }) {
            Band(layer, under, Modifier.matchParentSize())
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = 12.dp, top = 12.dp, end = 12.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                foot()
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
