package computer.bake.well.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.supervisorScope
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
    val list = rememberLazyListState()
    LaunchedEffect(items, chosen) {
        val index = chosen ?: 0
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.find { it.index == index }
        if (item == null || item.offset < 0) list.scrollToItem(index)
        else {
            val overflow = item.offset + item.size - info.viewportEndOffset
            if (overflow > 0) list.scrollBy(overflow.toFloat())
        }
    }
    Card(cornerRadius = 20.dp, modifier = modifier) {
        LazyColumn(
            Modifier.heightIn(max = 236.dp),
            state = list,
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            itemsIndexed(items) { index, item ->
                Row(
                    Modifier.fillMaxWidth()
                        .then(
                            if (index == chosen)
                                Modifier.background(MiuixTheme.colorScheme.surfaceContainerHighest)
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
    val session = destination.session
    val offers =
        remember(state, destination, host, host.address, dir, session) { Offers(state, submit) }
    LaunchedEffect(offers) {
        supervisorScope {
            val server = host.server
            var told = false
            var before: String? = null
            var candidates: Deferred<String>? = null

            suspend fun suggest(text: String, selection: TextRange): Menu? {
                val end = selection.start
                val prefix = if (selection.collapsed) text.take(end) else ""
                val range = typing(prefix, prefix.length)
                val word = if (range == null && isCommand(prefix)) commandWord(prefix) else null
                if (word?.prefix != before) {
                    candidates?.cancel()
                    candidates = null
                    before = word?.prefix
                }
                if (word != null) {
                    val request =
                        candidates ?: async { server.candidates(dir, session, word.prefix) }
                    candidates = request
                    val items = word.suggestions(request.await())
                    return Menu(text, word.before.length, end, items)
                }
                if (range != null) {
                    delay(120)
                    val files = server.mentions(dir, prefix.substring(range.first + 1))
                    return Menu(text, range.first, end, files.take(50).map(::file))
                }
                told = false
                return null
            }

            snapshotFlow { state.field.text.toString() to state.field.selection }
                .collectLatest { (text, selection) ->
                    val menu =
                        try {
                            suggest(text, selection)
                        } catch (e: WellException) {
                            candidates = null
                            if (!told) well.toast(e.phrase)
                            told = true
                            null
                        }
                    offers.show(menu?.takeIf { it.items.isNotEmpty() })
                }
        }
    }
    return offers
}
