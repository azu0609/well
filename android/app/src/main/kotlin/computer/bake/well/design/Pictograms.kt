package computer.bake.well.design

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import computer.bake.well.net.Pictogram
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

const val HostIcon = "solar:server-2-bold-duotone"

// Solar's bold duotone icons, by the Iconify id hosts name them with.
object Pictograms {
    class Entry(val name: String, val category: String) {
        val label = name.removePrefix("solar:").removeSuffix("-bold-duotone").replace('-', ' ')
        val words = "$category $label".lowercase()
    }

    val all: List<Entry> by lazy {
        read("index.tsv")
            .orEmpty()
            .lineSequence()
            .filter(String::isNotEmpty)
            .map { line -> line.split('\t').let { (category, name) -> Entry(name, category) } }
            .toList()
    }

    private val vectors = HashMap<String, ImageVector>()

    // Falls back on the host icon for names from icon sets this client lacks.
    fun vector(name: String?): ImageVector {
        val wanted = name ?: HostIcon
        return vectors.getOrPut(wanted) { parse(wanted) ?: vector(HostIcon) }
    }

    private fun parse(name: String): ImageVector? {
        val paths = read(name.replace(':', '/')) ?: return null
        return icon(name) {
            paths.lineSequence().filter(String::isNotEmpty).forEach { path ->
                val (alpha, rule, data) = path.split(' ', limit = 3)
                fill(data, alpha.toFloat(), evenOdd = rule == "evenodd")
            }
        }
    }

    private fun read(path: String): String? =
        Pictograms::class.java.getResourceAsStream("/pictograms/$path")?.bufferedReader()?.use {
            it.readText()
        }
}

val Pictogram?.color: Color
    @Composable
    @ReadOnlyComposable
    get() = this?.tint?.let { Color(it.toInt()) } ?: MiuixTheme.colorScheme.primary

@Composable
fun PictogramIcon(pictogram: Pictogram?, modifier: Modifier = Modifier) {
    Icon(Pictograms.vector(pictogram?.name), null, modifier, tint = pictogram.color)
}

@Composable
fun PictogramBadge(
    pictogram: Pictogram?,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    shape: Shape = CircleShape,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(pictogram, label = "pictogram") { PictogramIcon(it, Modifier.size(size * 0.55f)) }
    }
}

@Composable
fun AvatarGroup(pictograms: List<Pictogram?>, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val step = size * 0.62f
    Box(modifier.size(size + step * (pictograms.size - 1).coerceAtLeast(0), size)) {
        pictograms.forEachIndexed { index, pictogram ->
            PictogramBadge(
                pictogram,
                Modifier.offset(x = step * index),
                size,
                if (index == 0) CircleShape else Overlapped(step),
            )
        }
    }
}

// A circle with the one before it, a step back, cut out along with a thin gap.
private data class Overlapped(val step: Dp) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val back = with(density) { step.toPx() }
        val shift = if (layoutDirection == LayoutDirection.Ltr) -back else back
        val gap = with(density) { 2.dp.toPx() }
        val self = Path().apply { addOval(Rect(Offset.Zero, size)) }
        val before =
            Path().apply {
                addOval(Rect(size.center + Offset(shift, 0f), size.minDimension / 2 + gap))
            }
        return Outline.Generic(Path.combine(PathOperation.Difference, self, before))
    }
}
