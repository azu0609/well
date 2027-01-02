package computer.bake.well.model

import androidx.compose.runtime.Immutable
import computer.bake.well.net.Queued
import computer.bake.well.text.Phrase

@Immutable
sealed interface Row {
    val key: String
}

@Immutable
sealed interface Item : Row {
    val time: Long?
}

data class Said(
    override val key: String,
    val text: String,
    val attached: List<Attached>,
    val from: String?,
    override val time: Long?,
    val start: Long,
) : Item

data class Reply(
    override val key: String,
    val text: String,
    override val time: Long?,
    val end: Long?,
    val images: List<Attached.Image> = emptyList(),
) : Item

data class Thought(override val key: String, val text: String, override val time: Long?) : Item

data class Call(
    override val key: String,
    val id: String,
    val name: String,
    val args: String,
    val status: Status,
    val output: String,
    override val time: Long?,
    val images: List<Attached.Image> = emptyList(),
) : Item

data class Notice(
    override val key: String,
    val text: Phrase,
    val error: Boolean,
    override val time: Long?,
) : Item

data class Work(override val key: String, val steps: List<Item>, val seconds: Long?) : Row

data class Day(override val key: String, val time: Long) : Row

data object Working : Row {
    override val key = "working"
}

data class Pending(val entry: Queued) : Row {
    override val key = "queued.${entry.name}"
}

enum class Status {
    Waiting,
    Running,
    Passed,
    Failed,
}

@Immutable
sealed interface Attached {
    val path: String

    data class Image(override val path: String, val url: String) : Attached

    data class Audio(override val path: String) : Attached

    data class Text(override val path: String, val lines: Int) : Attached
}
