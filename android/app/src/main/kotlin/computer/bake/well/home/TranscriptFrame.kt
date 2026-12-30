package computer.bake.well.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.Mono
import computer.bake.well.design.Solar
import computer.bake.well.model.Call
import computer.bake.well.model.Chat
import computer.bake.well.model.Day
import computer.bake.well.model.Notice
import computer.bake.well.model.Reply
import computer.bake.well.model.Row
import computer.bake.well.model.Said
import computer.bake.well.model.Status
import computer.bake.well.model.Thought
import computer.bake.well.model.Work
import computer.bake.well.model.Working
import computer.bake.well.net.Summary
import computer.bake.well.text.oneLine
import computer.bake.well.widget.prose
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun tail(rows: List<Row>) =
    rows
        .asReversed()
        .asSequence()
        .filterNot { it is Day }
        .flatMap { if (it is Work) it.steps.asReversed().take(2) else listOf(it) }
        .take(4)
        .toList()
        .asReversed()

@Composable
internal fun TranscriptFrame(
    chat: Chat,
    session: Summary?,
    draft: String,
    tint: Color,
    tilt: () -> Float,
    modifier: Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val rows = remember(chat.rows) { tail(chat.rows) }
    Box(
        modifier
            .fillMaxSize()
            .clearAndSetSemantics {}
            .background(lerp(colors.surface, tint, 0.19f), RoundedCornerShape(13.dp))
            .padding(horizontal = 8.dp, vertical = 11.dp)
    ) {
        AnimatedContent(
            rows,
            modifier =
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        rotationZ = tilt()
                        shape = RoundedCornerShape(10.dp)
                        shadowElevation = 3.dp.toPx()
                        clip = true
                    }
                    .background(colors.surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.BottomStart,
            contentKey = { it.lastOrNull()?.key },
            transitionSpec = {
                (fadeIn() + slideInVertically { it / 4 }) togetherWith
                    (fadeOut() + slideOutVertically { -it / 4 })
            },
        ) { lines ->
            Column(
                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (lines.isEmpty()) {
                    val opening = session?.opening.orEmpty()
                    val last = session?.last.orEmpty()
                    Bubble(opening, mine = true)
                    if (last != opening) Bubble(remember(last) { prose(last) }, mine = false)
                    if (draft.isNotBlank()) Bubble(draft, mine = true)
                }
                for (line in lines) when (line) {
                    is Said ->
                        Bubble(
                            line.text.ifBlank { line.attached.firstOrNull()?.path.orEmpty() },
                            mine = line.from == null,
                        )
                    is Reply -> {
                        val text = remember(line.text) { prose(line.text).trim() }
                        Bubble(if (line.end == null) text.takeLast(36) else text, mine = false)
                    }
                    is Call -> Tool(line)
                    is Thought ->
                        Caption(if (line.time == null) line.text.takeLast(18) else line.text)
                    is Notice -> Caption(line.text.read())
                    Working -> Caption(stringResource(R.string.reasoning))
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
    if (text.isBlank()) return
    val colors = MiuixTheme.colorScheme
    val surface = colors.surfaceContainer
    Box(
        Modifier.fillMaxWidth(),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            oneLine(text.take(120)),
            Modifier.background(
                    if (mine) lerp(surface, colors.primary, 0.18f) else surface,
                    RoundedCornerShape(9.dp),
                )
                .padding(horizontal = 7.dp, vertical = 4.dp),
            fontSize = 9.sp,
            lineHeight = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Tool(call: Call) {
    val colors = MiuixTheme.colorScheme
    val icon =
        when (call.status) {
            Status.Waiting,
            Status.Running -> Solar.FileTerminalBoldDuotone
            Status.Passed -> Solar.CheckCircleLineDuotone
            Status.Failed -> Solar.DangerTriangleBoldDuotone
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            icon,
            null,
            Modifier.size(11.dp),
            tint = if (call.status == Status.Failed) colors.error else colors.primary,
        )
        val detail =
            if (call.status == Status.Running && call.output.isNotBlank())
                call.output.trimEnd().takeLast(14)
            else call.args.take(80)
        Caption("${call.name} $detail")
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        oneLine(text.take(96)),
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        fontFamily = Mono,
        fontSize = 9.sp,
        lineHeight = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
