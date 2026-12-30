package computer.bake.well.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.Markdown
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.model.DefaultMarkdownColors
import com.mikepenz.markdown.model.DefaultMarkdownTypography
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.StreamingMarkdownState
import com.mikepenz.markdown.model.markdownAlertColors
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.parseMarkdown
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun Markdown(
    text: String,
    image: suspend (String) -> ImageBitmap?,
    modifier: Modifier = Modifier,
    color: Color = MiuixTheme.colorScheme.onSurface,
    small: Boolean = false,
    live: Boolean = false,
) {
    val styles = MiuixTheme.textStyles
    val body =
        (if (small) styles.body2 else styles.body1).copy(
            color = color,
            lineHeight = if (small) 20.sp else 24.sp,
        )
    val heading = { size: TextUnit ->
        body.copy(fontSize = size, lineHeight = size * 1.35f, fontWeight = FontWeight.Medium)
    }
    val code = body.copy(fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp)
    val surface = MiuixTheme.colorScheme.onSurface
    val colors =
        DefaultMarkdownColors(
            text = color,
            codeBackground = surface.copy(alpha = 0.05f),
            inlineCodeBackground = surface.copy(alpha = 0.07f),
            dividerColor = MiuixTheme.colorScheme.dividerLine,
            tableBackground = surface.copy(alpha = 0.02f),
            alert = markdownAlertColors(MiuixTheme.colorScheme.surface.luminance() < 0.5f),
            highlightText = MiuixTheme.colorScheme.onTertiaryContainer,
            highlightBackground = MiuixTheme.colorScheme.tertiaryContainer,
        )
    val typography =
        DefaultMarkdownTypography(
            h1 = heading(if (small) 18.sp else 22.sp),
            h2 = heading(if (small) 17.sp else 20.sp),
            h3 = heading(if (small) 16.sp else 18.sp),
            h4 = heading(if (small) 15.sp else 17.sp),
            h5 = heading(if (small) 14.sp else 16.sp),
            h6 = heading(if (small) 14.sp else 16.sp),
            text = body,
            code = code,
            inlineCode = body.copy(fontFamily = Mono, fontSize = TextUnit.Unspecified),
            quote = body.plus(SpanStyle(fontStyle = FontStyle.Italic)),
            paragraph = body,
            ordered = body,
            bullet = body,
            list = body,
            textLink = TextLinkStyles(SpanStyle(color = MiuixTheme.colorScheme.primary)),
            table = body,
        )
    val images = remember(image) { MarkdownImages(image) }
    val components =
        remember(images) {
            markdownComponents(
                table = { WrappingTable(it) },
                inlineImage = { images.Inline(it.content) },
            )
        }
    val padding = markdownPadding(block = 4.dp)
    val animations = markdownAnimations(animateTextSize = { this })
    if (live) {
        Markdown(
            streamingMarkdownState = rememberStream(text),
            colors = colors,
            typography = typography,
            components = components,
            imageTransformer = images,
            modifier = modifier.fillMaxWidth(),
            padding = padding,
            animations = animations,
        )
    } else {
        Markdown(
            state = remember(text) { parseMarkdown(text) },
            colors = colors,
            typography = typography,
            components = components,
            imageTransformer = images,
            modifier = modifier.fillMaxWidth(),
            padding = padding,
            animations = animations,
        )
    }
}

private class MarkdownImages(private val load: suspend (String) -> ImageBitmap?) :
    ImageTransformer {
    private val pictures = mutableStateMapOf<String, ImageData?>()

    @Composable
    override fun transform(link: String): ImageData? {
        LaunchedEffect(this, link) {
            if (link !in pictures) {
                pictures[link] =
                    load(link)?.let { ImageData(BitmapPainter(it), contentDescription = link) }
            }
        }
        return pictures[link]
    }

    @Composable
    fun Inline(link: String) {
        val image = pictures[link]
        if (image == null) Text(link) else Image(image.painter, link, Modifier.fillMaxSize())
    }
}

@Composable
private fun rememberStream(text: String): StreamingMarkdownState {
    var revision by remember { mutableIntStateOf(0) }
    val stream = key(revision) { rememberStreamingMarkdownState() }
    LaunchedEffect(stream, text) {
        if (text.startsWith(stream.content)) stream.append(text.substring(stream.content.length))
        else revision++
    }
    return stream
}

@Composable
private fun WrappingTable(model: MarkdownComponentModel) =
    MarkdownTable(
        content = model.content,
        node = model.node,
        style = model.typography.table,
        headerBlock = { content, header, width, style ->
            MarkdownTableHeader(content, header, width, style, maxLines = Int.MAX_VALUE)
        },
        rowBlock = { content, row, width, style ->
            MarkdownTableRow(content, row, width, style, maxLines = Int.MAX_VALUE)
        },
    )
