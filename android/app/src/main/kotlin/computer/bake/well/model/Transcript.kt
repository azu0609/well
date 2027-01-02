package computer.bake.well.model

import androidx.compose.runtime.Immutable
import computer.bake.well.R
import computer.bake.well.net.Live
import computer.bake.well.net.State
import computer.bake.well.net.Stream
import computer.bake.well.text.Verbatim
import computer.bake.well.text.day
import computer.bake.well.text.phrase
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@Immutable data class Usage(val input: Long, val output: Long, val cached: Long?, val context: Long)

class Transcript {
    private val items = ArrayList<Item>()
    private val sets = ArrayList<JsonObject>()
    private val step = ArrayList<JsonObject>()
    private val calls = HashMap<String, Int>()
    private var stepStart = 0L
    private var owes = false
    private var folded: Pair<Boolean, List<Row>>? = null

    var state = State.Idle
        private set

    var unread = false
        private set

    var usage: Usage? = null
        private set

    var replied: String? = null
        private set

    val settings
        get() = settingsOf(sets)

    fun push(line: JsonObject, end: Long) {
        when (line.kind) {
            "well.step" -> {
                unread = true
                commit(line, end)
                stepStart = end
            }
            "well.seen" -> unread = false
            "well.compact" -> {
                usage = usage?.copy(context = 0)
                items += Notice("compact.$end", phrase(R.string.context_compacted), false, null)
            }
            "well.set" -> {
                sets += line
                describe(line)?.let { items += Notice("set.$end", it, false, null) }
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
                                item.string("name").orEmpty(),
                                args(item),
                                Status.Waiting,
                                "",
                                time,
                            )
                    }
                    item.kind == "function_call_output" -> {
                        val status = if (passed) Status.Passed else Status.Failed
                        val at = calls.remove(item.string("call_id"))
                        val call =
                            at?.let { items[it] as Call } ?: Call(key, "", "", "", status, "", time)
                        val answered =
                            call.copy(
                                status = status,
                                output = output(item),
                                time = time,
                                images = images(item["output"]),
                            )
                        if (at == null) items += answered else items[at] = answered
                    }
                    item.isUser ->
                        items +=
                            Said(
                                key,
                                text(item),
                                attached(item, done),
                                done.string("from"),
                                time,
                                stepStart,
                            )
                    item.kind == "message" && item.isAgent ->
                        items += Reply(key, text(item), time, end, images(item["content"]))
                    item.kind == "reasoning" -> {
                        val thought =
                            texts(item["summary"], "summary_text").ifBlank {
                                texts(item["content"], "reasoning_text")
                            }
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
        failed?.let { items += Notice("failed.$end", Verbatim(it), true, time) }
        if (stopped) items += Notice("stopped.$end", phrase(R.string.stopped), false, time)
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
                .filter { it.text.isNotBlank() || it.name.isNotBlank() }
                .mapNotNull {
                    val key = "live.${it.id}"
                    when (it.kind) {
                        Stream.Thought -> Thought(key, it.text, null)
                        Stream.Agent -> Reply(key, it.text, null, null)
                        Stream.Call -> Call(key, it.id, it.name, it.text, Status.Waiting, "", null)
                        Stream.Output -> null
                    }
                }
        return when {
            streaming.isNotEmpty() -> rows + streaming
            running && outputs.isEmpty() -> rows + Working
            else -> rows
        }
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
