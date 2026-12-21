package dev.well.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.well.Host
import dev.well.Well
import dev.well.design.Heading
import dev.well.design.Mono
import dev.well.design.Solar
import dev.well.design.TopBar
import dev.well.design.readable
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private class Editing(val host: Host?)

@Composable
internal fun SettingsLayout(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    val backdrop = rememberLayerBackdrop()
    val colors = MiuixTheme.colorScheme
    val scroll = rememberScrollState()
    Scaffold(
        topBar = {
            TopBar(
                backdrop,
                scrolled = scroll.canScrollBackward,
                navigation = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            Solar.AltArrowLeftLinear,
                            "Back",
                            Modifier.size(24.dp),
                            tint = colors.onSurface,
                        )
                    }
                },
            ) {
                Heading(title)
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize()
                .layerBackdrop(backdrop)
                .background(colors.surface)
                .verticalScroll(scroll)
                .padding(padding)
                .readable()
        ) {
            content()
        }
    }
}

@Composable
fun SettingsPage(well: Well, onBack: () -> Unit, onModels: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    var editing by remember { mutableStateOf<Editing?>(null) }
    SettingsLayout("Settings", onBack) {
        SmallTitle("Hosts")
        Card(Modifier.padding(horizontal = 12.dp)) {
            well.hosts.forEach { host ->
                ArrowPreference(
                    title = host.name,
                    summary =
                        host.error
                            ?: listOfNotNull(
                                    host.address,
                                    host.sessions?.let { "${it.size} sessions" },
                                )
                                .joinToString(" · "),
                    summaryColor =
                        if (host.error != null)
                            BasicComponentDefaults.summaryColor(color = colors.error)
                        else BasicComponentDefaults.summaryColor(),
                    onClick = { editing = Editing(host) },
                )
            }
            ArrowPreference(title = "Add a Host", onClick = { editing = Editing(null) })
        }
        Text(
            "well-serve neither authenticates nor encrypts, so give each host an address only you can reach, such as one on your tailnet.",
            Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceVariantSummary,
        )
        DictationSettings(well.platform.models, onModels)
    }
    HostDialog(well, editing, onDismiss = { editing = null })
}

@Composable
private fun HostDialog(well: Well, editing: Editing?, onDismiss: () -> Unit) {
    val host = editing?.host
    val name = remember(editing) { TextFieldState(host?.name.orEmpty()) }
    val address = remember(editing) { TextFieldState(host?.address.orEmpty()) }
    WindowDialog(
        show = editing != null,
        title = if (host == null) "Add a Host" else host.name,
        summary = "Where well-serve listens, such as 100.64.0.1:7070",
        onDismissRequest = onDismiss,
    ) {
        val dismiss = LocalDismissState.current
        TextField(
            state = name,
            label = "Name",
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        TextField(
            state = address,
            label = "Address",
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MiuixTheme.textStyles.main.copy(fontFamily = Mono),
            modifier = Modifier.padding(bottom = 16.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (host != null) {
                TextButton(
                    "Remove",
                    onClick = {
                        well.remove(host)
                        dismiss?.invoke()
                    },
                    modifier = Modifier.weight(1f),
                    colors =
                        ButtonDefaults.textButtonColorsPrimary(
                            color = MiuixTheme.colorScheme.error,
                            textColor = MiuixTheme.colorScheme.onError,
                        ),
                )
            } else {
                TextButton(
                    "Cancel",
                    onClick = { dismiss?.invoke() },
                    modifier = Modifier.weight(1f),
                )
            }
            TextButton(
                "Save",
                onClick = {
                    val (named, at) = name.text.toString() to address.text.toString()
                    if (host == null) well.add(named, at) else well.edit(host, named, at)
                    dismiss?.invoke()
                },
                enabled = address.text.isNotBlank(),
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}
