package dev.well

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.well.net.Listed
import dev.well.net.Model
import dev.well.net.Server
import dev.well.net.Summary
import dev.well.net.WellException
import dev.well.platform.Platform
import dev.well.session.Chat
import dev.well.session.Destination
import dev.well.session.Draft
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import top.yukonga.miuix.kmp.basic.SnackbarHostState

@Serializable private data class Saved(val id: String, val name: String, val address: String)

// A machine well-serve(8) runs on, at an address such as its Tailscale one, with its port.
class Host(val id: String, name: String, address: String) {
    var name by mutableStateOf(name)
        internal set

    var address by mutableStateOf(address)
        internal set

    val server
        get() = Server(address)

    // Null until well-serve first answers.
    var sessions by mutableStateOf<List<Summary>?>(null)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var models by mutableStateOf(emptyList<Model>())
        private set

    suspend fun watch(): Nothing {
        while (true) {
            try {
                server.sessions().collect { listed ->
                    error = null
                    sessions =
                        when (listed) {
                            is Listed.All -> listed.sessions
                            is Listed.Changed ->
                                (sessions.orEmpty().filter { it.path != listed.session.path } +
                                        listed.session)
                                    .sortedByDescending { it.mtime }
                            is Listed.Gone -> sessions?.filter { it.path != listed.path }
                        }
                }
            } catch (e: WellException) {
                error = e.message
            }
            delay(2_000)
        }
    }

    // Keeps the last list when the endpoint can't say.
    suspend fun loadModels() {
        try {
            models = server.models()
        } catch (_: WellException) {}
    }

    internal fun forget() {
        sessions = null
        error = null
        models = emptyList()
    }
}

class Well(val platform: Platform, private val scope: CoroutineScope) {
    private val prefs = platform.prefs

    var hosts by
        mutableStateOf(
            prefs[HOSTS]
                ?.let { Json.decodeFromString<List<Saved>>(it) }
                .orEmpty()
                .map { Host(it.id, it.name, it.address) }
        )
        private set

    // Hosts whose sessions the list leaves out.
    var hidden by mutableStateOf(prefs[HIDDEN]?.lines()?.toSet().orEmpty())
        private set

    fun show(host: Host, shown: Boolean) {
        hidden = if (shown) hidden - host.id else hidden + host.id
        prefs[HIDDEN] = hidden.joinToString("\n")
    }

    val snackbar = SnackbarHostState()

    fun host(id: String): Host? = hosts.find { it.id == id }

    // Where the next session goes, unless picked otherwise: the host the last one went to.
    val usual: Host?
        get() = prefs[USUAL]?.let(::host) ?: hosts.firstOrNull()

    // The session shown, if any; else the draft of the next one, once there is a host for it.
    var chat by mutableStateOf<Chat?>(null)
        private set

    var draft by mutableStateOf(fresh(usual))
        private set

    private fun fresh(host: Host?) = host?.let { Draft(this, it, directory(it)) }

    // Where the composer's next message goes.
    val destination: Destination?
        get() = chat ?: draft

    fun open(host: Host, path: String) {
        if (chat?.host != host || chat?.path != path) chat = Chat(this, host, path)
    }

    fun newChat(host: Host? = draft?.host ?: usual, dir: String? = null) {
        chat = null
        draft = host?.let { Draft(this, it, dir ?: directory(it)) }
    }

    fun add(name: String, address: String) {
        hosts =
            hosts +
                Host(UUID.randomUUID().toString(), name.ifBlank { address }.trim(), address.trim())
        save()
        if (draft == null) draft = fresh(usual)
    }

    fun edit(host: Host, name: String, address: String) {
        if (host.address != address.trim()) host.forget()
        host.name = name.ifBlank { address }.trim()
        host.address = address.trim()
        save()
    }

    fun remove(host: Host) {
        hosts = hosts - host
        save()
        if (chat?.host == host) chat = null
        if (draft?.host == host) draft = fresh(usual)
    }

    private fun save() {
        prefs[HOSTS] = Json.encodeToString(hosts.map { Saved(it.id, it.name, it.address) })
    }

    // Where the last session on `host` was started, for the next.
    fun directory(host: Host): String = prefs[DIRECTORY + host.id] ?: "~"

    // The settings picked for the next session on `host`, as a well.set line gives them.
    fun draft(host: Host): JsonObject =
        prefs[DRAFT + host.id]?.let { Json.parseToJsonElement(it).jsonObject }
            ?: JsonObject(emptyMap())

    fun draft(host: Host, set: JsonObject) {
        prefs[DRAFT + host.id] = set.toString()
    }

    fun begun(host: Host, dir: String) {
        prefs[USUAL] = host.id
        prefs[DIRECTORY + host.id] = dir
    }

    fun toast(message: String?) {
        scope.launch { snackbar.showSnackbar(message ?: "Something went wrong") }
    }

    // Runs `action`, telling the user when it fails.
    fun launch(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: WellException) {
                toast(e.message)
            }
        }
    }

    private companion object {
        const val HOSTS = "hosts"
        const val HIDDEN = "hidden"
        const val USUAL = "usual"
        const val DIRECTORY = "directory."
        const val DRAFT = "draft."
    }
}
