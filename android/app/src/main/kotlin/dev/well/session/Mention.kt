package dev.well.session

// well(5) MENTIONS: @ at the start of a word, then a path up to the next whitespace, or a path in
// double quotes, where \" and \\ stand for " and \.

// Each word of `text`, a quoted mention running to its closing quote whatever it holds.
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

// The path `word` mentions, if it is a whole mention.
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

fun mention(path: String): String =
    if (path.none { it.isWhitespace() || it == '"' || it == '\\' }) "@$path"
    else "@\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// The mention being typed, from its @ to `cursor`.
fun typing(text: String, cursor: Int): IntRange? =
    words(text.substring(0, cursor)).lastOrNull()?.takeIf {
        it.last + 1 == cursor && text[it.first] == '@'
    }
