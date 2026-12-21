package dev.well

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.well.net.Listed
import dev.well.net.Model
import dev.well.net.Pictogram
import dev.well.net.Profile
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import top.yukonga.miuix.kmp.basic.SnackbarHostState

@Serializable private data class Saved(val id: String, val address: String, val profile: Profile)

class Host(val id: String, address: String, profile: Profile) {
    var address by mutableStateOf(address)
        internal set

    var profile by mutableStateOf(profile)
        private set

    val name
        get() = profile.name

    val hostname
        get() = profile.hostname

    val icon
        get() = profile.icon

    val server
        get() = Server(address)

    var sessions by mutableStateOf<List<Summary>?>(null)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var models by mutableStateOf(emptyList<Model>())
        private set

    val online
        get() = error == null && sessions != null

    suspend fun watch(): Nothing {
        while (true) {
            try {
                profile = server.profile()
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

    suspend fun loadModels() {
        try {
            models = server.models()
        } catch (_: WellException) {}
    }

    suspend fun rename(name: String) {
        profile = server.profile(buildJsonObject { put("name", name.trim()) })
    }

    suspend fun depict(icon: Pictogram?) {
        val before = profile
        profile = profile.copy(icon = icon)
        try {
            profile =
                server.profile(buildJsonObject { put("icon", Json.encodeToJsonElement(icon)) })
        } catch (e: WellException) {
            profile = before
            throw e
        }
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
                .map { Host(it.id, it.address, it.profile) }
        )
        private set

    init {
        scope.launch {
            snapshotFlow { hosts.map { Saved(it.id, it.address, it.profile) } }
                .collect { prefs[HOSTS] = Json.encodeToString(it) }
        }
    }

    var hidden by mutableStateOf(prefs[HIDDEN]?.lines()?.toSet().orEmpty())
        private set

    fun show(host: Host, shown: Boolean) {
        hidden = if (shown) hidden - host.id else hidden + host.id
        prefs[HIDDEN] = hidden.joinToString("\n")
    }

    val snackbar = SnackbarHostState()

    fun host(id: String): Host? = hosts.find { it.id == id }

    val usual: Host?
        get() = prefs[USUAL]?.let(::host) ?: hosts.firstOrNull()

    var chat by mutableStateOf<Chat?>(null)
        private set

    var draft by mutableStateOf(fresh(usual))
        private set

    private fun fresh(host: Host?) = host?.let { Draft(this, it, directory(it)) }

    val destination: Destination?
        get() = chat ?: draft

    fun open(host: Host, path: String) {
        if (chat?.host != host || chat?.path != path) chat = Chat(this, host, path)
    }

    fun newChat(host: Host? = draft?.host ?: usual, dir: String? = null) {
        chat = null
        draft = host?.let { Draft(this, it, dir ?: directory(it)) }
    }

    fun add(address: String) {
        val at = address.trim()
        hosts = hosts + Host(UUID.randomUUID().toString(), at, Profile(at))
        if (draft == null) draft = fresh(usual)
    }

    fun move(host: Host, address: String) {
        val at = address.trim()
        if (host.address == at) return
        host.forget()
        host.address = at
    }

    fun remove(host: Host) {
        hosts = hosts - host
        if (chat?.host == host) chat = null
        if (draft?.host == host) draft = fresh(usual)
    }

    fun directory(host: Host): String = prefs[DIRECTORY + host.id] ?: "~"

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
