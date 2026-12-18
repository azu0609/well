package dev.well.session

import androidx.compose.runtime.Immutable
import dev.well.day
import dev.well.net.Live
import dev.well.net.Queued
import dev.well.net.State
import dev.well.net.Stream
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@Immutable
sealed interface Row {
    val key: String
}

// `time` is when the step holding it ended, in seconds; null for what is still streaming.
@Immutable
sealed interface Item : Row {
    val time: Long?
}

// A message the session took: the user's, or another session's when `from` names it. `end` is
// the byte offset of the end of its step.
data class Said(
    override val key: String,
    val text: String,
    val attached: List<Attached>,
    val from: String?,
    override val time: Long?,
    val end: Long,
) : Item

data class Reply(
    override val key: String,
    val text: String,
    override val time: Long?,
    val end: Long?,
) : Item

data class Thought(override val key: String, val text: String, override val time: Long?) : Item

data class Call(
    override val key: String,
    val id: String,
    val command: String,
    val status: Status,
    val output: String,
    override val time: Long?,
) : Item

data class Notice(
    override val key: String,
    val text: String,
    val error: Boolean,
    override val time: Long?,
) : Item

// The steps of a finished turn before its last replies, folded away.
data class Work(override val key: String, val steps: List<Item>, val seconds: Long?) : Row

data class Day(override val key: String, val time: Long) : Row

data object Working : Row {
    override val key = "working"
}

// What waits in the inbox, until a runner takes it.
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

    // `url` is the picture itself, as a data: URL.
    data class Image(override val path: String, val url: String) : Attached

    data class Audio(override val path: String) : Attached

    data class Text(override val path: String, val lines: Int) : Attached
}

@Immutable data class Usage(val input: Long, val output: Long, val cached: Long?, val context: Long)

// A session file as it grows, after well(5): items join it once their step is whole.
class Transcript {
    private val items = ArrayList<Item>()
    private val sets = ArrayList<JsonObject>()
    private val step = ArrayList<JsonObject>()
    private val calls = HashMap<String, Int>()
    private var owes = false
    private var folded: Pair<Boolean, List<Row>>? = null

    var state = State.Idle
        private set

    // well(5): whether a step came after the last well.seen.
    var unread = false
        private set

    var usage: Usage? = null
        private set

    // The model that gave the last reply.
    var replied: String? = null
        private set

    val settings
        get() = settingsOf(sets)

    fun push(line: JsonObject, end: Long) {
        when (line.kind) {
            "well.step" -> {
                unread = true
                commit(line, end)
            }
            "well.seen" -> unread = false
            "well.set" -> {
                sets += line
                describe(line)
                    .takeIf { it.isNotEmpty() }
                    ?.let { items += Notice("set.$end", it, false, null) }
            }
            else -> step += line
        }
        folded = null
    }

    private fun commit(done: JsonObject, end: Long) {
        val time = done.long("time")
        val passed = done.long("code") == 0L
        step
            .filterNot { it.kind.startsWith("well.") }
            .forEachIndexed { i, item ->
                owes = owes(item)
                val key = "$end.$i"
                when {
                    item.kind == "function_call" -> {
                        calls[item.string("call_id").orEmpty()] = items.size
                        items +=
                            Call(
                                key,
                                item.string("call_id").orEmpty(),
                                command(item),
                                Status.Waiting,
                                "",
                                time,
                            )
                    }
                    item.kind == "function_call_output" -> {
                        val status = if (passed) Status.Passed else Status.Failed
                        val at = calls.remove(item.string("call_id"))
                        val call =
                            at?.let { items[it] as Call } ?: Call(key, "", "", status, "", time)
                        val answered =
                            call.copy(status = status, output = output(item), time = time)
                        if (at == null) items += answered else items[at] = answered
                    }
                    item.isUser ->
                        items +=
                            Said(key, text(item), attached(item), done.string("from"), time, end)
                    item.kind == "message" && item.isAgent ->
                        items += Reply(key, text(item), time, end)
                    item.kind == "reasoning" -> {
                        val thought = texts(item["summary"], "summary_text")
                        if (thought.isNotBlank()) items += Thought(key, thought, time)
                    }
                }
            }
        step.clear()
        if ("input_tokens" in done) count(done)
        done.string("model")?.let { replied = it }
        val stopped = (done["stopped"] as? JsonPrimitive)?.booleanOrNull == true
        val failed = done.string("failed")
        state =
            when {
                stopped -> State.Stopped
                failed != null -> State.Failed
                calls.isNotEmpty() || owes -> State.Owed
                else -> State.Idle
            }
        failed?.let { items += Notice("failed.$end", it, true, time) }
        if (stopped) items += Notice("stopped.$end", "Stopped", false, time)
    }

    private fun count(reply: JsonObject) {
        val so = usage ?: Usage(0, 0, 0, 0)
        val input = reply.long("input_tokens") ?: 0
        usage =
            Usage(
                input = so.input + input,
                output = so.output + (reply.long("output_tokens") ?: 0),
                cached = so.cached?.let { sum -> reply.long("cached_tokens")?.let { sum + it } },
                context = input,
            )
    }

    // What to show: the turns, each but an open one folded, then what is streaming.
    fun rows(live: List<Live>, running: Boolean): List<Row> {
        val open = running || state == State.Owed
        val settled =
            folded?.takeIf { it.first == open }?.second ?: fold(open).also { folded = open to it }
        val outputs = live.filter { it.kind == Stream.Output }.associateBy { it.id }
        val rows =
            if (outputs.isEmpty()) settled
            else
                settled.map { row ->
                    val output =
                        (row as? Call)
                            ?.takeIf { it.status == Status.Waiting }
                            ?.let { outputs[it.id] }
                    if (output == null) row
                    else row.copy(status = Status.Running, output = output.text)
                }
        val streaming =
            live
                .filter { it.text.isNotBlank() }
                .mapNotNull {
                    val key = "live.${it.id}"
                    when (it.kind) {
                        Stream.Thought -> Thought(key, it.text, null)
                        Stream.Agent -> Reply(key, it.text, null, null)
                        Stream.Call -> Call(key, it.id, it.text, Status.Waiting, "", null)
                        Stream.Output -> null
                    }
                }
        val busy = streaming.isNotEmpty() || outputs.isNotEmpty()
        return rows + streaming + listOfNotNull(Working.takeIf { running && !busy })
    }

    private fun fold(open: Boolean): List<Row> {
        val rows = ArrayList<Row>()
        var shown: LocalDate? = null
        fun add(row: Row, time: Long?) {
            val date = time?.let(::day)
            if (date != null && (shown == null || date.isAfter(shown))) {
                shown = date
                rows += Day("day.$date", time)
            }
            rows += row
        }
        val starts = listOf(0) + items.indices.filter { it > 0 && items[it] is Said } + items.size
        for ((from, to) in starts.zipWithNext().filter { (from, to) -> from < to }) {
            val turn = items.subList(from, to)
            val said = turn.first() as? Said
            var i = 0
            if (said != null) {
                add(said, said.time)
                i++
            }
            val live =
                (to == items.size && open) || turn.any { it is Call && it.status == Status.Waiting }
            if (!live) {
                while (i < turn.size && turn[i] is Notice) {
                    add(turn[i], turn[i].time)
                    i++
                }
                val rest = turn.subList(i, turn.size)
                val steps = rest.subList(0, rest.indexOfLast(::folds) + 1).toList()
                if (steps.isNotEmpty() && rest.drop(steps.size).any { it is Reply }) {
                    val start = said?.time ?: steps.firstNotNullOfOrNull { it.time }
                    val end = steps.mapNotNull { it.time }.maxOrNull()
                    val seconds = if (start != null && end != null) end - start else null
                    add(Work("work.${steps.first().key}", steps, seconds), steps.first().time)
                    i += steps.size
                }
            }
            turn.subList(i, turn.size).forEach { add(it, it.time) }
        }
        return rows
    }
}

private fun folds(item: Item) = item is Thought || item is Call
