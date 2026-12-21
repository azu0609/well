package dev.well.composer

import android.view.KeyCharacterMap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import dev.well.Well
import dev.well.baseName
import dev.well.design.Fleeting
import dev.well.design.Glyphs
import dev.well.design.Mono
import dev.well.design.Sheet
import dev.well.design.Solar
import dev.well.design.ifEnabled
import dev.well.net.Brought
import dev.well.net.WellException
import dev.well.session.Destination
import dev.well.session.typing
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun Composer(
    state: ComposerState,
    well: Well,
    destination: Destination,
    backdrop: Backdrop?,
    onStop: () -> Unit,
    stopping: Boolean,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(state, destination) { state.compose(destination) }
    Sheet(state.output != null, "Command output", null, { state.output = null }) {
        Text(state.output.orEmpty(), fontFamily = Mono)
    }
    val submit =
        remember(state, destination) {
            { if (destination.host.error == null) state.submit(destination) }
        }
    val offers = rememberOffers(state, well, destination, submit)
    val brought = rememberBrought(state, destination)
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    Column(modifier.padding(horizontal = 12.dp)) {
        offers.shown?.let { found ->
            Suggestions(
                found,
                offers.chosen.takeIf { keyboard },
                Modifier.above(8.dp),
                onPick = offers::take,
            )
        }
        GlassFloatingToolbar(
            modifier = Modifier.fillMaxWidth(),
            backdrop = backdrop,
            shape = remember { GlassShape(Bar / 2, smoothing = 0f) },
            outSidePadding = PaddingValues(0.dp),
        ) {
            Prompt(state, well, destination, brought, offers, stopping, onStop, submit)
        }
    }
}

@Composable
private fun rememberRequestedFocus(state: ComposerState): FocusRequester {
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.focusRequested) {
        if (state.focusRequested) {
            focus.requestFocus()
            state.focusRequested = false
        }
    }
    return focus
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Prompt(
    state: ComposerState,
    well: Well,
    destination: Destination,
    brought: Map<String, Brought>,
    offers: Offers,
    stopping: Boolean,
    onStop: () -> Unit,
    onSubmit: () -> Unit,
) {
    val focus = rememberRequestedFocus(state)
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val ime = WindowInsets.isImeVisible
    LaunchedEffect(ime) { if (!ime && focused) focusManager.clearFocus() }
    val text = state.field.text.toString()
    val selection = state.field.selection
    val empty = text.isBlank() && state.uploading == 0
    val busy = state.busy || state.transcribing || state.uploading > 0
    val open = focused || text.isNotEmpty() || state.uploading > 0
    val progress = animateFloatAsState(if (open) 1f else 0f, spring(0.85f, 500f))
    val previews = state.previews.toMap()
    val tiles =
        remember(text, selection, brought, previews) { tiles(text, selection, brought, previews) }
    Column(Modifier.fillMaxWidth()) {
        if (tiles.isNotEmpty()) AttachmentStrip(state, text, tiles)
        Unfolding(
            progress = { progress.value },
            leading = {
                Row {
                    AttachButton(state, well, destination.host)
                    ModelButton(destination)
                }
            },
            field = {
                Input(
                    state.field,
                    placeholder =
                        when {
                            state.transcribing -> "Transcribing…"
                            destination.running -> "Steer…"
                            else -> "Awaiting a human…"
                        },
                    modifier =
                        Modifier.focusRequester(focus)
                            .onFocusChanged { focused = it.isFocused }
                            .then(offers.keys)
                            .keys(focusManager) { if (!busy) onSubmit() },
                    outputTransformation =
                        remember(brought, previews) { coloring(brought, previews) },
                )
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Fleeting(open) {
                        Box(
                            Modifier.size(36.dp).holdToDictate(state, onSubmit),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Solar.WiFiHighLineDuotone,
                                "Hold to dictate",
                                Modifier.size(24.dp).graphicsLayer { rotationZ = 90f },
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                    Fleeting(open || destination.running) {
                        Row {
                            Spacer(Modifier.width(4.dp))
                            if (destination.running && empty) {
                                RoundAction(
                                    "Stop",
                                    enabled = true,
                                    busy = stopping,
                                    onClick = onStop,
                                ) {
                                    Icon(Glyphs.Stop, null, Modifier.size(20.dp), tint = it)
                                }
                            } else {
                                RoundAction(
                                    "Send",
                                    enabled = !empty && destination.host.error == null,
                                    busy = busy,
                                    onClick = onSubmit,
                                ) {
                                    Icon(Glyphs.Send, null, Modifier.size(20.dp), tint = it)
                                }
                            }
                        }
                    }
                }
            },
            hold = {
                if (!open) Box(Modifier.holdToDictate(state, onSubmit) { focus.requestFocus() })
            },
        )
    }
}

// Physical Enter sends and Shift+Enter breaks the line; on-screen Enter breaks the line; Tab moves
// focus out; arrow keys stay in the field.
private fun Modifier.keys(focus: FocusManager, onSend: () -> Unit) =
    onPreviewKeyEvent { event ->
            val down = event.type == KeyEventType.KeyDown
            when {
                event.key == Key.Tab -> {
                    if (down)
                        focus.moveFocus(
                            if (event.isShiftPressed) FocusDirection.Previous
                            else FocusDirection.Next
                        )
                    true
                }
                event.key in Enters && !event.isShiftPressed && !event.isVirtual -> {
                    if (down) onSend()
                    true
                }
                else -> false
            }
        }
        .onKeyEvent { it.key in Arrows }

private val Enters = setOf(Key.Enter, Key.NumPadEnter)
private val Arrows =
    setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

private val KeyEvent.isVirtual
    get() = nativeKeyEvent.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD

private val Bar = 56.dp
private val Edge = 8.dp
private val Inset = 18.dp
private val Top = 16.dp
private val Tools = 52.dp

@Composable
private fun Unfolding(
    progress: () -> Float,
    leading: @Composable () -> Unit,
    field: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    hold: @Composable () -> Unit,
) {
    Layout(listOf(leading, field, trailing, hold)) { (lead, input, trail, held), constraints ->
        val p = progress().coerceIn(0f, 1f)
        val width = constraints.maxWidth
        val edge = Edge.roundToPx()
        val inset = Inset.roundToPx()
        val start = lead.single().measure(Constraints())
        val end = trail.single().measure(Constraints())
        val from = edge + start.width
        val to = width - edge - end.width
        val bar = Bar.roundToPx()
        val field = input.single()
        val span = (to - from - 2 * edge).coerceAtLeast(0)
        val folded = min(field.maxIntrinsicWidth(bar), span)
        val centered =
            ((width - folded) / 2).coerceIn(from + edge, maxOf(from + edge, to - edge - folded))
        val left = lerp(centered, inset, p)
        val textWidth = lerp(folded, (width - 2 * inset).coerceAtLeast(0), p)
        val text = field.measure(Constraints.fixedWidth(textWidth))
        val top = lerp((bar - text.height) / 2, Top.roundToPx(), p)
        val bottom = top + text.height + Tools.roundToPx()
        val middle = lerp(bar / 2, bottom - Tools.roundToPx() / 2, p)
        val covers = held.map { it.measure(Constraints.fixed((to - from).coerceAtLeast(0), bar)) }
        layout(width, lerp(bar, bottom, p)) {
            text.place(left, top)
            start.place(edge, middle - start.height / 2)
            end.place(to, middle - end.height / 2)
            covers.forEach { it.place(from, 0) }
        }
    }
}

@Composable
private fun Input(
    field: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    outputTransformation: OutputTransformation? = null,
) {
    val style = MiuixTheme.textStyles.body1
    BasicTextField(
        state = field,
        modifier = modifier,
        textStyle = style.copy(color = MiuixTheme.colorScheme.onSurface),
        lineLimits = TextFieldLineLimits.MultiLine(1, 6),
        cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
        outputTransformation = outputTransformation,
        decorator = { inner ->
            Box {
                if (field.text.isEmpty()) {
                    Text(
                        placeholder,
                        style = style,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                }
                inner()
            }
        },
    )
}

@Composable
internal fun ToolButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, minWidth = 36.dp, minHeight = 36.dp) {
        Icon(
            icon,
            contentDescription,
            modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.ifEnabled(enabled),
        )
    }
}

@Composable
private fun RoundAction(
    contentDescription: String,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    glyph: @Composable (Color) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled && !busy,
        backgroundColor = if (enabled) colors.primary else colors.disabledPrimaryButton,
        minWidth = 36.dp,
        minHeight = 36.dp,
        modifier = Modifier.semantics { this.contentDescription = contentDescription },
    ) {
        if (busy) InfiniteProgressIndicator(color = colors.onPrimary, size = 18.dp)
        else glyph(if (enabled) colors.onPrimary else colors.surface)
    }
}

private class Suggestion(
    val title: String,
    val detail: String?,
    val replacement: String,
    val icon: ImageVector? = null,
)

@Composable
private fun Suggestions(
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

private class Menu(val text: String, val start: Int, val end: Int, val items: List<Suggestion>)

@Stable
private class Offers(private val state: ComposerState, private val submit: () -> Unit) {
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
private fun rememberOffers(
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

internal fun Modifier.above(gap: Dp) = layout { measurable, constraints ->
    val placeable =
        measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height - gap.roundToPx()) }
}
