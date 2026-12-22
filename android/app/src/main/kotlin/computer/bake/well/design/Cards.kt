package computer.bake.well.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.squircle.squircleSurface

// A Card's rows as lazy items, each drawing its own slice of the card.
fun <T : Any> LazyListScope.cardItems(
    items: List<T>,
    key: (T) -> Any,
    color: @Composable () -> Color = { CardDefaults.defaultColors().color },
    radius: Dp = CardDefaults.CornerRadius,
    row: @Composable (T) -> Unit,
) {
    itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
        val top = if (index == 0) radius else 0.dp
        val bottom = if (index == items.lastIndex) radius else 0.dp
        Box(Modifier.fillMaxWidth().squircleSurface(color(), top, top, bottom, bottom)) {
            row(item)
        }
    }
}

fun <T : Any> LazyListScope.glassCardItems(
    items: List<T>,
    key: (T) -> Any,
    row: @Composable (T) -> Unit,
) = cardItems(items, key, { GlassCardDefaults.color() }, GlassCardDefaults.CornerRadius, row)
