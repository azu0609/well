package dev.well.design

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

private val Hues =
    listOf(
        Color(0xFFE17076),
        Color(0xFF7BC862),
        Color(0xFFE5A64E),
        Color(0xFF65AADD),
        Color(0xFFA695E7),
        Color(0xFF4FBFC7),
    )

fun hueColor(hue: Int): Color = Hues[(hue - 1).mod(Hues.size)]

fun Color.ifEnabled(enabled: Boolean): Color = if (enabled) this else copy(alpha = 0.4f)
