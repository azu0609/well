package computer.bake.well.chat

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import computer.bake.well.design.Sheet
import computer.bake.well.model.Chat
import computer.bake.well.model.Well
import computer.bake.well.text.compact
import computer.bake.well.text.stem
import computer.bake.well.text.tilde
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun InfoSheet(
    show: Boolean,
    chat: Chat,
    well: Well,
    opener: FocusRequester,
    onTree: () -> Unit,
    onDismiss: () -> Unit,
) {
    val settings = chat.settings
    val usage = chat.usage
    Sheet(show, stem(chat.path), opener, onDismiss) {
        GlassCard(Modifier.fillMaxWidth()) {
            BasicComponent(title = "Host", summary = chat.host.name)
            BasicComponent(title = "Directory", summary = tilde(chat.dir))
            BasicComponent(
                title = "File",
                summary = tilde(chat.path),
                onClick = { well.platform.copy(chat.path) },
            )
            BasicComponent(title = "Model", summary = settings.model ?: "Default")
            BasicComponent(title = "Effort", summary = settings.effort ?: "Default")
        }
        if (usage != null) {
            GlassCard(Modifier.fillMaxWidth()) {
                val window = settings.context?.takeIf { it > 0 }
                val limit =
                    window?.let { "${compact(it)} · compacts at $CompactPercent%" }
                        ?: "an unknown window"
                BasicComponent(
                    title = "Context",
                    summary = "${compact(usage.context)} of $limit",
                    bottomAction = window?.let { { ContextBar(usage.context.toFloat() / it) } },
                )
                val cached = usage.cached
                BasicComponent(
                    title = "Sent",
                    summary =
                        "${compact(usage.input - (cached ?: 0))} fresh, ${compact(usage.output)} back",
                )
                BasicComponent(
                    title = "Cache",
                    summary =
                        cached?.let {
                            "${compact(it)} read, %.1f%% of input"
                                .format(100.0 * it / usage.input.coerceAtLeast(1))
                        } ?: "Unknown",
                )
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "Tree",
                summary = "Messages and their branches",
                onClick = onTree,
            )
        }
    }
}

@Composable
private fun ContextBar(fullness: Float) {
    val mark = MiuixTheme.colorScheme.onSurface
    LinearProgressIndicator(
        progress = { fullness.coerceIn(0f, 1f) },
        modifier =
            Modifier.fillMaxWidth().padding(top = 8.dp).drawWithContent {
                drawContent()
                val x = size.width * CompactAt
                val extra = 2.dp.toPx()
                drawLine(mark, Offset(x, -extra), Offset(x, size.height + extra), 1.5.dp.toPx())
            },
    )
}
