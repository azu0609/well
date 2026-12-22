package computer.bake.well.chat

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Sheet
import computer.bake.well.model.Chat
import computer.bake.well.model.Move
import computer.bake.well.model.Well
import computer.bake.well.model.move
import computer.bake.well.net.Node
import computer.bake.well.net.WellException
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
                well.toast(e.phrase)
                emptyList()
            }
    }
    Sheet(show, stringResource(R.string.tree), opener, onDismiss) {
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
