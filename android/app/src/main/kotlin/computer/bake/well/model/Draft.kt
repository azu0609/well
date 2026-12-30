package computer.bake.well.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

class Draft(private val well: Well, host: Host, dir: String) : Destination {
    internal val origin
        get() = well.selected

    override var host by mutableStateOf(host)
        private set

    override var dir by mutableStateOf(dir)

    private var picked by mutableStateOf(well.draft(host))

    override val settings
        get() = settingsOf(listOf(picked))

    override val running = false

    override val session: String? = null

    override suspend fun deliver(entry: JsonObject) = use(entry - "type")

    override fun use(change: Map<String, JsonElement>) {
        picked = JsonObject(picked + change)
        well.draft(host, picked)
    }

    fun move(to: Host) {
        host = to
        dir = well.directory(to)
        picked = well.draft(to)
    }

    override suspend fun send(text: String) {
        val (from, directory, settings) = Triple(host, dir, picked)
        val startedFrom = origin
        val path = from.server.begin(directory, text)
        if (settings.isNotEmpty()) from.server.append(path, set(settings))
        from.server.send(path, text)
        well.begun(this, from, directory, path, startedFrom)
    }
}
