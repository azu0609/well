package computer.bake.well.widget

sealed interface Part {
    val text: String
}

data class Prose(override val text: String) : Part

data class Markup(override val text: String, val open: Boolean) : Part

private val Blocks =
    setOf(
            "article aside blockquote button canvas details dialog div dl fieldset figure footer form",
            "h1 h2 h3 h4 h5 h6 header input label main meter nav ol output p pre progress section",
            "select style script svg table textarea ul",
        )
        .flatMapTo(HashSet()) { it.split(' ') }

private val Void =
    setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "wbr")

private val Raw = setOf("script", "style", "textarea", "title")

private val Fence = Regex(""" {0,3}(`{3,}|~{3,})(.*)""")
private val Opening = Regex(""" {0,3}<([a-zA-Z][\w-]*)(?=[\s/>]|$)""")
private val Next = Regex("""\s*<([a-zA-Z][\w-]*)(?=[\s/>])""")
private val Unfinished = Regex("""\s*(?:<[\w-]*)?""")
private val Tag = Regex("""<!--[\s\S]*?-->|<(/?)([a-zA-Z][\w-]*)((?:"[^"]*"|'[^']*'|[^'">])*+)>""")

private fun Regex.block(text: String, at: Int) =
    matchAt(text, at)?.groupValues?.get(1)?.lowercase() in Blocks

fun parts(text: String, live: Boolean): List<Part> = buildList {
    if ('<' !in text) {
        if (text.isNotBlank()) add(Prose(text))
        return@buildList
    }
    var start = 0
    var at = 0
    var fence: String? = null
    fun prose(end: Int) {
        val prose = text.substring(start, end)
        if (prose.isNotBlank()) add(Prose(prose))
    }
    while (at < text.length) {
        val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        val line = text.substring(at, end)
        val mark = Fence.matchEntire(line)
        when {
            fence != null ->
                if (
                    mark != null &&
                        mark.groupValues[1].startsWith(fence) &&
                        mark.groupValues[2].isBlank()
                )
                    fence = null
            mark != null -> fence = mark.groupValues[1]
            Opening.block(text, at) -> {
                val close = closing(text, at) ?: text.length
                prose(at)
                val last = live && Unfinished.matches(text.substring(close))
                add(Markup(text.substring(at, close), open = last))
                start = close
                at = close
                continue
            }
            live && end == text.length && Unfinished.matches(line) -> {
                prose(at)
                return@buildList
            }
        }
        at = end + 1
    }
    prose(text.length)
}

fun prose(text: String): String =
    parts(text, live = false).filterIsInstance<Prose>().joinToString(" ") { it.text }

// Where the elements starting at `from` end, siblings included, or null if they don't yet.
private fun closing(text: String, from: Int): Int? {
    val open = ArrayList<String>()
    var at = from
    while (true) {
        val tag = Tag.find(text, at) ?: return null
        at = tag.range.last + 1
        val (slash, written, attributes) = tag.destructured
        val name = written.lowercase()
        when {
            slash.isNotEmpty() -> {
                val opened = open.lastIndexOf(name)
                if (opened >= 0) open.subList(opened, open.size).clear()
            }
            name.isEmpty() || name in Void || attributes.endsWith("/") -> Unit
            else -> {
                open += name
                if (name in Raw) {
                    at = text.indexOf("</$name", at, ignoreCase = true)
                    if (at < 0) return null
                }
            }
        }
        if (open.isEmpty() && !Next.block(text, at)) return at
    }
}
