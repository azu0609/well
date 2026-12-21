package dev.well.net

import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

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
    val mtime: Long,
    val state: State = State.Idle,
    val running: Boolean = false,
    val unread: Boolean = false,
    val last: String? = null,
)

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
    val output: String,
    val quit: Boolean = false,
)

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

class WellException(message: String, val status: Int = 0) : Exception(message)

private val json = Json { ignoreUnknownKeys = true }

private inline fun <reified T> ndjson(text: String): List<T> =
    text.lineSequence().filter { it.isNotBlank() }.map { json.decodeFromString<T>(it) }.toList()

private fun query(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun at(session: String): String =
    "/session" + session.split('/').joinToString("/") { query(it).replace("+", "%20") }

class Server(address: String) {
    private val base = address.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }

    fun sessions(): Flow<Listed> = stream("/sessions", 0) { name, _, data -> listed(name, data) }

    suspend fun begin(dir: String, text: String): String =
        call("POST", "/sessions?dir=${query(dir)}", text.encodeToByteArray())

    suspend fun mentions(dir: String, typed: String): List<String> =
        call("GET", "/mentions?dir=${query(dir)}&q=${query(typed)}").lines().filter {
            it.isNotEmpty()
        }

    suspend fun brought(dir: String, session: String?, text: String): List<Brought> {
        val of = session?.let { "&session=${query(it)}" }.orEmpty()
        return ndjson(call("POST", "/mentions?dir=${query(dir)}$of", text.encodeToByteArray()))
    }

    private fun place(dir: String, session: String?): String =
        "dir=${query(dir)}" + session?.let { "&session=${query(it)}" }.orEmpty()

    suspend fun complete(dir: String, session: String?, text: String): Completion =
        json.decodeFromString(call("GET", "/commands?${place(dir, session)}&q=${query(text)}"))

    suspend fun command(dir: String, session: String?, text: String): Effect =
        json.decodeFromString(
            call("POST", "/commands?${place(dir, session)}", text.encodeToByteArray())
        )

    suspend fun upload(name: String, data: ByteArray): String =
        call("POST", "/files?name=${query(name)}", data)

    suspend fun models(): List<Model> = ndjson(call("GET", "/models"))

    suspend fun profile(): Profile = json.decodeFromString(call("GET", "/host"))

    suspend fun profile(change: JsonObject): Profile =
        json.decodeFromString(
            call("PUT", "/host", change.toString().encodeToByteArray(), "application/json")
        )

    suspend fun send(session: String, text: String) =
        deliver(session, text, "text/plain; charset=utf-8")

    suspend fun append(session: String, line: JsonObject) =
        deliver(session, line.toString(), "application/json")

    suspend fun recall(session: String, name: String): Boolean =
        try {
            call("DELETE", "${at(session)}/inbox/${query(name)}")
            true
        } catch (e: WellException) {
            if (e.status != 409) throw e
            false
        }

    suspend fun stop(session: String) {
        try {
            call("POST", "${at(session)}/stop")
        } catch (e: WellException) {
            if (e.status != 409) throw e
        }
    }

    suspend fun tree(session: String): List<Node> = ndjson(call("GET", "${at(session)}/tree"))

    suspend fun fork(session: String, end: Long): String =
        call("POST", "${at(session)}/fork?end=$end")

    fun follow(session: String, from: Long): Flow<Event> = stream(at(session), from, ::event)

    private fun <T : Any> stream(
        path: String,
        from: Long,
        parse: (name: String, id: String, data: String) -> T?,
    ): Flow<T> = callbackFlow {
        val connection = open(path)
        connection.readTimeout = 45_000
        connection.setRequestProperty("Accept", "text/event-stream")
        if (from > 0) connection.setRequestProperty("Last-Event-ID", from.toString())
        val reader =
            launch(Dispatchers.IO) {
                try {
                    check(connection)
                    connection.inputStream.bufferedReader().use {
                        it.events(parse) { event -> trySendBlocking(event) }
                    }
                    close(WellException("well-serve ended the stream"))
                } catch (e: IOException) {
                    close(unreachable(e))
                } catch (e: WellException) {
                    close(e)
                }
            }
        awaitClose {
            connection.disconnect()
            reader.cancel()
        }
    }

    private suspend fun deliver(session: String, body: String, type: String) {
        val path = "${at(session)}/inbox?id=${UUID.randomUUID()}"
        repeat(3) { attempt ->
            try {
                call("POST", path, body.encodeToByteArray(), type)
                return
            } catch (e: WellException) {
                if (e.status != 0 || attempt == 2) throw e
                delay(1_000L shl attempt)
            }
        }
    }

    private suspend fun call(
        method: String,
        path: String,
        body: ByteArray? = null,
        type: String = "application/octet-stream",
    ): String =
        withContext(Dispatchers.IO) {
            try {
                val connection = open(path)
                connection.requestMethod = method
                connection.readTimeout = 60_000
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", type)
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                check(connection)
                connection.inputStream.use { it.readBytes().decodeToString() }
            } catch (e: IOException) {
                throw unreachable(e)
            }
        }

    private fun open(path: String): HttpURLConnection =
        (URI("$base$path").toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            useCaches = false
        }

    private fun check(connection: HttpURLConnection) {
        val status = connection.responseCode
        if (status < 400) return
        val said = connection.errorStream?.use { it.readBytes().decodeToString().trim() }
        throw WellException(said?.ifEmpty { null } ?: "well-serve answered $status", status)
    }

    private fun unreachable(e: IOException) =
        WellException("Cannot reach well-serve at $base: ${e.message}")
}

private fun <T : Any> BufferedReader.events(
    parse: (name: String, id: String, data: String) -> T?,
    emit: (T) -> Unit,
) {
    var name = ""
    var id = ""
    val data = StringBuilder()
    while (true) {
        val line = readLine() ?: return
        if (line.isEmpty()) {
            parse(name, id, data.toString())?.let(emit)
            name = ""
            id = ""
            data.clear()
            continue
        }
        if (line.startsWith(':')) continue
        val value = line.substringAfter(':', "").removePrefix(" ")
        when (line.substringBefore(':')) {
            "event" -> name = value
            "id" -> id = value
            "data" -> data.append(if (data.isEmpty()) value else "\n$value")
        }
    }
}

private fun event(name: String, id: String, data: String): Event? =
    when (name) {
        "line" -> Event.Line(id.toLong(), json.parseToJsonElement(data).jsonObject)
        "live" -> Event.Streaming(json.decodeFromString(data))
        "inbox" -> Event.Inbox(json.decodeFromString(data))
        "running" -> Event.Running(data == "true")
        "reset" -> Event.Reset
        else -> null
    }

private fun listed(name: String, data: String): Listed? =
    when (name) {
        "sessions" -> Listed.All(json.decodeFromString(data))
        "session" -> Listed.Changed(json.decodeFromString(data))
        "gone" -> Listed.Gone(json.decodeFromString(data))
        else -> null
    }
