package computer.bake.well.composer

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.ArcMenu
import computer.bake.well.design.Glyphs
import computer.bake.well.design.Slice
import computer.bake.well.design.ifEnabled
import computer.bake.well.model.Destination
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Efforts = listOf(null, "minimal", "low", "medium", "high", "xhigh", "max")

@Composable
internal fun ModelButton(destination: Destination) {
    val settings = destination.settings
    val models = destination.host.models
    val enabled = destination.host.error == null
    val setting = Efforts.indexOf(settings.effort).coerceAtLeast(0)
    val speedometer = remember(setting) { Glyphs.speedometer(setting, Efforts.size) }
    ArcMenu(
        models.map { Slice(it.model, it.model == settings.model) },
        Efforts.mapIndexed { index, effort ->
            Slice(
                effort ?: stringResource(R.string.effort_default),
                effort == settings.effort,
                effort?.let { index / (Efforts.size - 1f) },
            )
        },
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
        innerTitle = stringResource(R.string.model),
        outerTitle = stringResource(R.string.effort),
        enabled = enabled,
    ) {
        Icon(
            speedometer,
            stringResource(R.string.model_and_effort),
            Modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.ifEnabled(enabled),
        )
    }
}
