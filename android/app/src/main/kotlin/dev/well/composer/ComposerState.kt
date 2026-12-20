package dev.well.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextRange
import dev.well.Well
import dev.well.net.WellException
import dev.well.session.Destination
import dev.well.session.describe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class ComposerState(private val well: Well, private val scope: CoroutineScope) {
    private val dictation = well.platform.dictation
    private val prompts = well.platform.prefs

    val field = TextFieldState()

    private var prompt: String? = null

    var output by mutableStateOf<String?>(null)

    var focusRequested by mutableStateOf(false)
    var uploading by mutableIntStateOf(0)

    val previews = mutableStateMapOf<String, ImageBitmap>()

    var busy by mutableStateOf(false)
        private set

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

    private fun switch(destination: Destination): String {
        val key = destination.session?.let { "$PROMPT.${destination.host.id}.$it" } ?: PROMPT
        if (key != prompt) {
            prompt?.let { prompts[it] = field.text.toString().ifEmpty { null } }
            prompt = key
            field.setTextAndPlaceCursorAtEnd(prompts[key].orEmpty())
        }
        return key
    }

    suspend fun compose(destination: Destination) {
        val key = switch(destination)
        snapshotFlow { field.text.toString() }
            .collect { if (prompt == key) prompts[key] = it.ifEmpty { null } }
    }

    fun input(text: String) {
        well.destination?.let(::switch)
        field.setTextAndPlaceCursorAtEnd(text)
        focusRequested = true
    }

    fun restore(text: String) {
        field.edit {
            val restored = restored(asCharSequence(), text)
            replace(0, length, restored)
            selection = TextRange(restored.length)
        }
    }

    private fun restored(typed: CharSequence, text: String): String =
        typed.trimEnd().let { if (it.isEmpty()) text else "$it\n$text" }

    private suspend fun command(destination: Destination, text: String) {
        val host = destination.host
        val dir = destination.dir
        val effect = host.server.command(dir, destination.session, text)
        if (destination !== well.destination || destination.host !== host || destination.dir != dir)
            throw WellException("Command finished in another chat")
        effect.open?.let { path ->
            if (path.isEmpty()) well.newChat(host, dir) else well.open(host, path)
        }
        val target = well.destination ?: return
        effect.set?.let { target.use(it) }
        if (effect.compact) well.chat?.compact()
        if (target !== well.destination) return
        effect.input?.let(::input)
        effect.copy?.let(well.platform::copy)
        val note = effect.note ?: effect.set?.let(::describe)
        if (!note.isNullOrBlank()) {
            if ('\n' in note || note.length > 120) output = note else well.toast(note)
        }
        if (effect.quit) well.platform.quit()
    }

    fun submit(destination: Destination) {
        val text = field.text.toString().trim()
        if (busy || text.isBlank()) return
        field.clearText()
        previews.clear()
        val slash = isCommand(text)
        if (!slash) sent++
        busy = true
        val from = prompt
        scope.launch {
            try {
                if (slash) command(destination, text) else destination.send(text)
            } catch (e: WellException) {
                if (from == prompt) restore(text)
                else from?.let { prompts[it] = restored(prompts[it].orEmpty(), text) }
                well.toast(e.message)
            } finally {
                busy = false
            }
        }
    }

    private companion object {
        const val PROMPT = "prompt"
    }
}

internal fun isCommand(text: String): Boolean =
    text.startsWith('/') && '/' !in text.drop(1).takeWhile { !it.isWhitespace() }
