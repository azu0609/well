package computer.bake.well.net

import androidx.annotation.StringRes
import computer.bake.well.R
import computer.bake.well.text.Phrase
import computer.bake.well.text.Verbatim
import computer.bake.well.text.phrase
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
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
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class WellException(val phrase: Phrase, val status: Int = 0) : Exception(phrase.toString()) {
    constructor(@StringRes id: Int, vararg args: Any) : this(phrase(id, *args))
}

val Throwable.reason: Phrase
    get() =
        when (this) {
            is WellException -> phrase
            else -> message?.let(::Verbatim) ?: phrase(R.string.something_went_wrong)
        }

private val json = Json { ignoreUnknownKeys = true }

private inline fun <reified T> ndjson(text: String): List<T> =
    text.lineSequence().filter { it.isNotBlank() }.map { json.decodeFromString<T>(it) }.toList()

private fun query(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun at(session: String): String =
    "/session" + session.split('/').joinToString("/") { query(it).replace("+", "%20") }

class Server(address: String) {
    private val base = address.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }

    fun sessions(): Flow<Listed> = stream("/sessions", 0) { name, _, data -> listed(name, data) }

    fun home(): Flow<Board> = flow {
        var board: Board? = null
        stream("/home", 0) { name, _, data ->
                when (name) {
                    "home" -> json.decodeFromString<Board>(data)
                    "data" -> board?.copy(data = json.parseToJsonElement(data))
                    else -> null
                }?.also { board = it }
            }
            .collect { emit(it) }
    }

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

    suspend fun startCommand(dir: String, session: String?, text: String): String {
        val id = UUID.randomUUID().toString()
        val path = "/commands?id=$id&${place(dir, session)}"
        insist { call("POST", path, text.encodeToByteArray()) }
        return id
    }

    suspend fun command(id: String, output: (String) -> Unit): Effect {
        while (true) {
            var tail = ""
            try {
                return stream("/commands/$id", 0) { name, _, data -> progress(name, data) }
                    .onEach {
                        if (it is Progress.Said) {
                            tail = (tail + it.text).takeLast(64 * 1024)
                            output(tail)
                        }
                    }
                    .filterIsInstance<Progress.Done>()
                    .first()
                    .effect
            } catch (e: WellException) {
                if (e.status != 0) throw e
            }
            delay(2_000)
        }
    }

    suspend fun cancel(command: String) {
        call("DELETE", "/commands/$command")
    }

    suspend fun upload(name: String, data: ByteArray): String =
        call("POST", "/files?name=${query(name)}", data)

    suspend fun image(session: String, link: String): ByteArray? {
        if (link.length > 4096) return null
        return try {
            request("GET", "${at(session)}/image?src=${query(link)}") { it.readBytes() }
        } catch (_: WellException) {
            null
        }
    }

    suspend fun models(): List<Model> = ndjson(call("GET", "/models"))

    suspend fun profile(): Profile = json.decodeFromString(call("GET", "/host"))

    suspend fun profile(change: JsonObject): Profile =
        json.decodeFromString(
            call("PUT", "/host", change.toString().encodeToByteArray(), "application/json")
        )

    suspend fun depict(dir: String, icon: Pictogram) {
        val body = json.encodeToString(icon).encodeToByteArray()
        call("PUT", "/icon?dir=${query(dir)}", body, "application/json")
    }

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

    suspend fun delete(session: String) {
        call("DELETE", at(session))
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
                    close(WellException(R.string.stream_ended))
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
        insist { call("POST", path, body.encodeToByteArray(), type) }
    }

    private suspend fun insist(request: suspend () -> Unit) {
        repeat(3) { attempt ->
            try {
                return request()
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
    ): String = request(method, path, body, type) { it.readBytes().decodeToString() }

    private suspend fun <T> request(
        method: String,
        path: String,
        body: ByteArray? = null,
        type: String = "application/octet-stream",
        read: (InputStream) -> T,
    ): T =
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
                connection.inputStream.use(read)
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
        throw WellException(
            said?.ifEmpty { null }?.let(::Verbatim) ?: phrase(R.string.server_answered, status),
            status,
        )
    }

    private fun unreachable(e: IOException) =
        WellException(R.string.server_unreachable, base, e.reason)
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

private fun progress(name: String, data: String): Progress? =
    when (name) {
        "output" -> Progress.Said(json.decodeFromString(data))
        "done" -> Progress.Done(json.decodeFromString(data))
        "failed" -> throw WellException(Verbatim(json.decodeFromString(data)), 400)
        else -> null
    }

private fun listed(name: String, data: String): Listed? =
    when (name) {
        "sessions" -> Listed.All(json.decodeFromString(data))
        "session" -> Listed.Changed(json.decodeFromString(data))
        "gone" -> Listed.Gone(json.decodeFromString(data))
        else -> null
    }
