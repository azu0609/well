package computer.bake.well.widget

import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import computer.bake.well.design.Readable
import computer.bake.well.model.Draft
import computer.bake.well.net.Board
import computer.bake.well.net.WellException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val HomeMargin = 28.dp
internal val HomeGap = 10.dp
internal val HomePadding = 16.dp

@Composable
internal fun HomeSurface(draft: Draft, active: Boolean, fallback: @Composable () -> Unit) {
    val host = draft.host
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    key(host, host.address) {
        var board by remember { mutableStateOf<Board?>(null) }
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    try {
                        host.server.home().collect { board = it }
                    } catch (e: WellException) {
                        if (e.status in 400..499) break
                        delay(2_000)
                    }
                }
            }
        }
        val current = board
        if (current?.html == null) fallback()
        else Surface(draft, active, current.html, current.data, fallback)
    }
}

private fun Draft.state(data: JsonElement) = buildJsonObject {
    put("host", host.name)
    put("dir", dir)
    put("online", host.online)
    put("data", data)
    putJsonObject("sessions") {
        val all = host.sessions.orEmpty()
        put("total", all.size)
        put("running", all.count { it.running })
        put("unread", all.count { it.ready })
    }
}

@Composable
private fun Surface(
    draft: Draft,
    active: Boolean,
    html: String,
    data: JsonElement,
    fallback: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var height by remember { mutableStateOf(0.dp) }
    val browser = remember {
        Browser(context) { word ->
            word.height?.let { height = it.coerceIn(0f, TALLEST).dp }
        }
    }
    if (browser.gone || height == 0.dp) fallback()
    if (browser.gone) return
    val css = homeStyle()
    val scale = LocalDensity.current.fontScale
    LaunchedEffect(browser, css, scale) {
        browser.view.settings.textZoom = (scale * 100).toInt()
        browser.dress(css)
    }
    val current by rememberUpdatedState(draft)
    val latest by rememberUpdatedState(data)
    LaunchedEffect(browser, html) {
        var first = true
        snapshotFlow { current.state(latest) }
            .collect { state ->
                browser.home(state, if (first) html else null)
                first = false
            }
    }
    LifecycleStartEffect(browser, active) {
        if (active) browser.view.onResume() else browser.view.onPause()
        onStopOrDispose {
            if (active && !browser.gone) {
                browser.view.clearFocus()
                browser.view.onPause()
            }
        }
    }
    AndroidView(
        factory = {
            object : FrameLayout(it) {
                init {
                    addView(browser.view)
                }

                override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit
            }
        },
        modifier = Modifier.fillMaxWidth().height(height.coerceAtLeast(1.dp)),
        onRelease = {
            it.removeAllViews()
            browser.view.destroy()
        },
    )
}

@Composable
private fun homeStyle(): String {
    val fonts = MiuixTheme.textStyles
    return look(home = true) +
        """
        :root {
            --margin: ${HomeMargin.value}px;
            --gap: ${HomeGap.value}px;
            --padding: ${HomePadding.value}px;
            --radius: ${CardDefaults.CornerRadius.value}px;
            --title-size: ${fonts.title1.fontSize.value}px;
            --body-size: ${fonts.body1.fontSize.value}px;
            --caption-size: ${fonts.footnote1.fontSize.value}px;
            --readable-width: ${Readable.value}px;
        }
        html, body { overflow: clip !important; }
        html { touch-action: none; }
        .grid { display: grid; gap: var(--gap); }
        .tile { background: var(--surface-container); padding: var(--padding); border-radius: var(--radius); min-width: 0; }
    """
}
