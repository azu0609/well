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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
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
            BasicComponent(title = stringResource(R.string.host), summary = chat.host.name)
            BasicComponent(title = stringResource(R.string.directory), summary = tilde(chat.dir))
            BasicComponent(
                title = stringResource(R.string.file),
                summary = tilde(chat.path),
                onClick = { well.platform.copy(chat.path) },
            )
            BasicComponent(
                title = stringResource(R.string.model),
                summary = settings.model ?: stringResource(R.string.unset),
            )
            BasicComponent(
                title = stringResource(R.string.effort),
                summary = settings.effort ?: stringResource(R.string.unset),
            )
        }
        if (usage != null) {
            GlassCard(Modifier.fillMaxWidth()) {
                val window = settings.context?.takeIf { it > 0 }
                val used = compact(usage.context).read()
                BasicComponent(
                    title = stringResource(R.string.context),
                    summary =
                        window?.let {
                            stringResource(
                                R.string.context_usage,
                                used,
                                compact(it).read(),
                                CompactPercent,
                            )
                        } ?: stringResource(R.string.context_usage_unknown, used),
                    bottomAction = window?.let { { ContextBar(usage.context.toFloat() / it) } },
                )
                val cached = usage.cached
                BasicComponent(
                    title = stringResource(R.string.sent),
                    summary =
                        stringResource(
                            R.string.sent_usage,
                            compact(usage.input - (cached ?: 0)).read(),
                            compact(usage.output).read(),
                        ),
                )
                BasicComponent(
                    title = stringResource(R.string.cache),
                    summary =
                        cached?.let {
                            stringResource(
                                R.string.cache_usage,
                                compact(it).read(),
                                100.0 * it / usage.input.coerceAtLeast(1),
                            )
                        } ?: stringResource(R.string.unknown),
                )
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = stringResource(R.string.tree),
                summary = stringResource(R.string.tree_summary),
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
