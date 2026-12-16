package dev.well.composer

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.Host
import dev.well.Well
import dev.well.baseName
import dev.well.design.Glyphs
import dev.well.design.Mono
import dev.well.design.Solar
import dev.well.net.Brought
import dev.well.net.WellException
import dev.well.session.Destination
import dev.well.session.typing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.theme.MiuixTheme

// `send` delivers a message to `destination`; it fails with a WellException to put it back.
@Composable
fun Composer(
    state: ComposerState,
    well: Well,
    destination: Destination,
    backdrop: Backdrop?,
    send: suspend (String) -> Unit,
    onStop: () -> Unit,
    stopping: Boolean,
    modifier: Modifier = Modifier,
) {
    val currentSend by rememberUpdatedState(send)
    val submit: (String) -> Unit =
        remember(state) { { text -> state.submit(text.trim()) { currentSend(it) } } }
    val mention = rememberMention(state, well, destination.host, destination.dir)
    val brought = rememberBrought(state, destination)
    Column(modifier.padding(horizontal = 12.dp)) {
        mention?.let { found ->
            Suggestions(
                found.offers.take(50).map { offer ->
                    val directory = offer.endsWith('/')
                    val path = offer.trim('"').removeSuffix("/")
                    Suggestion(
                        if (directory) Solar.Folder2BoldDuotone else Solar.FileTextBoldDuotone,
                        baseName(path) + if (directory) "/" else "",
                        path.substringBeforeLast('/', "").ifEmpty { null },
                    )
                },
                Modifier.above(8.dp),
            ) { index ->
                if (state.field.text.toString() != found.text) return@Suggestions
                val offer = found.offers[index]
                val replacement = "@$offer" + if (offer.endsWith('/')) "" else " "
                state.field.edit {
                    replace(found.range.first, found.range.last + 1, replacement)
                    selection = TextRange(found.range.first + replacement.length)
                }
            }
        }
        GlassFloatingToolbar(
            modifier = Modifier.fillMaxWidth(),
            backdrop = backdrop,
            cornerRadius = 24.dp,
            outSidePadding = PaddingValues(0.dp),
        ) {
            // Inside, as it clips to its bounds, which would cut the toolbar's shadow square.
            Box(Modifier.fillMaxWidth().animateContentSize(alignment = Alignment.BottomCenter)) {
                if (!state.keyboard && state.field.text.isEmpty() && state.uploading == 0) {
                    DictationBar(state, well, destination, submit)
                } else {
                    PromptInput(state, well, destination, brought, stopping, onStop) {
                        submit(state.field.text.toString())
                    }
                }
            }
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

@Composable
private fun PromptInput(
    state: ComposerState,
    well: Well,
    destination: Destination,
    brought: Map<String, Brought>,
    stopping: Boolean,
    onStop: () -> Unit,
    onSubmit: () -> Unit,
) {
    val focus = rememberRequestedFocus(state)
    val text = state.field.text.toString()
    val selection = state.field.selection
    val empty = text.isBlank() && state.uploading == 0
    val previews = state.previews.toMap()
    val tiles =
        remember(text, selection, brought, previews) { tiles(text, selection, brought, previews) }
    Column(Modifier.fillMaxWidth()) {
        if (tiles.isNotEmpty()) AttachmentStrip(state, text, tiles)
        Input(
            state.field,
            placeholder = if (destination.running) "Steer…" else "Message",
            modifier = Modifier.focusRequester(focus),
            outputTransformation = remember(brought, previews) { coloring(brought, previews) },
        )
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AttachButton(state, well, destination.host)
            ModelButton(destination)
            Spacer(Modifier.weight(1f))
            ToolButton(
                Solar.WiFiHighLineDuotone,
                "Dictate",
                Modifier.graphicsLayer { rotationZ = 90f },
            ) {
                state.useKeyboard(false)
            }
            Spacer(Modifier.width(4.dp))
            if (destination.running && empty) {
                RoundAction("Stop", enabled = true, busy = stopping, onClick = onStop) {
                    Icon(Glyphs.Stop, null, Modifier.size(20.dp), tint = it)
                }
            } else {
                RoundAction(
                    "Send",
                    enabled = !empty,
                    busy = state.busy || state.uploading > 0,
                    onClick = onSubmit,
                ) {
                    Icon(Glyphs.Send, null, Modifier.size(20.dp), tint = it)
                }
            }
        }
    }
}

@Composable
private fun DictationBar(
    state: ComposerState,
    well: Well,
    destination: Destination,
    onSubmit: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val dictation = well.platform.dictation
    Row(
        Modifier.padding(horizontal = 8.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AttachButton(state, well, destination.host)
        ModelButton(destination)
        Box(
            Modifier.weight(1f).height(56.dp).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    state.dictating = true
                    state.cancelArmed = false
                    var listening = false
                    val start = scope.launch {
                        listening =
                            try {
                                dictation.start()
                            } catch (e: WellException) {
                                well.toast(e.message)
                                false
                            }
                        if (!listening) state.dictating = false
                    }
                    val threshold = 72.dp.toPx()
                    while (true) {
                        val change =
                            awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        state.cancelArmed = down.position.y - change.position.y > threshold
                        change.consume()
                        if (!change.pressed) break
                    }
                    val cancel = state.cancelArmed
                    state.dictating = false
                    state.cancelArmed = false
                    scope.launch {
                        start.join()
                        if (cancel || !listening) {
                            dictation.cancel()
                            return@launch
                        }
                        val text = dictation.finish().trim()
                        if (text.isNotEmpty()) onSubmit(text)
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Hold to Dictate",
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body1,
            )
        }
        ToolButton(Solar.KeyboardBoldDuotone, "Type") { state.useKeyboard(true) }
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
        modifier = modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp),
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
            tint =
                MiuixTheme.colorScheme.onSurfaceVariantSummary.let {
                    if (enabled) it else it.copy(alpha = 0.4f)
                },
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

private class Suggestion(val icon: ImageVector, val title: String, val detail: String?)

@Composable
private fun Suggestions(
    items: List<Suggestion>,
    modifier: Modifier = Modifier,
    onPick: (Int) -> Unit,
) {
    Card(cornerRadius = 20.dp, modifier = modifier) {
        Column(
            Modifier.heightIn(max = 236.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp)
        ) {
            items.forEachIndexed { index, item ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { onPick(index) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        item.icon,
                        null,
                        Modifier.size(22.dp),
                        tint = MiuixTheme.colorScheme.primary,
                    )
                    Text(
                        item.title,
                        Modifier.padding(start = 10.dp),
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

private class Mentioned(val text: String, val range: IntRange, val offers: List<String>)

// well-serve completes mentions, so each edit asks it again; a newer edit drops the older ask.
// Why one can't be completed is said once for each mention typed.
@Composable
private fun rememberMention(state: ComposerState, well: Well, host: Host, dir: String): Mentioned? {
    var found by remember(host, dir) { mutableStateOf<Mentioned?>(null) }
    LaunchedEffect(state, host, dir) {
        var told: Int? = null
        snapshotFlow { state.field.text.toString() to state.field.selection }
            .collectLatest { (text, selection) ->
                val range = typing(text, selection.start).takeIf { selection.collapsed }
                if (range == null) {
                    found = null
                    return@collectLatest
                }
                delay(120)
                found =
                    try {
                        val offers =
                            host.server.mentions(
                                dir,
                                text.substring(range.first + 1, range.last + 1),
                            )
                        offers.takeIf { it.isNotEmpty() }?.let { Mentioned(text, range, it) }
                    } catch (e: WellException) {
                        if (told != range.first) well.toast(e.message)
                        told = range.first
                        null
                    }
            }
    }
    return found
}

// Floats what it holds above where it sits, taking up no room, so the conversation stays put.
internal fun Modifier.above(gap: Dp) = layout { measurable, constraints ->
    val placeable =
        measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height - gap.roundToPx()) }
}
