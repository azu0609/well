package computer.bake.well.widget

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TALLEST = 4000f
private const val SETTLE = 300L
private const val YIELD = 1000L

@Stable
class Widget internal constructor(internal val id: Int) {
    internal var html = ""
    internal var open = true
    internal var written = 0
    internal var closed = false
    internal var stale = true

    var height by mutableIntStateOf(0)
        internal set

    var shot by mutableStateOf<Bitmap?>(null)
        internal set

    // The text field being typed into, in pixels from the widget's top.
    internal var field by mutableStateOf<IntRange?>(null)
}

// A chat's widgets share one browser: in the slot of the one last touched, or else offstage, taking
// the screenshots every other slot shows.
@Stable
class Widgets(private val context: Context, private val scope: CoroutineScope) {
    private val all = mutableStateListOf<Widget>()
    private val work = Channel<Unit>(Channel.CONFLATED)
    private val turn = Mutex()
    private val density = context.resources.displayMetrics.density
    private var browser: Browser? = null
    private var slot: Slot? = null
    private var touched = 0L
    private var look = ""
    private var zoom = 100
    private var width = 0

    internal val offstage =
        Host(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

    internal val gone
        get() = browser?.gone == true

    val extent
        get() = all.sumOf { if (it.shot == null) 0 else it.height }

    init {
        scope.launch {
            for (signal in work) {
                while (true) refresh(all.firstOrNull { it.stale } ?: break)
                turn.withLock { if (slot == null) browser?.view?.onPause() }
            }
        }
    }

    // A reply still streaming only ever adds to its last widget.
    internal fun widget(markup: Markup): Widget {
        val widget =
            all.find { it.html == markup.text }
                ?: all.find { it.open && markup.text.startsWith(it.html) }
                ?: Widget(all.size).also(all::add)
        if (widget.html != markup.text || widget.open != markup.open) {
            widget.html = markup.text
            widget.open = markup.open
            expire(widget)
        }
        return widget
    }

    internal fun dress(css: String, fontScale: Float) {
        look = css
        zoom = (fontScale * 100).toInt()
        val browser = browser ?: return
        scope.launch {
            browser.view.settings.textZoom = zoom
            browser.dress(css)
            expireAll()
        }
    }

    internal fun fit(width: Int) {
        if (width == this.width) return
        this.width = width
        expireAll()
    }

    private fun expire(widget: Widget) {
        widget.stale = true
        work.trySend(Unit)
    }

    private fun expireAll() {
        all.forEach { it.stale = true }
        work.trySend(Unit)
    }

    private suspend fun browser() =
        browser
            ?: Browser(context, ::hear).also {
                browser = it
                it.view.settings.textZoom = zoom
                offstage.addView(it.view, FrameLayout.LayoutParams(width, 1))
                it.dress(look)
            }

    private fun pixels(length: Float) = ceil(length.coerceIn(0f, TALLEST) * density).toInt()

    private fun hear(word: Word) {
        val widget = all.getOrNull(word.id ?: return) ?: return
        if (word.height == null) {
            widget.field = word.field?.let { pixels(it.top)..pixels(it.bottom) }
            return
        }
        val height = pixels(word.height)
        if (height == widget.height) return
        widget.height = height
        expire(widget)
    }

    private suspend fun refresh(widget: Widget) {
        widget.stale = false
        if (width == 0) return
        val browser = browser()
        turn.withLock {
            browser.view.onResume()
            write(browser, widget)
        }
        if (widget.height == 0) return
        rest(widget)
        turn.withLock {
            browser.view.onResume()
            if (slot?.widget !== widget) {
                slot?.let(::leave)
                offstage.updateViewLayout(
                    browser.view,
                    FrameLayout.LayoutParams(width, widget.height),
                )
                browser.show(widget.id)
            }
            browser.painted()
            widget.shot = browser.shoot() ?: widget.shot
        }
    }

    private suspend fun write(browser: Browser, widget: Widget) {
        val html = widget.html
        val done = !widget.open
        if (widget.written == html.length && widget.closed == done) return
        browser.write(widget.id, html.substring(widget.written), done)
        widget.written = html.length
        widget.closed = done
    }

    private suspend fun rest(widget: Widget) {
        while (true) {
            val here = slot == null || slot?.widget === widget
            val left = touched + (if (here) SETTLE else YIELD) - SystemClock.uptimeMillis()
            if (left <= 0 && (here || slot?.widget?.field == null)) return
            delay(left.coerceAtLeast(100))
        }
    }

    internal fun enter(next: Slot) {
        scope.launch {
            turn.withLock {
                val browser = browser ?: return@withLock
                val widget = next.widget ?: return@withLock
                browser.view.onResume()
                if (slot !== next) {
                    slot?.let(::settle)
                    (browser.view.parent as Host).give(browser.view, next)
                    slot = next
                    browser.show(widget.id)
                }
                if (slot === next) {
                    next.wake()
                    touched()
                }
            }
        }
    }

    internal fun touched() {
        touched = SystemClock.uptimeMillis()
        slot?.widget?.let(::expire)
    }

    internal fun leave(from: Slot) {
        if (slot !== from) return
        settle(from)
        from.widget?.field = null
        browser?.view?.let {
            it.clearFocus()
            from.give(it, offstage, from.width, from.height)
        }
        slot = null
        work.trySend(Unit)
    }

    private fun settle(from: Slot) {
        from.widget?.let { if (it.stale) it.shot = browser?.shoot() ?: it.shot }
        from.rest()
    }

    fun close() {
        browser?.view?.let {
            (it.parent as Host).removeView(it)
            it.destroy()
        }
        browser = null
    }
}
