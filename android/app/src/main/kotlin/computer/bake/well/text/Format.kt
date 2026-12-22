package computer.bake.well.text

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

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
