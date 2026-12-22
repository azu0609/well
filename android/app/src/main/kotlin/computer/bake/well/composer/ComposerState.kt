package computer.bake.well.composer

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
import computer.bake.well.R
import computer.bake.well.model.Destination
import computer.bake.well.model.Draft
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import computer.bake.well.model.mention
import computer.bake.well.net.WellException
import computer.bake.well.platform.Attachment
import computer.bake.well.platform.Shared
import computer.bake.well.platform.decodeImage
import computer.bake.well.text.Verbatim
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

class ComposerState(private val well: Well, private val scope: CoroutineScope) {
    private val dictation = well.dictation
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

    var transcribing by mutableStateOf(false)
        private set

    fun dictate(arcs: Arcs, onSend: () -> Unit): (Aim) -> Unit {
        val destination = well.destination
        val original = field.text.toString()
        val release = CompletableDeferred<Aim>()
        this.arcs = arcs
        aim = Aim.Insert
        dictating = true
        val listening =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    val heard = dictation.listen(release).trim()
                    if (heard.isEmpty() || destination !== well.destination) return@launch
                    val send = release.await() == Aim.Send && field.text.contentEquals(original)
                    insert(heard, open = true)
                    if (send) onSend()
                } catch (e: WellException) {
                    well.toast(e.phrase)
                } finally {
                    dictating = false
                    transcribing = false
                }
            }
        return { action ->
            if (action == Aim.Cancel) listening.cancel()
            else if (listening.isActive) {
                dictating = false
                transcribing = true
                release.complete(action)
            }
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

    fun attach(host: Host, previewSize: Int, source: suspend () -> List<Attachment>) = well.launch {
        val attachments = source()
        if (attachments.isEmpty()) return@launch
        uploading++
        try {
            attachments.forEach { attachment ->
                val path = host.server.upload(attachment.name, attachment.data)
                val preview =
                    if (attachment.image) decodeImage(attachment.data, previewSize) else null
                if (preview != null) previews[path] = preview
                insert(mention(path))
            }
        } finally {
            uploading--
        }
    }

    fun receive(draft: Draft, shared: Shared, previewSize: Int) {
        switch(draft)
        shared.text?.let(::append)
        attach(draft.host, previewSize) { well.platform.read(shared.files) }
        focusRequested = true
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

    fun append(text: String) {
        field.edit {
            val appended = appended(asCharSequence(), text)
            replace(0, length, appended)
            selection = TextRange(appended.length)
        }
    }

    private fun appended(typed: CharSequence, text: String): String =
        typed.trimEnd().let { if (it.isEmpty()) text else "$it\n$text" }

    private suspend fun command(destination: Destination, text: String) {
        val host = destination.host
        val dir = destination.dir
        val effect = host.server.command(dir, destination.session, text)
        if (destination !== well.destination || destination.host !== host || destination.dir != dir)
            throw WellException(R.string.command_elsewhere)
        effect.open?.let { path ->
            if (path.isEmpty()) well.newChat(host, dir) else well.open(host, path)
        }
        val target = well.destination ?: return
        for (entry in effect.inbox) target.deliver(entry)
        if (target !== well.destination) return
        effect.input?.let(::input)
        effect.clipboard?.let(well.platform::copy)
        val note = effect.output.trimEnd('\n')
        if (note.isNotBlank()) {
            if ('\n' in note || note.length > 120) output = note else well.toast(Verbatim(note))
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
                if (from == prompt) append(text)
                else from?.let { prompts[it] = appended(prompts[it].orEmpty(), text) }
                well.toast(e.phrase)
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
