package computer.bake.well.design

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

val Mono = FontFamily.Monospace

val Readable = 720.dp

fun Modifier.readable() = fillMaxWidth().wrapContentWidth().width(Readable)

@Composable
fun WellTheme(content: @Composable () -> Unit) {
    val controller = remember { ThemeController(ColorSchemeMode.MonetSystem) }
    MiuixTheme(controller = controller, content = content)
}

val Hues =
    mapOf(
        "Red" to Color(0xFFE17076),
        "Green" to Color(0xFF7BC862),
        "Orange" to Color(0xFFE5A64E),
        "Blue" to Color(0xFF65AADD),
        "Purple" to Color(0xFFA695E7),
        "Teal" to Color(0xFF4FBFC7),
    )

fun hueColor(hue: Int): Color = Hues.values.elementAt((hue - 1).mod(Hues.size))

fun Color.ifEnabled(enabled: Boolean): Color = if (enabled) this else copy(alpha = 0.4f)
