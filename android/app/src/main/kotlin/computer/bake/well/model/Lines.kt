package computer.bake.well.model

import androidx.annotation.StringRes
import computer.bake.well.R
import computer.bake.well.text.Joined
import computer.bake.well.text.Phrase
import computer.bake.well.text.compact
import computer.bake.well.text.phrase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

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
        .mapNotNull {
            when {
                it.kind == kind -> it.string("text")
                kind == "output_text" && it.kind == "refusal" -> it.string("refusal")
                else -> null
            }
        }
        .joinToString("\n\n")

fun text(message: JsonObject): String =
    if (message.isUser) message["content"].parts().firstOrNull()?.string("text").orEmpty()
    else texts(message["content"], "output_text")

fun output(item: JsonObject): String =
    when (val output = item["output"]) {
        is JsonPrimitive -> output.contentOrNull.orEmpty()
        else -> texts(output, "input_text")
    }

fun args(call: JsonObject): String {
    val arguments = call.string("arguments").orEmpty()
    val parsed = runCatching { Json.parseToJsonElement(arguments) }.getOrNull() ?: return arguments
    return when {
        parsed is JsonPrimitive && parsed.isString -> parsed.content
        parsed !is JsonObject -> parsed.toString()
        parsed.isEmpty() -> ""
        parsed.size == 1 ->
            (parsed.values.first() as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: parsed.toString()
        else -> parsed.toString()
    }
}

fun images(content: JsonElement?): List<Attached.Image> {
    val parts = content.parts()
    return parts.mapIndexedNotNull { i, part ->
        val url = part.string("image_url") ?: return@mapIndexedNotNull null
        val label = parts.getOrNull(i - 1)?.string("text")
        val path = label?.takeIf { it.startsWith("Image: ") }?.removePrefix("Image: ")
        Attached.Image(path.orEmpty(), url)
    }
}

fun attached(message: JsonObject, step: JsonObject): List<Attached> {
    val images = images(message["content"]).iterator()
    val files =
        step["brought"].parts().mapNotNull { file ->
            val path = file.string("path").orEmpty()
            when (file.string("kind")) {
                "image" -> Attached.Image(path, if (images.hasNext()) images.next().url else "")
                "audio" -> Attached.Audio(path)
                "text" -> Attached.Text(path, file.long("lines")?.toInt() ?: 0)
                else -> null
            }
        }
    return files + images.asSequence()
}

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

private class Knob(
    val key: String,
    @param:StringRes val set: Int,
    @param:StringRes val unset: Int,
)

private val Knobs =
    listOf(
        Knob("model", R.string.model_set, R.string.model_unset),
        Knob("effort", R.string.effort_set, R.string.effort_unset),
        Knob("context", R.string.context_set, R.string.context_unset),
        Knob("exts", R.string.exts_set, R.string.exts_unset),
    )

fun describe(set: JsonObject): Phrase? =
    Knobs.mapNotNull { knob ->
            when (val value = set[knob.key]) {
                null -> null
                JsonNull -> phrase(knob.unset)
                is JsonPrimitive ->
                    phrase(knob.set, value.longOrNull?.let(::compact) ?: value.content)
                else -> phrase(knob.set, value)
            }
        }
        .takeIf { it.isNotEmpty() }
        ?.let { Joined(it, ", ") }
