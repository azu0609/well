package dev.well.composer

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.well.design.ArcMenu
import dev.well.design.Glyphs
import dev.well.design.Slice
import dev.well.session.Destination
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

// What well-tui's /model offers; the endpoint picks when a session gives none.
private val Efforts = listOf(null, "minimal", "low", "medium", "high", "xhigh", "max")

@Composable
internal fun ModelButton(destination: Destination) {
    val settings = destination.settings
    val models = destination.host.models
    val setting = Efforts.indexOf(settings.effort).coerceAtLeast(0)
    val speedometer = remember(setting) { Glyphs.speedometer(setting, Efforts.size) }
    ArcMenu(
        models.map { Slice(it.model, it.model == settings.model) },
        Efforts.mapIndexed { index, effort ->
            Slice(
                effort ?: "default",
                effort == settings.effort,
                effort?.let { index / (Efforts.size - 1f) },
            )
        },
        // As well-model does, a model brings its full context window, when the endpoint says;
        // picked alone, it keeps the effort.
        onPick = { model, effort ->
            val picked = models[model]
            destination.use(
                buildMap {
                    put("model", JsonPrimitive(picked.model))
                    put("context", picked.context?.let(::JsonPrimitive) ?: JsonNull)
                    if (effort != null) put("effort", JsonPrimitive(Efforts[effort]))
                }
            )
        },
    ) {
        Icon(
            speedometer,
            "Model and effort",
            Modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
