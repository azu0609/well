package dev.well.chat

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.baseName
import dev.well.clock
import dev.well.design.Avatar
import dev.well.design.BubbleShape
import dev.well.design.Markdown
import dev.well.design.Menu
import dev.well.design.Mono
import dev.well.design.Solar
import dev.well.design.TailWidth
import dev.well.design.hueColor
import dev.well.design.modal
import dev.well.duration
import dev.well.heading
import dev.well.hue
import dev.well.session.Attached
import dev.well.session.Call
import dev.well.session.Day
import dev.well.session.Item
import dev.well.session.Notice
import dev.well.session.Pending
import dev.well.session.Reply
import dev.well.session.Row
import dev.well.session.Said
import dev.well.session.Status
import dev.well.session.Thought
import dev.well.session.Work
import dev.well.session.Working
import dev.well.session.describe
import dev.well.session.kind
import dev.well.stem
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.theme.MiuixTheme

class Actions(
    val session: String,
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
        is Notice -> Service(row.text, error = row.error)
        is Day -> Service(heading(row.time))
        is Pending -> PendingView(row, tail, actions)
        Working -> WorkingView()
    }
}

@Composable
private fun SaidView(said: Said, tail: Boolean, actions: Actions) {
    val from = said.from
    val menu = buildList {
        if (said.text.isNotBlank())
            add(DropdownItem("Copy", onClick = { actions.onCopy(said.text) }))
        if (from == null) add(DropdownItem("Edit", onClick = { actions.onEdit(said) }))
        else add(DropdownItem("Open ${stem(from)}", onClick = { actions.onOpen(from) }))
    }
    Bubble(speaker = from, tail = tail, menu = menu) {
        if (from != null) Sender(from, actions.onOpen)
        said.attached.forEach { Brought(it) }
        Stamped(said.text, said.time, null)
    }
}

@Composable
private fun ReplyView(reply: Reply, tail: Boolean, actions: Actions) {
    val menu = buildList {
        add(DropdownItem("Copy", onClick = { actions.onCopy(reply.text) }))
        if (reply.end != null)
            add(DropdownItem("Branch from here", onClick = { actions.onBranch(reply) }))
    }
    Bubble(speaker = actions.session, tail = tail, menu = menu) {
        Markdown(reply.text)
        if (reply.time != null) Meta(reply.time, null, Modifier.align(Alignment.End))
    }
}

@Composable
private fun PendingView(pending: Pending, tail: Boolean, actions: Actions) {
    val entry = pending.entry
    entry.line?.let {
        val next = if (it.kind == "well.compact") "compact" else describe(it)
        return Service("Next: $next", icon = Solar.ClockCircleLinear)
    }
    val text = entry.text.orEmpty()
    val mine = entry.from == null
    val menu = buildList {
        add(DropdownItem("Copy", onClick = { actions.onCopy(text) }))
        if (mine) add(DropdownItem("Back to the composer", onClick = { actions.onRecall(pending) }))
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
    val shape = remember(mine, tail) { BubbleShape(mine, tail) }
    Row(
        Modifier.fillMaxWidth()
            .padding(start = if (mine) 48.dp else 0.dp, end = if (mine) 0.dp else 48.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (speaker != null) Monogram(speaker, shown = tail)
        Box {
            Column(
                Modifier.padding(
                        start = if (mine) 0.dp else TailWidth,
                        end = if (mine) TailWidth else 0.dp,
                    )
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

private val Indent = MonogramSize + TailWidth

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
private fun Brought(attached: Attached) {
    when (attached) {
        is Attached.Image -> Picture(attached)
        is Attached.Audio -> File(Solar.FileAudioBoldDuotone, baseName(attached.path), null)
        is Attached.Text ->
            File(
                Solar.FileTextBoldDuotone,
                baseName(attached.path),
                "${attached.lines} line${if (attached.lines == 1) "" else "s"}",
            )
    }
}

@Composable
private fun File(icon: ImageVector, name: String, detail: String?) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MiuixTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onPrimary)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                name,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (detail != null)
                Text(
                    detail,
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
        }
    }
}

private val Pictures = LruCache<String, ImageBitmap>(24)

@Composable
private fun Picture(image: Attached.Image) {
    val picture by
        produceState(Pictures[image.url], image.url) {
            if (value == null)
                value =
                    withContext(Dispatchers.Default) { decode(image.url) }
                        ?.also { Pictures.put(image.url, it) }
        }
    val bitmap = picture ?: return File(Solar.FileTextBoldDuotone, baseName(image.path), null)
    Image(
        bitmap,
        baseName(image.path),
        Modifier.padding(top = 2.dp, bottom = 6.dp)
            .fillMaxWidth()
            .aspectRatio((bitmap.width.toFloat() / bitmap.height).coerceIn(0.6f, 2f))
            .clip(RoundedCornerShape(12.dp)),
        contentScale = ContentScale.Crop,
    )
}

private fun decode(url: String): ImageBitmap? {
    val bytes =
        runCatching { Base64.decode(url.substringAfter("base64,"), Base64.DEFAULT) }.getOrNull()
            ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

@Composable
private fun Service(text: String, error: Boolean = false, icon: ImageVector? = null) {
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
        "Thinking…",
        Modifier.padding(start = Indent + 4.dp)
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

private fun headline(text: String): String =
    text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().trim('*', '#', ' ')

@Composable
private fun ThoughtView(thought: Thought, actions: Actions) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val open = actions.expanded[thought.key] == true
    val title = headline(thought.text)
    var cut by remember { mutableStateOf(false) }
    val more = cut || thought.text.trim().trim('*', '#', ' ') != title
    Column(
        Modifier.fillMaxWidth()
            .padding(start = Indent + 4.dp, end = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = more) { actions.toggle(thought.key) }
    ) {
        if (open) {
            Markdown(thought.text, color = gray, small = true)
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
private fun CallView(call: Call, actions: Actions) {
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
            .padding(start = Indent, end = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .clickable(enabled = open || cut || output.isNotEmpty()) { actions.toggle(call.key) }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row {
            Row(
                Modifier.weight(1f).padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
                            "Done",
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
    }
}

@Composable
private fun WorkView(work: Work, actions: Actions) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val open = actions.expanded[work.key] == true
    val calls =
        work.steps
            .filterIsInstance<Call>()
            .filter { it.name.isNotEmpty() }
            .groupingBy { it.name }
            .eachCount()
    val ran =
        calls.entries.joinToString(", ") { (name, count) ->
            if (count == 1) name else "$name ×$count"
        }
    val summary =
        listOfNotNull(
                work.seconds?.let { "Worked for ${duration(it)}" } ?: "Worked",
                ran.takeIf { it.isNotEmpty() },
            )
            .joinToString(" · ")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = Indent)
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
        is Notice -> Service(step.text, error = step.error)
        is Said -> Unit
    }
}
