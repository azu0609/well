package computer.bake.well.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import computer.bake.well.dictation.Dictation
import computer.bake.well.net.Profile
import computer.bake.well.net.WellException
import computer.bake.well.platform.Platform
import computer.bake.well.text.Phrase
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import top.yukonga.miuix.kmp.basic.SnackbarHostState

@Serializable private data class Saved(val id: String, val address: String, val profile: Profile)

class Well(
    val platform: Platform,
    val dictation: Dictation,
    private val scope: CoroutineScope,
) {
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

    fun delete(targets: Collection<Target>) {
        chat?.let {
            val open = Target(it.host, it.path)
            if (targets.any { target -> open == target || open in target }) newChat(it.host, it.dir)
        }
        targets
            .filter { target -> targets.none { target in it } }
            .forEach { launch { it.host.server.delete(it.path) } }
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

    fun toast(phrase: Phrase) {
        scope.launch { snackbar.showSnackbar(phrase.read(platform.resources)) }
    }

    fun launch(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: WellException) {
                toast(e.phrase)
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
