package computer.bake.well.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

sealed interface Destination {
    val host: Host

    val session: String?

    val dir: String
    val settings: Settings
    val running: Boolean

    suspend fun send(text: String)

    suspend fun deliver(entry: JsonObject)

    fun use(change: Map<String, JsonElement>)
}

fun set(change: Map<String, JsonElement>) =
    JsonObject(mapOf("type" to JsonPrimitive("well.set")) + change)
