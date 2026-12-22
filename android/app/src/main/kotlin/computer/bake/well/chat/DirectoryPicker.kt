package computer.bake.well.chat

import android.annotation.SuppressLint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Mono
import computer.bake.well.design.Sheet
import computer.bake.well.design.SheetTitle
import computer.bake.well.design.Solar
import computer.bake.well.design.glassCardItems
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import computer.bake.well.net.WellException
import computer.bake.well.text.baseName
import computer.bake.well.text.parentOf
import computer.bake.well.text.tilde
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun DirectoryPicker(
    show: Boolean,
    well: Well,
    host: Host,
    start: String,
    opener: FocusRequester,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var closed by remember { mutableIntStateOf(0) }
    val reachable = host.error == null
    @SuppressLint("MutableCollectionMutableState") // Already snapshot-backed; swapped whole.
    var stack by remember(closed, start) { mutableStateOf(down(start)) }
    val at = (stack.last() as Dir).path
    val listed = remember(closed, host) { mutableStateMapOf<String, List<String>>() }
    LaunchedEffect(show, at, listed) {
        if (!show) return@LaunchedEffect
        for (dir in listOfNotNull(at, up(at))) {
            if (dir in listed) continue
            listed[dir] =
                try {
                    host.server.mentions("/", dir).map(::unquoted)
                } catch (e: WellException) {
                    if (dir == at) well.toast(e.phrase)
                    emptyList()
                }
        }
    }
    var typed by remember(closed) { mutableStateOf<TextFieldState?>(null) }
    val typing = remember { FocusRequester() }
    val offered = rememberOffered(host, typed, at)
    fun use(dir: String) = well.launch {
        if (!reachable) return@launch
        val picked = dir.trimEnd('/').ifEmpty { "/" }
        host.server.mentions(picked, "./")
        onPick(picked)
        onDismiss()
    }
    fun go(dir: String) = well.launch {
        if (!reachable) return@launch
        val into = dir.trimEnd('/') + "/"
        host.server.mentions(into, "./")
        stack = down(into)
        typed = null
    }
    fun complete(field: TextFieldState): Boolean {
        val path = rooted(field.text.toString(), at)
        val common = offered?.reduceOrNull(String::commonPrefixWith) ?: return false
        if (common.length <= path.length || !common.startsWith(path)) return false
        field.setTextAndPlaceCursorAtEnd(common)
        return true
    }
    Sheet(
        show,
        title = {
            val field = typed
            if (field != null)
                PathField(field, typing, onTab = { complete(field) }) {
                    go(rooted(field.text.toString(), at))
                }
            else
                SheetTitle(
                    tilde(at.trimEnd('/').ifEmpty { "/" }),
                    Modifier.clickable { typed = TextFieldState(at) },
                )
        },
        opener,
        onDismiss,
        onBack =
            when {
                typed != null -> ({ typed = null })
                stack.size > 1 -> ({ stack.removeLastOrNull() })
                else -> null
            },
        bottomAction = {
            GlassDialogButton(
                onClick = { use(typed?.let { rooted(it.text.toString(), at) } ?: at) },
                Modifier.fillMaxWidth(),
                enabled = reachable,
                role = GlassDialogButtonRole.Primary,
            ) {
                Text(stringResource(R.string.use), style = MiuixTheme.textStyles.button)
            }
        },
        onDismissFinished = { closed++ },
        modifier =
            Modifier.onPreviewKeyEvent { event ->
                    (typed != null && event.key == Key.Escape).also { escape ->
                        if (escape && event.type == KeyEventType.KeyDown) typed = null
                    }
                }
                .onKeyEvent { event ->
                    val char = event.typed ?: return@onKeyEvent false
                    val field = typed
                    if (field == null)
                        typed =
                            TextFieldState(if (char == '/' || char == '~') "$char" else at + char)
                    else {
                        field.edit {
                            append(char)
                            placeCursorAtEnd()
                        }
                        typing.requestFocus()
                    }
                    true
                },
    ) { viewport ->
        if (typed != null) ListPage(viewport, spacing = 0.dp) { entries(offered, reachable, ::go) }
        // Fresh key per stack: miuix-nav clears the window's focus when the stack top changes.
        else
            key(stack) {
                Pages(stack, viewport) {
                    entry<Dir> { dir ->
                        ListPage(active = dir == stack.last(), spacing = 0.dp) {
                            entries(listed[dir.path], reachable) { stack.add(Dir(it)) }
                        }
                    }
                }
            }
    }
}

@Composable
private fun PathField(
    field: TextFieldState,
    focus: FocusRequester,
    onTab: () -> Boolean,
    onGo: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    LaunchedEffect(field) { focus.requestFocus() }
    BasicTextField(
        state = field,
        modifier =
            Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {
                it.key == Key.Tab &&
                    !it.isShiftPressed &&
                    it.type == KeyEventType.KeyDown &&
                    onTab()
            },
        textStyle =
            MiuixTheme.textStyles.title4.copy(
                color = colors.onSurface,
                fontFamily = Mono,
                textAlign = TextAlign.Center,
            ),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                autoCorrectEnabled = false,
            ),
        onKeyboardAction = { onGo() },
        cursorBrush = SolidColor(colors.primary),
    )
}

@Composable
private fun rememberOffered(host: Host, typed: TextFieldState?, at: String): List<String>? {
    var offered by remember(typed) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(host, typed, at) {
        val field = typed ?: return@LaunchedEffect
        snapshotFlow { rooted(field.text.toString(), at) }
            .collectLatest { path ->
                delay(120)
                offered =
                    try {
                        host.server.mentions("/", path).map(::unquoted)
                    } catch (_: WellException) {
                        emptyList()
                    }
            }
    }
    return offered
}

private fun rooted(typed: String, at: String): String =
    when {
        typed == "~" -> "~/"
        typed.startsWith('/') || typed.startsWith("~/") -> typed
        else -> at + typed
    }

private val KeyEvent.typed: Char?
    get() =
        utf16CodePoint
            .takeIf {
                type == KeyEventType.KeyDown &&
                    !isCtrlPressed &&
                    !isAltPressed &&
                    !isMetaPressed &&
                    it != 0 &&
                    !Character.isISOControl(it)
            }
            ?.toChar()

private fun down(dir: String) =
    navBackStackOf(
        *generateSequence(dir.trimEnd('/') + "/", ::up)
            .toList()
            .asReversed()
            .map(::Dir)
            .toTypedArray()
    )

private data class Dir(val path: String) : NavKey

private fun LazyListScope.entries(
    inside: List<String>?,
    enabled: Boolean = true,
    onOpen: (String) -> Unit,
) {
    when {
        inside == null ->
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
                    InfiniteProgressIndicator()
                }
            }
        inside.isEmpty() ->
            item {
                Text(
                    stringResource(R.string.empty_directory),
                    Modifier.padding(horizontal = 12.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        else ->
            glassCardItems(inside, key = { it }) { path ->
                if (path.endsWith('/')) {
                    ArrowPreference(
                        title = baseName(path),
                        startAction = { EntryIcon(Solar.Folder2BoldDuotone) },
                        onClick = { onOpen(path) },
                        enabled = enabled,
                    )
                } else {
                    BasicComponent(
                        title = baseName(path),
                        startAction = { EntryIcon(Solar.FileTextBoldDuotone) },
                    )
                }
            }
    }
}

@Composable
private fun EntryIcon(icon: ImageVector) {
    Icon(icon, null, Modifier.size(24.dp), tint = MiuixTheme.colorScheme.primary)
}

private fun up(dir: String): String? =
    dir.takeUnless { it == "/" || it == "~/" }?.let { parentOf(it).trimEnd('/') + "/" }

private fun unquoted(offer: String): String {
    if (!offer.startsWith('"')) return offer
    val path = StringBuilder()
    val chars = offer.drop(1).iterator()
    while (chars.hasNext()) {
        when (val c = chars.next()) {
            '"' -> break
            '\\' -> if (chars.hasNext()) path.append(chars.next())
            else -> path.append(c)
        }
    }
    return path.toString()
}
