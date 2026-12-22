package computer.bake.well.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.design.Mono
import computer.bake.well.design.Solar
import computer.bake.well.model.Destination
import computer.bake.well.model.Well
import computer.bake.well.model.typing
import computer.bake.well.net.WellException
import computer.bake.well.text.baseName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class Suggestion(
    val title: String,
    val detail: String?,
    val replacement: String,
    val icon: ImageVector? = null,
)

@Composable
internal fun Suggestions(
    items: List<Suggestion>,
    chosen: Int?,
    modifier: Modifier = Modifier,
    onPick: (Int) -> Unit,
) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(chosen) { if (chosen != null) view.bringIntoView() }
    Card(cornerRadius = 20.dp, modifier = modifier) {
        Column(
            Modifier.heightIn(max = 236.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp)
        ) {
            items.forEachIndexed { index, item ->
                Row(
                    Modifier.fillMaxWidth()
                        .then(
                            if (index == chosen)
                                Modifier.bringIntoViewRequester(view)
                                    .background(MiuixTheme.colorScheme.surfaceContainerHighest)
                            else Modifier
                        )
                        .clickable { onPick(index) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item.icon?.let { icon ->
                        Icon(
                            icon,
                            null,
                            Modifier.padding(end = 10.dp).size(22.dp),
                            tint = MiuixTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        item.title,
                        style = MiuixTheme.textStyles.body1,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    item.detail?.let { detail ->
                        Text(
                            detail,
                            Modifier.padding(start = 8.dp).weight(1f, fill = false),
                            fontFamily = Mono,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.StartEllipsis,
                        )
                    }
                }
            }
        }
    }
}

internal class Menu(val text: String, val start: Int, val end: Int, val items: List<Suggestion>)

@Stable
internal class Offers(private val state: ComposerState, private val submit: () -> Unit) {
    private var menu by mutableStateOf<Menu?>(null)
    private var picked by mutableStateOf<String?>(null)

    val shown: List<Suggestion>?
        get() =
            menu
                ?.takeIf {
                    state.field.text.toString() == it.text &&
                        state.field.selection == TextRange(it.end)
                }
                ?.items

    val chosen: Int
        get() = shown?.indexOfFirst { it.replacement == picked }?.coerceAtLeast(0) ?: 0

    fun show(found: Menu?) {
        if (found == null || menu?.start != found.start) picked = null
        menu = found
    }

    fun take(index: Int) {
        val found = menu ?: return
        val replacement = shown?.getOrNull(index)?.replacement ?: return
        state.field.edit {
            replace(found.start, found.end, replacement)
            selection = TextRange(found.start + replacement.length)
        }
        show(null)
    }

    val keys = Modifier.onPreviewKeyEvent { event ->
        val offers = shown
        if (offers == null || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp,
            Key.DirectionDown -> {
                val next = (chosen + if (event.key == Key.DirectionUp) -1 else 1).mod(offers.size)
                picked = offers[next].replacement.takeIf { next > 0 }
            }
            Key.Tab -> take(chosen)
            in Enters if !event.isShiftPressed && !event.isVirtual -> {
                take(chosen)
                if (isCommand(state.field.text.toString()) && state.uploading == 0) submit()
            }
            Key.Escape -> show(null)
            else -> return@onPreviewKeyEvent false
        }
        true
    }
}

private fun file(offer: String): Suggestion {
    val directory = offer.endsWith('/')
    val path = offer.trim('"').removeSuffix("/")
    return Suggestion(
        baseName(path) + if (directory) "/" else "",
        path.substringBeforeLast('/', "").ifEmpty { null },
        "@$offer" + if (directory) "" else " ",
        if (directory) Solar.Folder2BoldDuotone else Solar.FileTextBoldDuotone,
    )
}

@Composable
internal fun rememberOffers(
    state: ComposerState,
    well: Well,
    destination: Destination,
    submit: () -> Unit,
): Offers {
    val host = destination.host
    val dir = destination.dir
    val offers = remember(state, destination, host, dir) { Offers(state, submit) }
    LaunchedEffect(offers) {
        var told = false
        snapshotFlow { state.field.text.toString() to state.field.selection }
            .collectLatest { (text, selection) ->
                val end = selection.start
                val prefix = text.take(end)
                val range = typing(text, end)
                if (!selection.collapsed || range == null && !isCommand(prefix)) {
                    told = false
                    return@collectLatest offers.show(null)
                }
                delay(120)
                val menu =
                    try {
                        if (range != null) {
                            val files = host.server.mentions(dir, prefix.substring(range.first + 1))
                            Menu(text, range.first, end, files.take(50).map(::file))
                        } else {
                            val result = host.server.complete(dir, destination.session, prefix)
                            if (!prefix.endsWith(result.typed))
                                return@collectLatest offers.show(null)
                            Menu(
                                text,
                                end - result.typed.length,
                                end,
                                result.offers.map {
                                    Suggestion(
                                        it.label,
                                        it.desc.ifEmpty { null },
                                        it.text,
                                        Solar.FileTerminalBoldDuotone,
                                    )
                                },
                            )
                        }
                    } catch (e: WellException) {
                        if (!told) well.toast(e.message)
                        told = true
                        null
                    }
                offers.show(menu?.takeIf { it.items.isNotEmpty() })
            }
    }
    return offers
}
