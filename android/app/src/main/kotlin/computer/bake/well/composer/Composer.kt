package computer.bake.well.composer

import android.view.KeyCharacterMap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import computer.bake.well.R
import computer.bake.well.design.Fleeting
import computer.bake.well.design.Glyphs
import computer.bake.well.design.Mono
import computer.bake.well.design.Sheet
import computer.bake.well.design.Solar
import computer.bake.well.design.ifEnabled
import computer.bake.well.model.Destination
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
import computer.bake.well.net.Brought
import kotlin.math.min
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun Composer(
    well: Well,
    tab: Tab,
    active: Boolean,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val chat = tab.chat
    val destination = tab.current.destination
    val state = tab.composer
    val focus = remember { FocusRequester() }
    LaunchedEffect(active, state, state.focusRequested) {
        if (!active || !state.focusRequested) return@LaunchedEffect
        focus.requestFocus()
        state.focusRequested = false
    }
    Sheet(
        active && state.output != null,
        stringResource(R.string.command_output),
        focus,
        state::dismiss,
        endAction =
            state.invocation?.let { invocation ->
                {
                    GlassIconButton(onClick = { state.stop() }) {
                        Icon(
                            Glyphs.Stop,
                            stringResource(R.string.stop),
                            Modifier.size(24.dp),
                            tint = MiuixTheme.colorScheme.onSurface.ifEnabled(!invocation.stopping),
                        )
                    }
                }
            },
        follow = state.invocation != null,
    ) {
        Text(state.output.orEmpty(), fontFamily = Mono)
    }
    val submit = remember(state, destination) { { state.submit(destination) } }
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
            Prompt(
                state,
                focus,
                well,
                destination,
                brought,
                offers,
                stopping = state.invocation?.stopping ?: (chat?.stopping == true),
                onStop = { state.stop(chat) },
                onSubmit = submit,
            )
        }
    }
}

@Composable
private fun Prompt(
    state: ComposerState,
    focus: FocusRequester,
    well: Well,
    destination: Destination,
    brought: Map<String, Brought>,
    offers: Offers,
    stopping: Boolean,
    onStop: () -> Unit,
    onSubmit: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val ime = WindowInsets.isImeVisible
    LaunchedEffect(ime) { if (!ime && focused) focusManager.clearFocus() }
    val text = state.field.text.toString()
    val selection = state.field.selection
    val empty = text.isBlank() && state.uploading == 0
    val busy = state.busy || state.transcribing || state.uploading > 0
    val running = state.invocation != null || destination.running
    val open = focused || text.isNotEmpty() || state.uploading > 0
    val progress = animateFloatAsState(if (open) 1f else 0f, spring(0.85f, 500f))
    val turn = animateFloatAsState(if (isCommand(text.trim())) 45f else 0f, spring(0.85f, 500f))
    val previews = state.previews.toMap()
    val tiles =
        remember(text, selection, brought, previews) { tiles(text, selection, brought, previews) }
    Column(Modifier.fillMaxWidth().receiveFiles(state, well, destination.host)) {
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
                            state.transcribing -> stringResource(R.string.prompt_transcribing)
                            destination.running -> stringResource(R.string.prompt_running)
                            else -> stringResource(R.string.prompt)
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
                                stringResource(R.string.hold_to_dictate),
                                Modifier.size(24.dp).graphicsLayer { rotationZ = 90f },
                                tint =
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary.ifEnabled(
                                        state.dictation.permitted
                                    ),
                            )
                        }
                    }
                    Fleeting(open || running) {
                        Row {
                            Spacer(Modifier.width(4.dp))
                            if (running && empty) {
                                RoundAction(
                                    stringResource(R.string.stop),
                                    enabled = true,
                                    busy = stopping,
                                    onClick = onStop,
                                ) {
                                    Icon(Glyphs.Stop, null, Modifier.size(20.dp), tint = it)
                                }
                            } else {
                                RoundAction(
                                    stringResource(R.string.send),
                                    enabled = !empty && destination.host.error == null,
                                    busy = busy,
                                    onClick = onSubmit,
                                ) {
                                    Icon(
                                        Glyphs.Send,
                                        null,
                                        Modifier.size(20.dp).graphicsLayer {
                                            rotationZ = turn.value
                                        },
                                        tint = it,
                                    )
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

internal val Enters = setOf(Key.Enter, Key.NumPadEnter)
private val Arrows =
    setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

internal val KeyEvent.isVirtual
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

internal fun Modifier.above(gap: Dp) = layout { measurable, constraints ->
    val placeable =
        measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height - gap.roundToPx()) }
}
