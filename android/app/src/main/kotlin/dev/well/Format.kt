package dev.well

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

fun baseName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }

fun parentOf(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }

// The name a session goes by.
fun stem(session: String): String = baseName(session).removeSuffix(".well")

// well(5): the directory above the nearest .well the session's file is in, or else the one it
// is in.
fun directoryOf(session: String): String {
    val parts = session.split('/').dropLast(1)
    val well = parts.lastIndexOf(".well")
    return if (well < 0) parentOf(session) else parts.take(well).joinToString("/").ifEmpty { "/" }
}

// well-serve keeps the host's home to itself, so this guesses it.
private val Home = Regex("^/(?:home/[^/]+|root)(?=/|$)")

fun tilde(path: String): String = Home.replace(path, "~")

// Two letters for an avatar, from the first two words of a session's name.
fun initials(name: String): String =
    name
        .split('-', '_', ' ', '.')
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.take(1) }
        .uppercase()
        .ifEmpty { "?" }

// well(5): a session's color, as an index of base16 red, green, yellow, blue, magenta or cyan.
fun hue(session: String): Int {
    var hash = 0xcbf29ce484222325uL
    for (byte in session.encodeToByteArray()) {
        hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
    }
    return 1 + (hash % 6uL).toInt()
}

fun compact(n: Long): String {
    val units =
        listOf('T' to 1_000_000_000_000L, 'B' to 1_000_000_000L, 'M' to 1_000_000L, 'k' to 1_000L)
    val (suffix, unit) =
        units.firstOrNull { (_, unit) -> n >= unit - unit / 20_000 } ?: return n.toString()
    return "%.1f%c".format(n.toDouble() / unit, suffix)
}

fun duration(seconds: Long): String =
    when {
        seconds < 60 -> "${seconds.coerceAtLeast(0)}s"
        seconds < 3600 -> "${seconds / 60}m"
        else -> "${seconds / 3600}h ${seconds % 3600 / 60}m"
    }

fun day(seconds: Long): LocalDate =
    Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()

fun clock(context: Context, seconds: Long): String =
    DateFormat.getTimeFormat(context).format(Date(seconds * 1000))

// "Today", or the date, as a chat heads the messages of a day.
fun heading(seconds: Long): String {
    val date = day(seconds)
    val today = LocalDate.now()
    return when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        date.year == today.year -> date.format(DateTimeFormatter.ofPattern("MMMM d"))
        else -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
    }
}

// Today, Yesterday, the week before, then each month, as a list of sessions groups them.
fun period(seconds: Long): String {
    val date = day(seconds)
    val today = LocalDate.now()
    return when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        date.isAfter(today.minusDays(7)) -> "Previous 7 Days"
        date.year == today.year -> date.format(DateTimeFormatter.ofPattern("MMMM"))
        else -> date.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    }
}

// The time today, the weekday this week, or else the date, as a chat list has them.
fun recency(context: Context, seconds: Long): String {
    val date = day(seconds)
    val today = LocalDate.now()
    return when {
        date == today -> clock(context, seconds)
        date.isAfter(today.minusDays(7)) -> date.format(DateTimeFormatter.ofPattern("EEE"))
        else ->
            DateUtils.formatDateTime(
                context,
                seconds * 1000,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE,
            )
    }
}
