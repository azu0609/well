package computer.bake.well.composer

import computer.bake.well.design.Solar
import computer.bake.well.model.quote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val MaxOffers = 100
private const val Ranks = 3

internal class CommandWord(val before: String, private val query: String) {
    val prefix = before.ifEmpty { "/" }

    suspend fun suggestions(lines: String): List<Suggestion> {
        if (before.isEmpty()) {
            return lines
                .lineSequence()
                .filter { it.startsWith(query) }
                .map { suggestion(it, null, it) }
                .toList()
        }
        return withContext(Dispatchers.Default) {
            val needle = query.lowercase()
            val ranked = List(2 * Ranks) { mutableListOf<Suggestion>() }
            for (line in lines.lineSequence()) {
                ensureActive()
                if (line.isEmpty()) continue
                val label = line.substringBefore('\t')
                val desc = line.substringAfter('\t', "")
                val rank = rank(needle, label) ?: rank(needle, desc)?.plus(Ranks) ?: continue
                if (ranked[rank].size < MaxOffers) {
                    ranked[rank] += suggestion(label, desc.ifEmpty { null }, quote(label))
                }
                if (ranked.first().size == MaxOffers) break
            }
            ranked.flatten().take(MaxOffers)
        }
    }
}

private fun suggestion(label: String, desc: String?, text: String) =
    Suggestion(label, desc, "$text ", Solar.FileTerminalBoldDuotone)

private fun rank(query: String, text: String): Int? {
    if (query.isEmpty()) return 0
    val path = text.lowercase()
    if (query in path.trimEnd('/').substringAfterLast('/')) return 0
    if (query in path) return 1
    var at = 0
    for (c in query) {
        at = path.indexOf(c, at) + 1
        if (at == 0) return null
    }
    return 2
}

internal fun commandWord(text: String): CommandWord {
    var start = text.indexOfFirst { it.isWhitespace() }
    if (start < 0) return CommandWord("", text)
    var quoted = false
    val word = StringBuilder()
    var i = start
    while (i < text.length) {
        val c = text[i++]
        when {
            c == '"' -> quoted = !quoted
            c == '\\' && quoted && i < text.length && text[i] in "\"\\" -> word.append(text[i++])
            !quoted && c.isWhitespace() -> {
                start = i
                word.clear()
            }
            else -> word.append(c)
        }
    }
    return CommandWord(text.take(start), word.toString())
}
