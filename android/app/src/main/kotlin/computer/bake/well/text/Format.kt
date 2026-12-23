package computer.bake.well.text

import android.content.Context
import android.text.format.DateFormat
import computer.bake.well.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

fun compact(n: Long): Phrase = Numeral(n, compact = true)

fun count(n: Int): Phrase = Numeral(n.toLong(), compact = false)

fun duration(seconds: Long): Phrase =
    when {
        seconds < 60 -> phrase(R.string.duration_seconds, seconds.coerceAtLeast(0))
        seconds < 3600 -> phrase(R.string.duration_minutes, seconds / 60)
        else -> phrase(R.string.duration_hours, seconds / 3600, seconds % 3600 / 60)
    }

fun day(seconds: Long): LocalDate =
    Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()

fun clock(context: Context, seconds: Long): String =
    DateFormat.getTimeFormat(context).format(Date(seconds * 1000))

fun heading(seconds: Long): Phrase {
    val date = day(seconds)
    val today = LocalDate.now()
    return when {
        date == today -> phrase(R.string.today)
        date == today.minusDays(1) -> phrase(R.string.yesterday)
        date.year == today.year -> Dated(date, "MMMMd")
        else -> Dated(date, "yMMMMd")
    }
}

fun period(seconds: Long): Phrase {
    val date = day(seconds)
    val today = LocalDate.now()
    return when {
        date == today -> phrase(R.string.today)
        date == today.minusDays(1) -> phrase(R.string.yesterday)
        date.isAfter(today.minusDays(7)) -> phrase(R.string.previous_7_days)
        date.year == today.year -> Dated(date.withDayOfMonth(1), "MMMM")
        else -> Dated(date.withDayOfMonth(1), "yMMMM")
    }
}

private val Whitespace = Regex("\\s+")

fun oneLine(text: String): String = text.replace(Whitespace, " ").trim()
