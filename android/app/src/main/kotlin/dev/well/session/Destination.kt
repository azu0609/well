package dev.well.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.well.Host
import dev.well.Well
import dev.well.directoryOf
import dev.well.net.Event
import dev.well.net.Live
import dev.well.net.Queued
import dev.well.net.State
import dev.well.net.WellException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Where the composer's next message goes: a session, or a draft that the first message makes one.
sealed interface Destination {
    val host: Host

    // The session, once there is one.
    val session: String?

    // The session's directory, where mentions resolve.
    val dir: String
    val settings: Settings
    val running: Boolean

    // Settings from the next reply on, as a well.set line gives them.
    fun use(change: Map<String, JsonElement>)
}

fun set(change: Map<String, JsonElement>) =
    JsonObject(mapOf("type" to JsonPrimitive("well.set")) + change)

private val Seen = JsonObject(mapOf("type" to JsonPrimitive("well.seen")))

class Chat(private val well: Well, override val host: Host, val path: String) : Destination {
    override val session
        get() = path

    override val dir = directoryOf(path)

    var rows by mutableStateOf(emptyList<Row>())
        private set

    var queued by mutableStateOf(emptyList<Queued>())
        private set

    var live by mutableStateOf(emptyList<Live>())
        private set

    override var running by mutableStateOf(false)
        private set

    var state by mutableStateOf(State.Idle)
        private set

    var usage by mutableStateOf<Usage?>(null)
        private set

    // What the session's lines set, with the model that last replied when they set none.
    override var settings by mutableStateOf(Settings())
        private set

    var connected by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var stopping by mutableStateOf(false)
        private set

    private var transcript = Transcript()
    private var streaming = emptyList<Live>()
    private var offset = 0L
    private var dirty = false
    private var marked = -1L

    // A message sent while a stop is under way waits for the runner to be gone, lest the stop
    // catch it.
    private val turn = Mutex()

    suspend fun run() = coroutineScope {
        while (true) {
            try {
                host.server.follow(path, offset).collect { event ->
                    apply(event)
                    // Runs once the stream is caught up.
                    if (!dirty) {
                        dirty = true
                        launch { publish() }
                    }
                }
            } catch (e: WellException) {
                error = e.message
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
            is Event.Inbox -> queued = event.queued.filter { it.line?.kind != "well.seen" }
            is Event.Running -> running = event.running
        }
    }

    private fun publish() {
        dirty = false
        rows = transcript.rows(streaming, running)
        live = streaming
        state = transcript.state
        usage = transcript.usage
        settings = transcript.settings.let { it.copy(model = it.model ?: transcript.replied) }
        // Followed only while the app is in sight, so whatever settles here has been seen.
        if (transcript.unread && !running && state != State.Owed && marked != offset) {
            marked = offset
            well.launch { host.server.append(path, Seen) }
        }
    }

    suspend fun send(text: String) = turn.withLock { host.server.send(path, text) }

    suspend fun stop() {
        stopping = true
        try {
            turn.withLock { host.server.stop(path) }
        } finally {
            stopping = false
        }
    }

    // The message, unless a runner took it first.
    suspend fun recall(queued: Queued): String? =
        queued.text?.takeIf { host.server.recall(path, queued.name) }

    override fun use(change: Map<String, JsonElement>) = well.launch {
        host.server.append(path, set(change))
    }
}

class Draft(private val well: Well, host: Host, dir: String) : Destination {
    override var host by mutableStateOf(host)
        private set

    override var dir by mutableStateOf(dir)

    private var picked by mutableStateOf(well.draft(host))

    override val settings
        get() = settingsOf(listOf(picked))

    override val running = false

    override val session: String? = null

    override fun use(change: Map<String, JsonElement>) {
        picked = JsonObject(picked + change)
        well.draft(host, picked)
    }

    fun move(to: Host) {
        host = to
        dir = well.directory(to)
        picked = well.draft(to)
    }

    // Makes the session, gives it what was picked for it, then sends it the message.
    suspend fun begin(text: String): String {
        val path = host.server.begin(dir, text)
        if (picked.isNotEmpty()) host.server.append(path, set(picked))
        host.server.send(path, text)
        well.begun(host, dir)
        return path
    }
}
