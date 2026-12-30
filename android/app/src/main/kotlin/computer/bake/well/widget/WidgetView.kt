package computer.bake.well.widget

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun rememberWidgets(key: Any): Widgets {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val widgets = remember(key) { Widgets(context, scope) }
    val look = look()
    val fontScale = LocalDensity.current.fontScale
    LaunchedEffect(widgets, look, fontScale) { widgets.dress(look, fontScale) }
    DisposableEffect(widgets) { onDispose(widgets::close) }
    return widgets
}

private fun Color.css() = toArgb().let { "#%06x%02x".format(it and 0xffffff, it ushr 24) }

@Composable
internal fun look(home: Boolean = false): String {
    val colors = MiuixTheme.colorScheme
    val scheme = if (colors.surface.luminance() < 0.5f) "dark" else "light"
    val variables =
        mapOf(
            "surface" to if (home) colors.surface else colors.surfaceContainer,
            "surface-container" to colors.surfaceContainer,
            "fill" to colors.onSurface.copy(alpha = 0.07f),
            "line" to colors.dividerLine,
            "text" to colors.onSurface,
            "muted" to colors.onSurfaceVariantSummary,
            "accent" to colors.primary,
            "on-accent" to colors.onPrimary,
        )
    return variables.entries.joinToString("", ":root{color-scheme:$scheme;", "}") { (name, color) ->
        "--$name:${color.css()};"
    }
}

@Composable
fun Offstage(widgets: Widgets, modifier: Modifier = Modifier) =
    AndroidView({ widgets.offstage }, modifier)

@Composable
fun WidgetView(markup: Markup, widgets: Widgets, covered: () -> Dp) {
    val widget = remember(widgets, markup) { widgets.widget(markup) }
    val shot = widget.shot
    val density = LocalDensity.current
    val height = with(density) { widget.height.toDp() }
    val view = remember { BringIntoViewRequester() }
    val below = with(density) { (covered() + 12.dp).toPx() }
    LaunchedEffect(widget.field, below) {
        widget.field?.let {
            view.bringIntoView(Rect(0f, it.first.toFloat(), 1f, it.last + below))
        }
    }
    Box(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .bringIntoViewRequester(view)
            .onSizeChanged { widgets.fit(it.width) },
        contentAlignment = Alignment.Center,
    ) {
        if (shot == null)
            Box(Modifier.height(72.dp), contentAlignment = Alignment.Center) {
                InfiniteProgressIndicator(
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    size = 20.dp,
                )
            }
        else {
            val claim = remember { arrayOfNulls<Slot>(1) }
            AndroidView(
                { Slot(it, widgets) },
                Modifier.fillMaxWidth().height(height).sideways { claim[0]?.claim() },
                onReset = Slot::reset,
                onRelease = Slot::reset,
            ) {
                claim[0] = it
                it.show(widget)
            }
        }
    }
}

// Sideways drags wake the widget, for it to scroll or drag by.
private fun Modifier.sideways(onDrag: () -> Unit) =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                change.consume()
                onDrag()
            }
        }
    }
