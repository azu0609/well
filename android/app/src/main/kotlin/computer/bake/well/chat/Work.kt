package computer.bake.well.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.Markdown
import computer.bake.well.design.Mono
import computer.bake.well.design.Solar
import computer.bake.well.model.Call
import computer.bake.well.model.Item
import computer.bake.well.model.Notice
import computer.bake.well.model.Reply
import computer.bake.well.model.Row
import computer.bake.well.model.Said
import computer.bake.well.model.Status
import computer.bake.well.model.Thought
import computer.bake.well.model.Work
import computer.bake.well.text.duration
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun headline(text: String): String =
    text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().trim('*', '#', ' ')

@Composable
internal fun ThoughtView(thought: Thought, actions: Actions) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val open = actions.expanded[thought.key] == true
    val title = headline(thought.text)
    var cut by remember { mutableStateOf(false) }
    val more = cut || thought.text.trim().trim('*', '#', ' ') != title
    Column(
        Modifier.fillMaxWidth()
            .padding(start = RowIndent + 4.dp, end = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = more) { actions.toggle(thought.key) }
    ) {
        if (open) {
            Markdown(
                thought.text,
                image = actions.image,
                color = gray,
                small = true,
                live = thought.time == null,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    Modifier.weight(1f, fill = false),
                    color = gray,
                    style = MiuixTheme.textStyles.body2.copy(fontStyle = FontStyle.Italic),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { cut = it.hasVisualOverflow },
                )
                if (more)
                    Icon(
                        Solar.AltArrowDownLinear,
                        null,
                        Modifier.padding(start = 6.dp).size(14.dp),
                        tint = gray,
                    )
            }
        }
    }
}

private fun Actions.toggle(key: String) {
    val open = expanded[key] != true
    expanded[key] = open
    if (open) onExpand()
}

private const val PREVIEW = 8

private val CommandLine = 17.sp

@Composable
internal fun CallView(call: Call, actions: Actions) {
    val colors = MiuixTheme.colorScheme
    val gray = colors.onSurfaceVariantSummary
    val open = actions.expanded[call.key] == true
    val output = call.output.trimEnd()
    val shown =
        when {
            open -> output
            call.status == Status.Running -> output.lines().takeLast(PREVIEW).joinToString("\n")
            else -> ""
        }
    var cut by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth()
            .padding(start = RowIndent, end = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .clickable(enabled = open || cut || output.isNotEmpty() || call.images.isNotEmpty()) {
                actions.toggle(call.key)
            }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row {
            Row(
                Modifier.weight(1f).padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!open && call.images.isNotEmpty())
                    Icon(
                        Solar.AlbumBoldDuotone,
                        stringResource(R.string.photos),
                        Modifier.size(16.dp),
                        tint = gray,
                    )
                if (call.name.isNotEmpty())
                    Text(
                        call.name,
                        color = gray,
                        fontFamily = Mono,
                        fontSize = 12.sp,
                        lineHeight = CommandLine,
                        maxLines = 1,
                    )
                Text(
                    call.args,
                    Modifier.weight(1f),
                    fontFamily = Mono,
                    fontSize = 12.sp,
                    lineHeight = CommandLine,
                    maxLines = if (open) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { cut = it.hasVisualOverflow },
                )
            }
            Box(
                Modifier.height(with(LocalDensity.current) { CommandLine.toDp() }),
                contentAlignment = Alignment.Center,
            ) {
                when (call.status) {
                    Status.Waiting -> Text("$", fontFamily = Mono, fontSize = 12.sp, color = gray)
                    Status.Running -> InfiniteProgressIndicator(color = gray, size = 14.dp)
                    Status.Passed ->
                        Icon(
                            Solar.CheckCircleLineDuotone,
                            stringResource(R.string.done),
                            Modifier.size(16.dp),
                            tint = colors.primary,
                        )
                    Status.Failed ->
                        Text("✗", fontFamily = Mono, fontSize = 13.sp, color = colors.error)
                }
            }
        }
        if (shown.isNotEmpty()) {
            Text(
                shown,
                Modifier.padding(top = 8.dp),
                fontFamily = Mono,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = gray,
            )
        }
        if (open) call.images.forEach { Brought(it) }
    }
}

@Composable
internal fun WorkView(work: Work, actions: Actions) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val open = actions.expanded[work.key] == true
    val calls =
        work.steps
            .filterIsInstance<Call>()
            .filter { it.name.isNotEmpty() }
            .groupingBy { it.name }
            .eachCount()
    val ran =
        calls.entries
            .map { (name, count) ->
                if (count == 1) name else stringResource(R.string.call_repeated, name, count)
            }
            .joinToString(", ")
    val summary =
        listOfNotNull(
                work.seconds?.let { stringResource(R.string.worked_for, duration(it).read()) }
                    ?: stringResource(R.string.worked),
                ran.takeIf { it.isNotEmpty() },
            )
            .joinToString(" · ")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = RowIndent)
                .clip(RoundedCornerShape(12.dp))
                .clickable { actions.toggle(work.key) }
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(summary, color = gray, style = MiuixTheme.textStyles.body2)
            Icon(
                if (open) Solar.AltArrowUpLinear else Solar.AltArrowDownLinear,
                null,
                Modifier.padding(start = 6.dp).size(16.dp),
                tint = gray,
            )
        }
        AnimatedVisibility(
            open,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                work.steps.forEach { step -> Step(step, actions) }
            }
        }
    }
}

@Composable
private fun Step(step: Item, actions: Actions) {
    when (step) {
        is Thought -> ThoughtView(step, actions)
        is Call -> CallView(step, actions)
        is Reply -> ReplyView(step, tail = true, actions)
        is Notice -> Service(step.text.read(), error = step.error)
        is Said -> Unit
    }
}
