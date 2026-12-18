package dev.well.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextRange
import dev.well.Well
import dev.well.net.WellException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class ComposerState(private val well: Well, private val scope: CoroutineScope, text: String = "") {
    private val dictation = well.platform.dictation

    val field = TextFieldState(text)

    var focusRequested by mutableStateOf(false)
    var uploading by mutableIntStateOf(0)

    // Pictures of what was uploaded, by the path a message mentions it as.
    val previews = mutableStateMapOf<String, ImageBitmap>()

    var busy by mutableStateOf(false)
        private set

    // Counts the messages sent.
    var sent by mutableIntStateOf(0)
        private set

    var dictating by mutableStateOf(false)
        private set

    var arcs by mutableStateOf<Arcs?>(null)
        private set

    var aim by mutableStateOf(Aim.Insert)

    private var listening: Deferred<Boolean>? = null
    private var finishing: Job? = null

    fun dictate(arcs: Arcs) {
        finishing?.cancel()
        finishing = null
        this.arcs = arcs
        aim = Aim.Insert
        dictating = true
        listening = scope.async {
            val started =
                try {
                    dictation.start()
                } catch (e: WellException) {
                    well.toast(e.message)
                    false
                }
            if (!started) dictating = false
            started
        }
    }

    fun dictated(onSend: () -> Unit) {
        val release = aim
        dictating = false
        val started = listening ?: return
        listening = null
        finishing = scope.launch {
            if (release == Aim.Cancel || !started.await()) {
                dictation.cancel()
                return@launch
            }
            val heard =
                try {
                    dictation.finish().trim()
                } catch (e: WellException) {
                    well.toast(e.message)
                    return@launch
                }
            if (heard.isNotEmpty()) insert(heard, open = true)
            if (release == Aim.Send) onSend()
        }
    }

    // Spaced off from what is around it; `open` leaves the end for more typing.
    fun insert(mention: String, open: Boolean = false) {
        field.edit {
            val text = asCharSequence()
            val at = selection.max
            val lead = if (at > 0 && !text[at - 1].isWhitespace()) " " else ""
            val trail = if (open || at < text.length && text[at].isWhitespace()) "" else " "
            val inserted = lead + mention + trail
            replace(at, at, inserted)
            selection = TextRange(at + inserted.length)
        }
    }

    // Puts back a message that was sent, after whatever is typed.
    fun restore(text: String) {
        field.edit {
            val typed = asCharSequence().trimEnd()
            val restored = if (typed.isEmpty()) text else "$typed\n$text"
            replace(0, length, restored)
            selection = TextRange(restored.length)
        }
    }

    fun submit(text: String, send: suspend (String) -> Unit) {
        if (busy || text.isBlank()) return
        field.clearText()
        previews.clear()
        sent++
        busy = true
        scope.launch {
            try {
                send(text)
            } catch (e: WellException) {
                restore(text)
                well.toast(e.message)
            } finally {
                busy = false
            }
        }
    }
}
