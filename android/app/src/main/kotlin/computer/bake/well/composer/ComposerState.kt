package computer.bake.well.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextRange
import computer.bake.well.R
import computer.bake.well.model.Chat
import computer.bake.well.model.Destination
import computer.bake.well.model.Draft
import computer.bake.well.model.Host
import computer.bake.well.model.Session
import computer.bake.well.model.Well
import computer.bake.well.model.mention
import computer.bake.well.net.WellException
import computer.bake.well.platform.Attachment
import computer.bake.well.platform.Shared
import computer.bake.well.platform.decodeImage
import computer.bake.well.text.Verbatim
import computer.bake.well.text.phrase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

class ComposerState internal constructor(private val well: Well, text: String) {
    val dictation = well.dictation

    val field = TextFieldState(text)

    private var result by mutableStateOf<String?>(null)

    internal var invocation by mutableStateOf<Invocation?>(null)
        private set

    val output
        get() =
            invocation?.takeIf { it.view == Invocation.View.Shown }?.output?.ifBlank { null }
                ?: result

    var focusRequested by mutableStateOf(false)
    var uploading by mutableIntStateOf(0)

    val previews = mutableStateMapOf<String, ImageBitmap>()

    var busy by mutableStateOf(false)
        private set

    var dictating by mutableStateOf(false)
        private set

    var arcs by mutableStateOf<Arcs?>(null)
        private set

    var aim by mutableStateOf(Aim.Insert)

    var transcribing by mutableStateOf(false)
        private set

    internal val hasInput
        get() =
            field.text.isNotEmpty() ||
                busy ||
                invocation != null ||
                uploading > 0 ||
                transcribing ||
                dictating

    fun dictate(arcs: Arcs, onSend: () -> Unit): (Aim) -> Unit {
        val original = field.text.toString()
        val release = CompletableDeferred<Aim>()
        this.arcs = arcs
        aim = Aim.Insert
        dictating = true
        val listening =
            well.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    val heard = dictation.listen(release).trim()
                    if (heard.isEmpty()) return@launch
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
        uploading++
        try {
            source().forEach { attachment ->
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
        shared.text?.let(::append)
        attach(draft.host, previewSize) { well.platform.read(shared.files) }
        focusRequested = true
    }

    fun input(text: String) {
        field.setTextAndPlaceCursorAtEnd(text)
        focusRequested = true
    }

    fun dismiss() {
        result = null
        invocation?.dismiss()
    }

    fun stop(chat: Chat? = null): Boolean {
        val command = invocation
        when {
            command != null -> well.launch(command::stop)
            chat?.running == true -> well.launch(chat::stop)
            else -> return false
        }
        return true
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

    private suspend fun command(session: Session, destination: Destination, text: String) {
        val host = destination.host
        val dir = destination.dir
        val running = Invocation(host.server)
        result = null
        invocation = running
        val effect =
            try {
                running.run(destination, text)
            } catch (e: WellException) {
                if (running.view == Invocation.View.Shown) result = running.output.ifBlank { null }
                throw e
            } finally {
                invocation = null
            }
        val moved =
            destination !== session.destination ||
                destination.host !== host ||
                destination.dir != dir
        if (moved && (effect.open != null || effect.inbox.isNotEmpty() || effect.input != null))
            throw WellException(R.string.command_elsewhere)
        val opened =
            effect.open?.let { path ->
                if (path.isEmpty()) well.newTab(host, dir) else well.open(host, path)
            }
        val target = opened?.current?.destination ?: destination
        val editor = opened?.composer ?: this
        for (entry in effect.inbox) target.deliver(entry)
        effect.clipboard?.let(well.platform::copy)
        val note = running.output.trimEnd('\n')
        if (note.isNotBlank() && running.view != Invocation.View.Dismissed) {
            val long = '\n' in note || note.length > 120
            if (long || running.view == Invocation.View.Shown) editor.result = note
            else well.toast(Verbatim(note))
        }
        effect.input?.let {
            editor.append(it)
            if (editor.output == null) editor.focusRequested = true
        }
        if (effect.quit) well.platform.quit()
    }

    internal fun submit(destination: Destination) {
        val tab = well.tab ?: return
        val session = tab.current
        if (tab.composer !== this || session.destination !== destination) return
        if (busy || uploading > 0 || destination.host.error != null) return
        val text = field.text.toString().trim()
        if (text.isBlank()) return
        val slash = isCommand(text)
        if (slash && invocation != null) return well.toast(phrase(R.string.command_running))
        field.clearText()
        previews.clear()
        if (!slash) tab.feed.follow = true
        well.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!slash) busy = true
            try {
                if (slash) command(session, destination, text) else destination.send(text)
            } catch (e: WellException) {
                if (!slash || field.text.isBlank()) append(text)
                well.toast(e.phrase)
            } finally {
                if (!slash) busy = false
            }
        }
    }
}

internal fun isCommand(text: String): Boolean =
    text.startsWith('/') && '/' !in text.drop(1).takeWhile { !it.isWhitespace() }
