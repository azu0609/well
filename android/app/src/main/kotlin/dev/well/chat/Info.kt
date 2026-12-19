package dev.well.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.well.Host
import dev.well.Well
import dev.well.compact
import dev.well.design.Sheet
import dev.well.net.Node
import dev.well.net.WellException
import dev.well.session.Chat
import dev.well.stem
import dev.well.tilde
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

// What well-tui's status line says of a session, and what its aliases do with it.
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
                val window = settings.context
                BasicComponent(
                    title = "Context",
                    summary =
                        "${compact(usage.context)} of ${window?.let(::compact) ?: "an unknown window"}",
                    bottomAction =
                        window?.let {
                            {
                                LinearProgressIndicator(
                                    progress = { (usage.context.toFloat() / it).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                )
                            }
                        },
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

// well-tree's tree: each message and reply of this session and of the sessions beside it that
// share its first message.
@Composable
fun TreeSheet(
    show: Boolean,
    chat: Chat,
    well: Well,
    opener: FocusRequester,
    onMove: (Move) -> Unit,
    onDismiss: () -> Unit,
) {
    var nodes by remember(chat.path) { mutableStateOf<List<Node>?>(null) }
    LaunchedEffect(show, chat.path) {
        if (!show) return@LaunchedEffect
        nodes =
            try {
                chat.host.server.tree(chat.path)
            } catch (e: WellException) {
                well.toast(e.message)
                emptyList()
            }
    }
    Sheet(show, "Tree", opener, onDismiss) {
        val all = nodes ?: return@Sheet
        GlassCard(Modifier.fillMaxWidth()) {
            branches(all, chat.path).forEach { branch ->
                TreeRow(branch) {
                    onDismiss()
                    well.launch { onMove(chat.host.move(branch.node, all, chat.dir)) }
                }
            }
        }
    }
}

private val Indent = 16.dp
private val Mark = 14.dp

@Composable
private fun TreeRow(branch: Branch, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val node = branch.node
    val rail = colors.onSurfaceVariantSummary.copy(alpha = 0.4f)
    val mark = if (branch.here) colors.primary else colors.onSurfaceVariantSummary
    Text(
        node.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim(),
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .drawBehind {
                val start = 16.dp.toPx()
                val width = Indent.toPx()
                val mid = size.height / 2
                val stroke = 1.dp.toPx()
                branch.rails.forEachIndexed { i, kind ->
                    val x = start + width * i + width / 2
                    val bottom = if (kind == Rail.Elbow) mid else size.height
                    if (kind != Rail.Blank) drawLine(rail, Offset(x, 0f), Offset(x, bottom), stroke)
                    if (kind == Rail.Tee || kind == Rail.Elbow)
                        drawLine(rail, Offset(x, mid), Offset(x + width / 2, mid), stroke)
                }
                val at = start + width * branch.rails.size + 4.dp.toPx()
                if (node.user)
                    drawRoundRect(
                        mark,
                        Offset(at - 1.5.dp.toPx(), mid - 7.dp.toPx()),
                        Size(3.dp.toPx(), 14.dp.toPx()),
                        CornerRadius(1.5.dp.toPx()),
                    )
                else if (branch.here) drawCircle(mark, 3.dp.toPx(), Offset(at, mid))
            }
            .padding(
                start = 16.dp + Indent * branch.rails.size + Mark,
                end = 16.dp,
                top = 10.dp,
                bottom = 10.dp,
            ),
        color =
            when {
                branch.here -> colors.primary
                node.user -> colors.onSurface
                else -> colors.onSurfaceVariantSummary
            },
        fontWeight = if (branch.here) FontWeight.Medium else FontWeight.Normal,
        style = MiuixTheme.textStyles.body2,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private enum class Rail {
    Line,
    Blank,
    Tee,
    Elbow,
}

private class Branch(val node: Node, val rails: List<Rail>, val here: Boolean)

private fun branches(nodes: List<Node>, session: String): List<Branch> {
    val children = List(nodes.size + 1) { mutableListOf<Int>() }
    nodes.forEachIndexed { i, node -> children[node.parent?.plus(1) ?: 0] += i }
    val here = nodes.indexOfFirst { session in it.tips }
    val rows = mutableListOf<Branch>()
    val stack = ArrayDeque(children[0].reversed().map { it to emptyList<Rail>() })
    while (stack.isNotEmpty()) {
        val (i, rails) = stack.removeLast()
        rows += Branch(nodes[i], rails, here == i)
        val past = rails.map {
            when (it) {
                Rail.Tee -> Rail.Line
                Rail.Elbow -> Rail.Blank
                else -> it
            }
        }
        val kids = children[i + 1]
        kids.withIndex().reversed().forEach { (k, kid) ->
            stack +=
                kid to
                    when {
                        kids.size == 1 -> past
                        k == kids.lastIndex -> past + Rail.Elbow
                        else -> past + Rail.Tee
                    }
        }
    }
    return rows
}

// Where a move leads: the session at `path`, or with none a new one in `dir`, with `text` typed.
class Move(val host: Host, val path: String?, val dir: String, val text: String = "")

// The session that ends at `node`, or else a copy of one up to it.
private suspend fun Host.reach(node: Node): String =
    node.tips.firstOrNull() ?: server.fork(node.files.first(), node.end)

// well-tree's moves: to just before a message, with it typed to send again, or on from a reply.
suspend fun Host.move(node: Node, nodes: List<Node>, dir: String): Move =
    if (!node.user) Move(this, reach(node), dir)
    else Move(this, node.parent?.let { reach(nodes[it]) }, dir, node.text)

// The move from the step of this session that ends at `end`.
suspend fun Host.move(session: String, end: Long, dir: String): Move {
    val nodes = server.tree(session)
    val node =
        nodes.find { it.end == end && session in it.files }
            ?: throw WellException("That step is not in the tree")
    return move(node, nodes, dir)
}
