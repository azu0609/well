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
import kotlinx.coroutines.launch

class ComposerState(private val well: Well, private val scope: CoroutineScope, text: String = "") {
    private val prefs = well.platform.prefs

    val field = TextFieldState(text)

    var keyboard by mutableStateOf(prefs[KEYBOARD] == "1" || text.isNotEmpty())
        private set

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
    var cancelArmed by mutableStateOf(false)

    fun useKeyboard(on: Boolean) {
        keyboard = on
        focusRequested = on
        prefs[KEYBOARD] = if (on) "1" else null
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
        focusRequested = keyboard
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

    private companion object {
        const val KEYBOARD = "composer.keyboard"
    }
}
