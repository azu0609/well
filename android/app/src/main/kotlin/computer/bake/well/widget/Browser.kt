package computer.bake.well.widget

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.view.WindowInsets
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable internal data class Field(val top: Float, val bottom: Float)

@Serializable
internal data class Word(
    val id: Int? = null,
    val height: Float? = null,
    val field: Field? = null,
    val written: Boolean = false,
    val ready: Boolean = false,
)

private val Loose = Json { ignoreUnknownKeys = true }

// One page holding every widget in a sandboxed frame of its own, with no way out to the network.
@SuppressLint("SetJavaScriptEnabled")
internal class Browser(context: Context, private val hear: (Word) -> Unit) {
    val view = WebView(context)
    private val ready = CompletableDeferred<Unit>()
    private var written = CompletableDeferred<Unit>()

    var gone by mutableStateOf(false)
        private set

    init {
        view.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
        }
        // Glass bars draw the chat again to blur it, and a WebView drawn twice a frame drops tiles.
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        // The chat makes room for the keyboard; the page must not scroll itself as well.
        view.setOnApplyWindowInsetsListener { _, _ -> WindowInsets.CONSUMED }
        view.isVerticalScrollBarEnabled = false
        view.overScrollMode = WebView.OVER_SCROLL_NEVER
        view.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ) = true

                override fun onPageFinished(view: WebView, url: String?) = connect()

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean {
                    gone = true
                    return true
                }
            }
        val page = context.assets.open("stage.html").bufferedReader().use { it.readText() }
        view.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
    }

    private fun connect() {
        val (ours, theirs) = view.createWebMessageChannel()
        ours.setWebMessageCallback(
            object : WebMessagePort.WebMessageCallback() {
                override fun onMessage(port: WebMessagePort, message: WebMessage) {
                    val word =
                        runCatching { Loose.decodeFromString<Word>(message.data.orEmpty()) }
                            .getOrNull() ?: return
                    if (word.ready) ready.complete(Unit)
                    hear(word)
                    if (word.written) written.complete(Unit)
                }
            }
        )
        view.postWebMessage(WebMessage("", arrayOf(theirs)), Uri.EMPTY)
    }

    private suspend fun call(function: String, vararg arguments: Any) {
        ready.await()
        val list = arguments.joinToString {
            if (it is String) Json.encodeToString(it) else it.toString()
        }
        suspendCancellableCoroutine { done ->
            view.evaluateJavascript("$function($list)") { done.resume(Unit) }
        }
    }

    suspend fun write(id: Int, html: String, done: Boolean) {
        written = CompletableDeferred()
        call("write", id, html, done)
        written.await()
    }

    suspend fun home(state: JsonObject, html: String?) {
        if (html == null) call("home", state.toString()) else call("home", state.toString(), html)
    }

    suspend fun dress(css: String) = call("dress", css)

    suspend fun show(id: Int) {
        call("show", id)
        painted()
    }

    suspend fun painted() {
        suspendCancellableCoroutine { done ->
            view.postVisualStateCallback(
                0,
                object : WebView.VisualStateCallback() {
                    override fun onComplete(id: Long) = done.resume(Unit)
                },
            )
        }
        suspendCancellableCoroutine { done -> view.postOnAnimation { done.resume(Unit) } }
    }

    fun shoot(): Bitmap? {
        if (gone || view.width == 0 || view.height == 0) return null
        return createBitmap(view.width, view.height).also { view.draw(Canvas(it)) }
    }
}
