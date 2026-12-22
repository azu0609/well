package computer.bake.well.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.bake.well.net.Listed
import computer.bake.well.net.Model
import computer.bake.well.net.Pictogram
import computer.bake.well.net.Profile
import computer.bake.well.net.Server
import computer.bake.well.net.Summary
import computer.bake.well.net.WellException
import computer.bake.well.text.Phrase
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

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

    var error by mutableStateOf<Phrase?>(null)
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
                error = e.phrase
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
