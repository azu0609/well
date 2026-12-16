package dev.well.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.well.compact
import dev.well.design.Glyphs
import dev.well.design.Menu
import dev.well.design.Mono
import dev.well.session.Destination
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

// What well-tui's /model offers; the endpoint picks when a session gives none.
private val Efforts = listOf("minimal", "low", "medium", "high", "xhigh", "max")

@Composable
internal fun ModelButton(destination: Destination) {
    var otherModel by remember { mutableStateOf(false) }
    var otherEffort by remember { mutableStateOf(false) }
    val model = destination.settings.model
    val effort = destination.settings.effort
    val models = destination.host.models
    val customModel = model?.takeIf { models.none { known -> known.model == it } }
    val customEffort = effort?.takeIf { it !in Efforts }
    val setting = Efforts.indexOf(effort) + 1
    val speedometer = remember(setting) { Glyphs.speedometer(setting, Efforts.size + 1) }
    // As well-model does, a model brings its full context window, when the endpoint says.
    fun useModel(name: String) {
        val context = models.find { it.model == name }?.context
        destination.use(
            mapOf(
                "model" to JsonPrimitive(name),
                "context" to (context?.let(::JsonPrimitive) ?: JsonNull),
            )
        )
    }
    fun useEffort(effort: String?) =
        destination.use(mapOf("effort" to (effort?.let(::JsonPrimitive) ?: JsonNull)))
    val modelItems =
        models.map {
            DropdownItem(
                it.model,
                summary = it.context?.let(::compact),
                selected = it.model == model,
                onClick = { useModel(it.model) },
            )
        } + other(customModel) { otherModel = true }
    val effortItems =
        listOf(DropdownItem("Default", selected = effort == null, onClick = { useEffort(null) })) +
            Efforts.map { DropdownItem(it, selected = it == effort, onClick = { useEffort(it) }) } +
            other(customEffort) { otherEffort = true }
    val entry =
        DropdownEntry(
            listOf(
                DropdownItem("Model", summary = model ?: "Default", children = modelItems),
                DropdownItem("Effort", summary = effort ?: "Default", children = effortItems),
            )
        )
    var open by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val anchor = rememberGlassPopupAnchor()
    val icon =
        @Composable {
            Icon(
                speedometer,
                "Model and effort",
                Modifier.size(24.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    IconButton(
        onClick = {
            open = true
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        },
        modifier = Modifier.glassPopupAnchor(anchor, cornerRadius = 18.dp),
        minWidth = 36.dp,
        minHeight = 36.dp,
        content = icon,
    )
    Menu { backdrop ->
        GlassIconDropdownMenu(
            show = open,
            onDismissRequest = { open = false },
            anchor = anchor,
            anchorContent = { Box(Modifier.size(36.dp), Alignment.Center) { icon() } },
            entries = listOf(entry),
            backdrop = backdrop,
            horizontalAlignment = Alignment.Start,
        )
    }
    OtherDialog(
        otherModel,
        "Model",
        "Any model the endpoint serves",
        customModel,
        { otherModel = false },
        ::useModel,
    )
    OtherDialog(
        otherEffort,
        "Effort",
        "Any effort the model takes",
        customEffort,
        { otherEffort = false },
        ::useEffort,
    )
}

private fun other(custom: String?, onClick: () -> Unit) =
    if (custom == null) DropdownItem("Other…", onClick = onClick)
    else DropdownItem(custom, summary = "Other", selected = true, onClick = onClick)

@Composable
private fun OtherDialog(
    show: Boolean,
    title: String,
    summary: String,
    current: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val name = remember(show) { TextFieldState(current.orEmpty()) }
    WindowDialog(show = show, title = title, summary = summary, onDismissRequest = onDismiss) {
        val dismiss = LocalDismissState.current
        TextField(
            state = name,
            label = title,
            useLabelAsPlaceholder = true,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MiuixTheme.textStyles.main.copy(fontFamily = Mono),
            modifier = Modifier.padding(bottom = 16.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("Cancel", onClick = { dismiss?.invoke() }, modifier = Modifier.weight(1f))
            TextButton(
                "Use",
                onClick = {
                    onPick(name.text.trim().toString())
                    dismiss?.invoke()
                },
                enabled = name.text.isNotBlank(),
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}
