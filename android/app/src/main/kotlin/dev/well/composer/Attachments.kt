package dev.well.composer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.baseName
import dev.well.design.Mono
import dev.well.design.Solar
import dev.well.net.Brought
import dev.well.net.WellException
import dev.well.session.Destination
import dev.well.session.mentioned
import dev.well.session.words
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

val TileSize = 60.dp

// A file the message brings, with every mention of it, and a picture of it if one was uploaded.
class Tile(
    val brought: Brought,
    val preview: ImageBitmap?,
    val ranges: List<TextRange>,
    val color: Color,
)

// Mentions are only tiled, and colored, once they bring something, and not while still typed.
fun tiles(
    text: String,
    selection: TextRange,
    brought: Map<String, Brought>,
    previews: Map<String, ImageBitmap>,
): List<Tile> {
    val gathered = LinkedHashMap<String, Pair<Brought, MutableList<TextRange>>>()
    for (word in words(text)) {
        val found = mentioned(text.substring(word))?.let(brought::get) ?: continue
        val end = word.last + 1
        val typing =
            selection.collapsed &&
                selection.start == end &&
                (end == text.length || !text[end].isWhitespace())
        if (typing) continue
        gathered.getOrPut(found.file) { found to mutableListOf() }.second +=
            TextRange(word.first, end)
    }
    var pictures = 0
    var texts = 0
    return gathered.values.map { (found, ranges) ->
        val color =
            when (found.kind) {
                Brought.Kind.Text -> hue(200f, 100f, texts++)
                else -> hue(80f, 90f, pictures++)
            }
        Tile(found, previews[found.path] ?: previews[found.file], ranges, color)
    }
}

// Each kind keeps to its own stretch of hues, and every next one lands as far from the rest as it
// can.
private fun hue(from: Float, span: Float, index: Int): Color {
    var n = index
    var step = 0.5f
    var at = 0f
    while (n > 0) {
        if (n and 1 == 1) at += step
        n = n shr 1
        step /= 2
    }
    return Color.hsv(from + span * at, 0.62f, 0.78f)
}

// Worked out from the text as it is drawn, which can be ahead of what was last composed.
fun coloring(brought: Map<String, Brought>, previews: Map<String, ImageBitmap>) =
    OutputTransformation {
        tiles(asCharSequence().toString(), selection, brought, previews).forEach { tile ->
            tile.ranges.forEach { addStyle(SpanStyle(color = tile.color), it.start, it.end) }
        }
    }

@Composable
fun AttachmentStrip(state: ComposerState, text: String, tiles: List<Tile>) {
    val cursor = state.field.selection
    Column {
        Row(
            Modifier.horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tiles.forEach { tile ->
                AttachmentTile(
                    tile,
                    active =
                        cursor.collapsed && tile.ranges.any { cursor.start in it.start..it.end },
                    onClick = {
                        if (state.field.text.toString() != text) return@AttachmentTile
                        state.field.edit { selection = TextRange(tile.ranges.first().start) }
                        state.focusRequested = true
                    },
                    onRemove = {
                        if (state.field.text.toString() != text) return@AttachmentTile
                        state.field.edit {
                            tile.ranges
                                .sortedByDescending { it.start }
                                .forEach { range ->
                                    val now = asCharSequence()
                                    var start = range.start
                                    var end = range.end
                                    if (end < now.length && now[end] == ' ') end++
                                    else if (start > 0 && now[start - 1] == ' ') start--
                                    replace(start, end, "")
                                }
                        }
                    },
                )
            }
        }
        HorizontalDivider(
            Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp),
            thickness = 1.dp,
        )
    }
}

@Composable
private fun AttachmentTile(tile: Tile, active: Boolean, onClick: () -> Unit, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val name = baseName(tile.brought.file)
    Box {
        Box(
            Modifier.padding(top = 9.dp, end = 9.dp)
                .size(TileSize)
                .clip(shape)
                .background(tile.color.copy(alpha = 0.12f))
                .border(if (active) 3.dp else 2.dp, tile.color, shape)
                .clickable(onClick = onClick)
        ) {
            val preview = tile.preview
            val kind = tile.brought.kind
            when {
                preview != null ->
                    Image(preview, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                kind == Brought.Kind.Text ->
                    Column(Modifier.padding(horizontal = 7.dp, vertical = 6.dp)) {
                        Text(
                            name.substringAfterLast('.', "txt").uppercase(),
                            color = tile.color,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            tile.brought.head,
                            fontFamily = Mono,
                            fontSize = 5.sp,
                            lineHeight = 6.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    }
                else ->
                    Icon(
                        if (kind == Brought.Kind.Image) Solar.AlbumBoldDuotone
                        else Solar.FileAudioBoldDuotone,
                        name,
                        Modifier.align(Alignment.Center).size(26.dp),
                        tint = tile.color,
                    )
            }
        }
        // A ring of the composer's own color cuts the badge out of whatever the tile shows.
        Box(
            Modifier.align(Alignment.TopEnd)
                .size(26.dp)
                .clip(CircleShape)
                .clickable(onClick = onRemove)
                .semantics { contentDescription = "Remove" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(22.dp)
                    .background(MiuixTheme.colorScheme.surfaceContainer, CircleShape)
                    .padding(2.dp)
                    .background(tile.color, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val ink =
                    lerp(
                        tile.color,
                        if (tile.color.luminance() > 0.179f) Color.Black else Color.White,
                        0.8f,
                    )
                Canvas(Modifier.size(7.dp)) {
                    val stroke = 1.75.dp.toPx()
                    drawLine(
                        ink,
                        Offset.Zero,
                        Offset(size.width, size.height),
                        stroke,
                        StrokeCap.Round,
                    )
                    drawLine(
                        ink,
                        Offset(size.width, 0f),
                        Offset(0f, size.height),
                        stroke,
                        StrokeCap.Round,
                    )
                }
            }
        }
    }
}

// The host decides what a mention brings, so each edit asks it again, keeping what it last said
// meanwhile.
@Composable
fun rememberBrought(state: ComposerState, destination: Destination): Map<String, Brought> {
    val (host, dir, session) = Triple(destination.host, destination.dir, destination.session)
    var brought by remember(host, dir, session) { mutableStateOf(emptyMap<String, Brought>()) }
    LaunchedEffect(state, host, dir, session) {
        snapshotFlow { state.field.text.toString() }
            .collectLatest { text ->
                if ('@' !in text) {
                    brought = emptyMap()
                    return@collectLatest
                }
                delay(150)
                try {
                    brought = host.server.brought(dir, session, text).associateBy { it.path }
                } catch (_: WellException) {}
            }
    }
    return brought
}
