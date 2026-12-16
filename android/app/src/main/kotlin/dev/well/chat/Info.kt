package dev.well.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.Host
import dev.well.Well
import dev.well.compact
import dev.well.design.Mono
import dev.well.design.Sheet
import dev.well.net.Node
import dev.well.net.WellException
import dev.well.session.Chat
import dev.well.stem
import dev.well.tilde
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

// What well-tui's status line says of a session, and what its aliases do with it.
@Composable
fun InfoSheet(
    show: Boolean,
    chat: Chat,
    well: Well,
    backdrop: Backdrop?,
    onTree: () -> Unit,
    onDismiss: () -> Unit,
) {
    val settings = chat.settings
    val usage = chat.usage
    Sheet(show, stem(chat.path), backdrop, onDismiss) {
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

// well-tree's tree: each message, and each reply a turn settled on, of this session and of the
// sessions beside it that share its first message.
@Composable
fun TreeSheet(
    show: Boolean,
    chat: Chat,
    well: Well,
    backdrop: Backdrop?,
    onMove: (Move) -> Unit,
    onDismiss: () -> Unit,
) {
    var nodes by remember { mutableStateOf<List<Node>?>(null) }
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        nodes =
            try {
                chat.host.server.tree(chat.path)
            } catch (e: WellException) {
                well.toast(e.message)
                emptyList()
            }
    }
    Sheet(show, "Tree", backdrop, onDismiss) {
        val all = nodes ?: return@Sheet
        GlassCard(Modifier.fillMaxWidth()) {
            branches(all, chat.path).forEach { branch ->
                val node = branch.node
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            well.launch {
                                onMove(chat.host.move(node, all, chat.dir))
                                onDismiss()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val colors = MiuixTheme.colorScheme
                    Text(
                        (if (branch.here) "● " else "  ") +
                            branch.prefix +
                            if (node.user) "▌ " else "  ",
                        fontFamily = Mono,
                        fontSize = 13.sp,
                        color = if (branch.here) colors.primary else colors.onSurfaceVariantSummary,
                    )
                    Text(
                        node.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim(),
                        color = if (node.user) colors.onSurface else colors.onSurfaceVariantSummary,
                        fontWeight = if (branch.here) FontWeight.Medium else FontWeight.Normal,
                        style = MiuixTheme.textStyles.body2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private class Branch(val node: Node, val prefix: String, val here: Boolean)

private fun branches(nodes: List<Node>, session: String): List<Branch> {
    fun shown(node: Node) = node.user || (node.rest && node.text.isNotBlank())
    fun above(from: Int?): Int? {
        var at = from
        while (at != null && !shown(nodes[at])) at = nodes[at].parent
        return at
    }
    val children = List(nodes.size + 1) { mutableListOf<Int>() }
    nodes.forEachIndexed { i, node ->
        if (shown(node)) children[above(node.parent)?.plus(1) ?: 0] += i
    }
    val here = nodes.indexOfFirst { session in it.tips }.takeIf { it >= 0 }?.let(::above)
    val rows = mutableListOf<Branch>()
    val stack = ArrayDeque(children[0].reversed().map { Triple(it, "", "") })
    while (stack.isNotEmpty()) {
        val (i, branch, indent) = stack.removeLast()
        rows += Branch(nodes[i], branch, here == i)
        val kids = children[i + 1]
        kids.withIndex().reversed().forEach { (k, kid) ->
            val (fork, below) =
                when {
                    kids.size == 1 -> "" to ""
                    k == kids.lastIndex -> "└─ " to "   "
                    else -> "├─ " to "│  "
                }
            stack += Triple(kid, indent + fork, indent + below)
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
