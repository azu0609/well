package computer.bake.well.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import computer.bake.well.net.Event
import computer.bake.well.net.Live
import computer.bake.well.net.Queued
import computer.bake.well.net.State
import computer.bake.well.net.Stream
import computer.bake.well.net.WellException
import computer.bake.well.text.Phrase
import computer.bake.well.text.directoryOf
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal val Seen = JsonObject(mapOf("type" to JsonPrimitive("well.seen")))

class Chat(private val well: Well, override val host: Host, val path: String) : Destination {
    override val session
        get() = path

    override val dir = directoryOf(path)

    var rows by mutableStateOf(emptyList<Row>())
        private set

    var queued by mutableStateOf(emptyList<Queued>())
        private set

    var active by mutableStateOf<Pair<Stream, String>?>(null)
        private set

    override var running by mutableStateOf(false)
        private set

    var state by mutableStateOf(State.Idle)
        private set

    var usage by mutableStateOf<Usage?>(null)
        private set

    override var settings by mutableStateOf(Settings())
        private set

    var connected by mutableStateOf(false)
        private set

    var error by mutableStateOf<Phrase?>(null)
        private set

    var unseen by mutableStateOf(false)
        private set

    var stopping by mutableStateOf(false)
        private set

    private var transcript = Transcript()
    private var streaming = emptyList<Live>()
    private var offset = 0L
    private var seenQueued = false

    private val following = Mutex()

    suspend fun run() = following.withLock { follow() }

    private suspend fun follow() = coroutineScope {
        var scheduled = false
        while (true) {
            try {
                host.server.follow(path, offset).collect { event ->
                    apply(event)
                    if (!scheduled) {
                        scheduled = true
                        launch {
                            withFrameNanos {
                                scheduled = false
                                publish()
                            }
                        }
                    }
                }
            } catch (e: WellException) {
                error = e.phrase
            }
            connected = false
            delay(2_000)
        }
    }

    private fun apply(event: Event) {
        connected = true
        error = null
        when (event) {
            Event.Reset -> {
                transcript = Transcript()
                offset = 0
            }
            is Event.Line -> {
                transcript.push(event.line, event.end)
                offset = event.end
            }
            is Event.Streaming -> streaming = event.live
            is Event.Inbox -> {
                seenQueued = event.queued.any { it.line?.kind == "well.seen" }
                queued = event.queued.filter { it.line?.kind != "well.seen" }
            }
            is Event.Running -> running = event.running
        }
    }

    private fun publish() {
        rows = transcript.rows(streaming, running)
        active = streaming.lastOrNull()?.let { it.kind to it.name }
        state = transcript.state
        usage = transcript.usage
        settings = transcript.settings.let { it.copy(model = it.model ?: transcript.replied) }
        unseen = transcript.unread && !running && state != State.Owed && !seenQueued
    }

    fun see() = well.launch { host.server.append(path, Seen) }

    override suspend fun send(text: String) = host.server.send(path, text)

    override suspend fun deliver(entry: JsonObject) = host.server.append(path, entry)

    fun fork(end: Long, input: String = "") = well.launch {
        val tab =
            if (end == 0L) well.newTab(host, dir) else well.open(host, host.server.fork(path, end))
        if (input.isNotEmpty()) tab?.composer?.input(input)
    }

    suspend fun stop() {
        stopping = true
        try {
            host.server.stop(path)
        } finally {
            stopping = false
        }
    }

    suspend fun recall(queued: Queued): String? =
        queued.text?.takeIf { host.server.recall(path, queued.name) }

    override fun use(change: Map<String, JsonElement>) = well.launch {
        deliver(set(change))
    }
}
