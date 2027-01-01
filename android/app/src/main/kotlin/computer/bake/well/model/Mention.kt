package computer.bake.well.model

fun words(text: String): List<IntRange> {
    val words = mutableListOf<IntRange>()
    var i = 0
    while (i < text.length) {
        if (text[i].isWhitespace()) {
            i++
            continue
        }
        val start = i
        val quoted = text.startsWith("@\"", i)
        if (quoted) i += 2
        var escaped = false
        while (i < text.length) {
            val c = text[i]
            if (!quoted && c.isWhitespace()) break
            i++
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = quoted
                c == '"' && quoted -> break
            }
        }
        words += start until i
    }
    return words
}

fun mentioned(word: String): String? {
    val path = word.removePrefix("@").takeIf { it != word } ?: return null
    if (!path.startsWith('"')) return path.ifEmpty { null }
    val unquoted = StringBuilder()
    var i = 1
    while (i < path.length) {
        val c = path[i++]
        when {
            c == '"' -> return unquoted.toString().ifEmpty { null }
            c == '\\' && i < path.length && path[i] in "\"\\" -> unquoted.append(path[i++])
            else -> unquoted.append(c)
        }
    }
    return null
}

fun mention(path: String): String = "@" + quote(path)

internal fun quote(path: String): String =
    if (path.none { it.isWhitespace() || it == '"' || it == '\\' }) path
    else "\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

fun typing(text: String, cursor: Int): IntRange? =
    words(text.substring(0, cursor)).lastOrNull()?.takeIf {
        it.last + 1 == cursor && text[it.first] == '@'
    }
