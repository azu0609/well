package computer.bake.well.text

import android.content.res.Resources
import android.icu.number.Notation
import android.icu.number.NumberFormatter
import android.icu.number.Precision
import android.icu.text.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalResources
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

@Immutable
sealed interface Phrase {
    fun read(resources: Resources): String

    @Composable fun read(): String = read(LocalResources.current)
}

data class Verbatim(val text: String) : Phrase {
    override fun read(resources: Resources) = text
}

data class Worded(@param:StringRes val id: Int, val args: List<Any>) : Phrase {
    override fun read(resources: Resources): String {
        val words = args.map { if (it is Phrase) it.read(resources) else it }
        return resources.getString(id, *words.toTypedArray())
    }
}

data class Joined(val parts: List<Phrase>, val separator: String) : Phrase {
    override fun read(resources: Resources) = parts.joinToString(separator) { it.read(resources) }
}

data class Numeral(val n: Long, val compact: Boolean) : Phrase {
    override fun read(resources: Resources): String {
        val plain = NumberFormatter.withLocale(resources.locale)
        val format =
            if (compact) plain.notation(Notation.compactShort()).precision(Precision.maxFraction(1))
            else plain
        return format.format(n).toString()
    }
}

data class Dated(val date: LocalDate, val skeleton: String) : Phrase {
    override fun read(resources: Resources): String {
        val start = date.atStartOfDay(ZoneId.systemDefault()).toInstant()
        return DateFormat.getInstanceForSkeleton(skeleton, resources.locale)
            .format(Date.from(start))
    }
}

private val Resources.locale: Locale
    get() = configuration.locales[0]

fun phrase(@StringRes id: Int, vararg args: Any): Phrase = Worded(id, args.toList())
