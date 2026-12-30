package computer.bake.well.model

import androidx.compose.runtime.derivedStateOf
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import top.yukonga.miuix.kmp.basic.SnackbarHostState

@Serializable private data class Saved(val id: String, val address: String, val profile: Profile)

@Serializable
private data class Kept(
    val host: String,
    val session: String?,
    val dir: String,
    val text: String,
    val history: List<Kept> = emptyList(),
)

@Serializable
private data class Shelf(
    val tabs: List<Kept>,
    val current: Int,
    val origin: Int = -1,
    val unsent: List<Kept> = emptyList(),
)

class Well(
    val platform: Platform,
    val dictation: Dictation,
    internal val scope: CoroutineScope,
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

    var opened by mutableStateOf(emptyList<Tab>())
        private set

    var home by mutableStateOf<Tab?>(null)
        private set

    var selected by mutableStateOf<Tab?>(null)
        private set

    private var atHome by mutableStateOf(true)

    val tab
        get() = if (atHome) home else selected

    private var unsent by mutableStateOf(emptyMap<Target, Session>())
    private val attached by derivedStateOf {
        opened.flatMap { it.sessions }.associateBy { it.target }
    }

    init {
        prefs[TABS]
            ?.let { Json.decodeFromString<Shelf>(it) }
            ?.let { shelf ->
                val sessions = mutableMapOf<Target, Session>()
                val restored =
                    shelf.tabs.map { kept ->
                        val history = (kept.history + kept).mapNotNull { restore(it, sessions) }
                        history.takeIf { it.isNotEmpty() }?.let(::Tab)
                    }
                opened = restored.filterNotNull().filter { it.chat != null }
                home = restored.firstOrNull { it?.draft != null }
                val current = restored.getOrNull(shelf.current)?.takeIf { it.chat != null }
                atHome = current == null
                selected =
                    current
                        ?: restored.getOrNull(shelf.origin)?.takeIf { it.chat != null }
                        ?: opened.lastOrNull()
                unsent =
                    shelf.unsent
                        .mapNotNull { kept ->
                            val session = restore(kept, sessions) ?: return@mapNotNull null
                            session.target?.let { it to session }
                        }
                        .toMap()
            }
        if (home == null) home = blank()
        // Off the main thread, this could read, and save, before composition applies these states.
        scope.launch {
            snapshotFlow {
                    val pages = opened + listOfNotNull(home)
                    Shelf(
                        pages.map(::keep),
                        pages.indexOf(tab),
                        opened.indexOf(selected),
                        unsent.values.map(::keep),
                    )
                }
                .collect {
                    withContext(Dispatchers.Default) { prefs[TABS] = Json.encodeToString(it) }
                }
        }
    }

    private fun keep(tab: Tab): Kept =
        keep(tab.current).copy(history = tab.sessions.dropLast(1).map(::keep))

    private fun keep(session: Session): Kept {
        val to = session.destination
        return Kept(to.host.id, to.session, to.dir, session.composer.field.text.toString())
    }

    private fun restore(kept: Kept, sessions: MutableMap<Target, Session>): Session? {
        val host = host(kept.host) ?: return null
        val path = kept.session ?: return Session(this, Draft(this, host, kept.dir), kept.text)
        return sessions.getOrPut(Target(host, path)) {
            Session(this, Chat(this, host, path), kept.text)
        }
    }

    private fun blank() = usual?.let { Tab(Session(this, Draft(this, it, directory(it)))) }

    fun select(to: Tab) {
        if (to !== home) selected = to
        atHome = to === home
    }

    private fun insert(to: Tab, after: Tab?) {
        val at = opened.indexOf(after).takeIf { it >= 0 }?.plus(1) ?: opened.size
        opened = opened.take(at) + to + opened.drop(at)
    }

    private enum class Open {
        Replace,
        Follow,
        Beside,
    }

    fun browse(target: Target, newTab: Boolean): Tab =
        open(target, if (newTab) Open.Beside else Open.Replace)

    fun open(host: Host, path: String, newTab: Boolean = false): Tab =
        open(Target(host, path), if (newTab) Open.Beside else Open.Follow)

    private fun resume(target: Target): Session? =
        unsent[target]?.also { unsent -= target } ?: attached[target]

    private fun open(target: Target, mode: Open): Tab {
        val here = tab
        if (mode != Open.Beside && here != null && here.target == target) return here
        val session = resume(target) ?: Session(this, Chat(this, target.host, target.path))
        if (here == null || here === home || mode == Open.Beside) {
            val added =
                if (here != null && here === home) {
                    home = Tab(here.current)
                    here.replace(session)
                    here
                } else Tab(session)
            insert(added, selected)
            select(added)
            return added
        }
        if (mode == Open.Follow) here.follow(session)
        else {
            val previous = here.sessions
            here.replace(session)
            rememberDrafts(previous)
        }
        return here
    }

    private fun rememberDrafts(sessions: List<Session>) {
        for (session in sessions) {
            val target = session.target ?: continue
            if (session.composer.hasInput && target !in attached) unsent += target to session
        }
    }

    fun canGoBack(from: Tab?) = from?.canGoBack == true || (from === home && selected != null)

    fun back() {
        val here = tab ?: return
        if (here === home) selected?.let(::select)
        else if (here.canGoBack) {
            val previous = here.current
            here.back()
            rememberDrafts(listOf(previous))
        }
    }

    fun newTab(host: Host? = tab?.chat?.host, dir: String? = tab?.chat?.dir): Tab? {
        val to = home ?: return null
        if (!atHome || !to.composer.hasInput) {
            to.draft?.let { draft ->
                host?.let(draft::move)
                dir?.let { draft.dir = it }
            }
        }
        select(to)
        return to
    }

    fun close(tab: Tab) {
        close { it === tab }
        rememberDrafts(tab.sessions)
    }

    private fun close(gone: (Tab) -> Boolean) {
        val at = opened.indexOf(selected).coerceAtLeast(0)
        val nearest = opened.drop(at) + opened.take(at).reversed()
        opened = opened.filterNot(gone)
        if (selected !in opened) selected = nearest.find { it in opened }
        if (selected == null) atHome = true
    }

    private fun forget(gone: (Session) -> Boolean) {
        unsent = unsent.filterValues { !gone(it) }
        if (home?.current?.let(gone) == true) home = blank()
        close { it.forget(gone) }
    }

    fun delete(targets: Collection<Target>) {
        forget { session ->
            val target = session.target
            target != null && targets.any { target == it || target in it }
        }
        targets
            .filter { target -> targets.none { target in it } }
            .forEach { launch { it.host.server.delete(it.path) } }
    }

    fun add(address: String) {
        val at = address.trim()
        hosts = hosts + Host(UUID.randomUUID().toString(), at, Profile(at))
        if (home == null) home = blank()
    }

    fun move(host: Host, address: String) {
        val at = address.trim()
        if (host.address == at) return
        host.forget()
        host.address = at
    }

    fun remove(host: Host) {
        hosts = hosts - host
        forget { it.destination.host == host }
    }

    fun directory(host: Host): String = prefs[DIRECTORY + host.id] ?: "~"

    fun draft(host: Host): JsonObject =
        prefs[DRAFT + host.id]?.let { Json.parseToJsonElement(it).jsonObject }
            ?: JsonObject(emptyMap())

    fun draft(host: Host, set: JsonObject) {
        prefs[DRAFT + host.id] = set.toString()
    }

    fun begun(draft: Draft, host: Host, dir: String, path: String, origin: Tab?) {
        prefs[USUAL] = host.id
        prefs[DIRECTORY + host.id] = dir
        val page = home ?: return
        if (page.draft !== draft || draft.host !== host || draft.dir != dir) return
        val existing = resume(Target(host, path))
        if (origin == null) {
            home = blank()
            if (existing != null) page.replace(existing)
            else page.current.destination = Chat(this, host, path)
        } else {
            home = Tab(page.current)
            page.replace(existing ?: Session(this, Chat(this, host, path)))
        }
        insert(page, origin)
        if (atHome && (selected === origin || selected == null)) select(page)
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
        const val TABS = "tabs"
        const val USUAL = "usual"
        const val DIRECTORY = "directory."
        const val DRAFT = "draft."
    }
}
