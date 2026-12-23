package computer.bake.well.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Fleeting
import computer.bake.well.design.Solar
import computer.bake.well.model.Host
import computer.bake.well.model.Target
import computer.bake.well.net.Summary
import computer.bake.well.text.Phrase
import computer.bake.well.text.count
import computer.bake.well.text.day
import computer.bake.well.text.directoryOf
import computer.bake.well.text.parentOf
import computer.bake.well.text.period
import computer.bake.well.text.stem
import java.time.LocalDate
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class Line(val host: Host, val session: Summary, val depth: Int) {
    val target = Target(host, session.path)
}

private val List<Line>.newest
    get() = maxOf { it.session.time }

internal class Section(val period: Phrase, val lines: List<Line>) {
    val recent = day(lines.newest).isAfter(LocalDate.now().minusDays(2))
}

internal fun sections(hosts: List<Host>, page: Page): List<Section> =
    hosts
        .flatMap { trees(it, it.sessions.orEmpty().filter(page.keep)) }
        .sortedByDescending { it.newest }
        .groupBy { period(it.newest) }
        .map { (period, trees) -> Section(period, trees.flatten()) }

@Composable
internal fun SectionHeader(
    section: Section,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = MiuixTheme.colorScheme.onBackgroundVariant
    val turn by animateFloatAsState(if (open) 90f else 0f)
    Row(
        modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            section.period.read(),
            Modifier.weight(1f),
            style = MiuixTheme.textStyles.subtitle,
            color = color,
            maxLines = 1,
        )
        Fleeting(!open) {
            Text(
                count(section.lines.size).read(),
                style = MiuixTheme.textStyles.footnote1,
                color = color,
            )
        }
        Icon(
            Solar.AltArrowRightLinear,
            stringResource(if (open) R.string.fold else R.string.unfold),
            Modifier.padding(start = 6.dp).size(16.dp).graphicsLayer { rotationZ = turn },
            tint = color,
        )
    }
}

private fun trees(host: Host, sessions: List<Summary>): List<List<Line>> {
    val listed = sessions.mapTo(HashSet()) { it.path }
    fun parent(session: Summary): String? {
        val folder = parentOf(session.path)
        if ("/.well/" !in "$folder/") return null
        val inside = "$folder.well"
        val beside = "${directoryOf(session.path)}/${stem(folder)}.well"
        return listOf(inside, beside).firstOrNull { it in listed }
    }
    val children = sessions.groupBy(::parent)
    fun MutableList<Line>.visit(session: Summary, depth: Int) {
        add(Line(host, session, depth))
        children[session.path].orEmpty().forEach { visit(it, depth + 1) }
    }
    return children[null].orEmpty().map { buildList { visit(it, 0) } }
}
