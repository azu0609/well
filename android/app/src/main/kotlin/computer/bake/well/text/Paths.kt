package computer.bake.well.text

fun baseName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }

fun parentOf(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }

fun stem(session: String): String = baseName(session).removeSuffix(".well")

fun directoryOf(session: String): String {
    val parts = session.split('/').dropLast(1)
    val well = parts.lastIndexOf(".well")
    return if (well < 0) parentOf(session) else parts.take(well).joinToString("/").ifEmpty { "/" }
}

fun nestOf(session: String): String =
    if ("/.well/" in session) session.removeSuffix(".well") + "/"
    else "${parentOf(session)}/.well/${stem(session)}/"

private val Home = Regex("^/(?:home/[^/]+|root)(?=/|$)")

fun tilde(path: String): String = Home.replace(path, "~")
