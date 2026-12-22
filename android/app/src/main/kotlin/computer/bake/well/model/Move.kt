package computer.bake.well.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import computer.bake.well.R
import computer.bake.well.net.Node
import computer.bake.well.net.WellException

class Move(val host: Host, val path: String?, val dir: String, val text: String = "")

private suspend fun Host.reach(node: Node): String =
    node.tips.firstOrNull() ?: server.fork(node.files.first(), node.end)

suspend fun Host.move(node: Node, nodes: List<Node>, dir: String): Move =
    if (!node.user) Move(this, reach(node), dir)
    else Move(this, node.parent?.let { reach(nodes[it]) }, dir, node.text)

suspend fun Host.move(session: String, end: Long, dir: String): Move {
    val nodes = server.tree(session)
    val node =
        nodes.find { it.end == end && session in it.files }
            ?: throw WellException(R.string.step_missing)
    return move(node, nodes, dir)
}
