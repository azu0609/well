package computer.bake.well.net

import computer.bake.well.text.oneLine
import computer.bake.well.text.stem
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
enum class State {
    @SerialName("owed") Owed,
    @SerialName("idle") Idle,
    @SerialName("stopped") Stopped,
    @SerialName("failed") Failed,
}

@Serializable
data class Summary(
    val path: String,
    val time: Long,
    val state: State = State.Idle,
    val running: Boolean = false,
    val unread: Boolean = false,
    val opening: String? = null,
    val last: String? = null,
    val icon: Pictogram? = null,
) {
    val title
        get() = opening?.let(::oneLine)?.ifEmpty { null } ?: stem(path)

    val ready
        get() = unread && !running && state != State.Owed
}

@Serializable
data class Brought(
    val path: String,
    val file: String,
    val kind: Kind,
    val lines: Int = 0,
    val head: String = "",
) {
    @Serializable
    enum class Kind {
        @SerialName("image") Image,
        @SerialName("audio") Audio,
        @SerialName("text") Text,
    }
}

@Serializable data class Board(val html: String?, val data: JsonElement)

@Serializable data class Model(val model: String, val context: Long? = null)

@Serializable data class Pictogram(val name: String, val tint: UInt? = null)

@Serializable
data class Profile(val name: String, val hostname: String = "", val icon: Pictogram? = null)

@Serializable
data class Node(
    val parent: Int? = null,
    val step: Int,
    val end: Long,
    val user: Boolean,
    val text: String,
    val files: List<String>,
    val tips: List<String>,
)

@Serializable
enum class Stream {
    @SerialName("thought") Thought,
    @SerialName("agent") Agent,
    @SerialName("call") Call,
    @SerialName("output") Output,
}

@Serializable
data class Live(val kind: Stream, val id: String, val text: String, val name: String = "")

@Serializable
data class Queued(
    val name: String,
    val text: String? = null,
    val from: String? = null,
    val line: JsonObject? = null,
)

@Serializable data class Completion(val typed: String, val offers: List<Offer>)

@Serializable data class Offer(val text: String, val label: String, val desc: String)

@Serializable
data class Effect(
    val open: String? = null,
    val inbox: List<JsonObject>,
    val input: String? = null,
    val clipboard: String? = null,
    val quit: Boolean = false,
)

sealed interface Progress {
    class Said(val text: String) : Progress

    class Done(val effect: Effect) : Progress
}

sealed interface Event {
    data object Reset : Event

    class Line(val end: Long, val line: JsonObject) : Event

    class Streaming(val live: List<Live>) : Event

    class Inbox(val queued: List<Queued>) : Event

    class Running(val running: Boolean) : Event
}

sealed interface Listed {
    class All(val sessions: List<Summary>) : Listed

    class Changed(val session: Summary) : Listed

    class Gone(val path: String) : Listed
}
