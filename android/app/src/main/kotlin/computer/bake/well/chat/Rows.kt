package computer.bake.well.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.BubbleShape
import computer.bake.well.design.Markdown
import computer.bake.well.design.Menu
import computer.bake.well.design.Solar
import computer.bake.well.design.TailWidth
import computer.bake.well.design.hueColor
import computer.bake.well.design.modal
import computer.bake.well.model.Call
import computer.bake.well.model.Day
import computer.bake.well.model.Notice
import computer.bake.well.model.Pending
import computer.bake.well.model.Reply
import computer.bake.well.model.Row
import computer.bake.well.model.Said
import computer.bake.well.model.Thought
import computer.bake.well.model.Work
import computer.bake.well.model.Working
import computer.bake.well.model.describe
import computer.bake.well.model.kind
import computer.bake.well.text.clock
import computer.bake.well.text.heading
import computer.bake.well.text.stem
import computer.bake.well.widget.Markup
import computer.bake.well.widget.Prose
import computer.bake.well.widget.WidgetView
import computer.bake.well.widget.Widgets
import computer.bake.well.widget.parts
import kotlin.math.max
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.theme.MiuixTheme

class Actions(
    val session: String,
    val widgets: Widgets,
    val covered: () -> Dp,
    val expanded: SnapshotStateMap<String, Boolean>,
    val onExpand: () -> Unit,
    val onOpen: (session: String) -> Unit,
    val onCopy: (String) -> Unit,
    val onEdit: (Said) -> Unit,
    val onBranch: (Reply) -> Unit,
    val onRecall: (Pending) -> Unit,
)

fun side(row: Row?): Boolean? =
    when (row) {
        is Said -> row.from == null
        is Pending -> if (row.entry.line != null) null else row.entry.from == null
        is Reply -> false
        else -> null
    }

@Composable
fun RowView(row: Row, tail: Boolean, actions: Actions) {
    when (row) {
        is Said -> SaidView(row, tail, actions)
        is Reply -> ReplyView(row, tail, actions)
        is Thought -> ThoughtView(row, actions)
        is Call -> CallView(row, actions)
        is Work -> WorkView(row, actions)
        is Notice -> Service(row.text.read(), error = row.error)
        is Day -> Service(heading(row.time).read())
        is Pending -> PendingView(row, tail, actions)
        Working -> WorkingView()
    }
}

@Composable
private fun SaidView(said: Said, tail: Boolean, actions: Actions) {
    val from = said.from
    val menu = buildList {
        if (said.text.isNotBlank())
            add(
                DropdownItem(stringResource(R.string.copy), onClick = { actions.onCopy(said.text) })
            )
        if (from == null)
            add(DropdownItem(stringResource(R.string.edit), onClick = { actions.onEdit(said) }))
        else
            add(
                DropdownItem(
                    stringResource(R.string.open_session, stem(from)),
                    onClick = { actions.onOpen(from) },
                )
            )
    }
    Bubble(speaker = from, tail = tail, menu = menu) {
        if (from != null) Sender(from, actions.onOpen)
        said.attached.forEach { Brought(it) }
        Stamped(said.text, said.time, null)
    }
}

@Composable
internal fun ReplyView(reply: Reply, tail: Boolean, actions: Actions) {
    val menu = buildList {
        add(DropdownItem(stringResource(R.string.copy), onClick = { actions.onCopy(reply.text) }))
        if (reply.end != null)
            add(
                DropdownItem(
                    stringResource(R.string.branch_from_here),
                    onClick = { actions.onBranch(reply) },
                )
            )
    }
    Bubble(speaker = actions.session, tail = tail, menu = menu) {
        val parts = remember(reply.text, reply.end) { parts(reply.text, live = reply.end == null) }
        parts.forEach {
            when (it) {
                is Prose -> Markdown(it.text)
                is Markup -> WidgetView(it, actions.widgets, actions.covered)
            }
        }
        if (reply.time != null) Meta(reply.time, null, Modifier.align(Alignment.End))
    }
}

@Composable
private fun PendingView(pending: Pending, tail: Boolean, actions: Actions) {
    val entry = pending.entry
    entry.line?.let {
        val next =
            if (it.kind == "well.compact") stringResource(R.string.next_compact)
            else describe(it)?.read().orEmpty()
        return Service(stringResource(R.string.next, next), icon = Solar.ClockCircleLinear)
    }
    val text = entry.text.orEmpty()
    val mine = entry.from == null
    val menu = buildList {
        add(DropdownItem(stringResource(R.string.copy), onClick = { actions.onCopy(text) }))
        if (mine)
            add(
                DropdownItem(
                    stringResource(R.string.back_to_composer),
                    onClick = { actions.onRecall(pending) },
                )
            )
    }
    Bubble(speaker = entry.from, tail = tail, menu = menu, faded = true) {
        entry.from?.let { Sender(it, actions.onOpen) }
        Stamped(text, null, Solar.ClockCircleLinear)
    }
}

@Composable
private fun Bubble(
    speaker: String?,
    tail: Boolean,
    menu: List<DropdownItem>,
    faded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(Rect.Zero) }
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val haptics = LocalHapticFeedback.current
    val colors = MiuixTheme.colorScheme
    val mine = speaker == null
    val color =
        if (mine) colors.primary.copy(alpha = 0.18f).compositeOver(colors.surfaceContainer)
        else colors.surfaceContainer
    val shape = remember(mine, tail) { BubbleShape(tail && !mine) }
    Row(
        Modifier.fillMaxWidth()
            .padding(start = if (mine) 48.dp else 0.dp, end = if (mine) 0.dp else 48.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (speaker != null) Monogram(speaker, shown = tail)
        Box {
            Column(
                Modifier.padding(start = if (mine) 0.dp else TailWidth)
                    .widthIn(min = 64.dp, max = 560.dp)
                    .onPlaced { placed[0] = it }
                    .graphicsLayer { alpha = if (faded) 0.6f else 1f }
                    .background(color, shape)
                    .pointerInput(menu) {
                        detectTapGestures(
                            onLongPress = { press ->
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                at = Rect(placed[0]?.localToWindow(press) ?: press, Size.Zero)
                                open = true
                            }
                        )
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                content = content,
            )
            Menu { backdrop ->
                GlassPopup(
                    show = open,
                    onDismissRequest = { open = false },
                    modifier = Modifier.modal(open, null) { open = false },
                    anchorBounds = at,
                    backdrop = backdrop,
                    horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                ) {
                    menu.forEach { item ->
                        GlassPopupItem(
                            item.text,
                            onClick = {
                                open = false
                                item.onClick?.invoke()
                            },
                        )
                    }
                }
            }
        }
    }
}

private val MonogramSize = 32.dp

internal val RowIndent = MonogramSize + TailWidth

@Composable
private fun Monogram(session: String, shown: Boolean) {
    Box(Modifier.size(MonogramSize)) { if (shown) Avatar(session, size = MonogramSize) }
}

@Composable
private fun Sender(session: String, onOpen: (String) -> Unit) {
    Text(
        stem(session),
        Modifier.padding(bottom = 2.dp).clickable { onOpen(session) },
        color = hueColor(hue(session)),
        style = MiuixTheme.textStyles.body2,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Meta(time: Long?, mark: ImageVector?, modifier: Modifier = Modifier) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (time != null) Text(clock(LocalContext.current, time), fontSize = 11.sp, color = gray)
        if (mark != null)
            Icon(
                mark,
                null,
                Modifier.padding(start = 3.dp).size(14.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
    }
}

@Composable
private fun Stamped(text: String, time: Long?, mark: ImageVector?) {
    val laid = remember { arrayOfNulls<TextLayoutResult>(1) }
    Layout(
        content = {
            Text(
                text,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
                onTextLayout = { laid[0] = it },
            )
            Meta(time, mark)
        }
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val body = measurables[0].measure(loose)
        val meta = measurables[1].measure(Constraints())
        val gap = 8.dp.roundToPx()
        val last =
            laid[0]?.takeIf { text.isNotEmpty() }?.let { it.getLineRight(it.lineCount - 1).toInt() }
        val inline = last != null && last + gap + meta.width <= constraints.maxWidth
        val width = max(body.width, if (inline) last + gap + meta.width else meta.width)
        val height = if (inline) max(body.height, meta.height) else body.height + meta.height
        layout(width, height) {
            body.place(0, 0)
            meta.place(width - meta.width, height - meta.height)
        }
    }
}

@Composable
internal fun Service(text: String, error: Boolean = false, icon: ImageVector? = null) {
    val colors = MiuixTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.padding(horizontal = 32.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (error) colors.errorContainer else colors.surfaceContainerHigh)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = if (error) colors.onErrorContainer else colors.onSurfaceVariantSummary
            if (icon != null) Icon(icon, null, Modifier.padding(end = 4.dp).size(13.dp), tint = ink)
            Text(text, style = MiuixTheme.textStyles.footnote1, color = ink)
        }
    }
}

@Composable
private fun WorkingView() {
    val colors = MiuixTheme.colorScheme
    val gray = colors.onSurfaceVariantSummary
    val shine = colors.onSurface
    val sweep by
        rememberInfiniteTransition()
            .animateFloat(-0.5f, 1.5f, infiniteRepeatable(tween(1600, easing = LinearEasing)))
    Text(
        stringResource(R.string.working),
        Modifier.padding(start = RowIndent + 4.dp)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val x = size.width * sweep
                drawRect(
                    Brush.horizontalGradient(
                        listOf(gray, shine, gray),
                        startX = x - size.width / 3,
                        endX = x + size.width / 3,
                    ),
                    blendMode = BlendMode.SrcIn,
                )
            },
        style = MiuixTheme.textStyles.body2.copy(fontStyle = FontStyle.Italic),
    )
}
