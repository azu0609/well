package dev.well.session

import dev.well.compact
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

// Reading session lines, as well(5) lays them out.

fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonElement?.parts(): List<JsonObject> =
    (this as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

val JsonObject.kind: String
    get() = string("type").orEmpty()

val JsonObject.isUser: Boolean
    get() = string("role") == "user"

val JsonObject.isAgent: Boolean
    get() = string("role") == "assistant"

fun owes(item: JsonObject): Boolean = item.isUser || item.kind == "function_call_output"

fun texts(parts: JsonElement?, kind: String): String =
    parts
        .parts()
        .filter { it.string("type") == kind }
        .mapNotNull { it.string("text") }
        .joinToString("\n\n")

fun text(message: JsonObject): String =
    if (message.isUser) message["content"].parts().firstOrNull()?.string("text").orEmpty()
    else texts(message["content"], "output_text")

fun output(item: JsonObject): String =
    when (val output = item["output"]) {
        is JsonPrimitive -> output.contentOrNull.orEmpty()
        else -> texts(output, "input_text")
    }

fun command(call: JsonObject): String {
    val arguments = call.string("arguments").orEmpty()
    val parsed = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(arguments).jsonObject
    }
    return parsed.getOrNull()?.string("command") ?: arguments
}

// What a message brought along, after its text: each a text part naming it, then, for a picture
// or a sound, the file.
fun attached(message: JsonObject): List<Attached> {
    val parts = message["content"].parts().drop(1)
    return parts.mapIndexedNotNull { i, part ->
        val text = part.string("text") ?: return@mapIndexedNotNull null
        val next = parts.getOrNull(i + 1)
        when {
            text.startsWith("Image: ") ->
                Attached.Image(text.removePrefix("Image: "), next?.string("image_url").orEmpty())
            text.startsWith("Audio: ") -> Attached.Audio(text.removePrefix("Audio: "))
            text.startsWith("File: ") -> {
                val head = text.substringBefore('\n')
                Attached.Text(
                    head.removePrefix("File: "),
                    text.substringAfter('\n', "").lines().size,
                )
            }
            else -> null
        }
    }
}

// well(5) SETTINGS: each the latest value a well.set gives it; null when one gives it as null, or
// none does and the host's environment, which no client sees, decides.
data class Settings(
    val model: String? = null,
    val effort: String? = null,
    val context: Long? = null,
)

fun settingsOf(sets: List<JsonObject>): Settings {
    fun value(key: String): String? =
        when (val value = sets.lastOrNull { key in it }?.get(key)) {
            null,
            JsonNull -> null
            is JsonPrimitive -> value.content
            else -> value.toString()
        }
    return Settings(value("model"), value("effort"), value("context")?.toLongOrNull())
}

// What a well.set line changes, as the interface says it.
fun describe(set: JsonObject): String =
    listOf("model", "effort", "context")
        .mapNotNull { key ->
            when (val value = set[key]) {
                null -> null
                JsonNull -> "no $key"
                is JsonPrimitive -> "$key ${value.longOrNull?.let(::compact) ?: value.content}"
                else -> "$key $value"
            }
        }
        .joinToString(", ")
