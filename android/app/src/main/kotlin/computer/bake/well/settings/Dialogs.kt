package computer.bake.well.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Mono
import computer.bake.well.design.StageBackdrop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun TextDialog(
    show: Boolean,
    title: String,
    label: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    summary: String? = null,
    initial: String = "",
    confirm: String = stringResource(R.string.save),
    address: Boolean = false,
    allowEmpty: Boolean = false,
) {
    val field = rememberTextFieldState()
    LaunchedEffect(show) { if (show) field.setTextAndPlaceCursorAtEnd(initial) }
    val text = field.text.trim().toString()
    val ready = text != initial && (allowEmpty || text.isNotEmpty())
    val submit = {
        if (ready) {
            onConfirm(text)
            onDismiss()
        }
    }
    GlassDialog(
        onDismissRequest = onDismiss,
        show = show,
        backdrop = StageBackdrop,
        title = title,
        summary = summary,
    ) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        GlassTextField(
            field,
            Modifier.fillMaxWidth().padding(bottom = 16.dp).focusRequester(focus),
            label = label,
            useLabelAsPlaceholder = true,
            textStyle =
                if (address) MiuixTheme.textStyles.main.copy(fontFamily = Mono)
                else MiuixTheme.textStyles.main,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = if (address) KeyboardType.Uri else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = !address,
                ),
            onKeyboardAction = { submit() },
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        DialogButtons(confirm, onDismiss, submit, enabled = ready)
    }
}

@Composable
internal fun ConfirmDialog(
    show: Boolean,
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    summary: String? = null,
) {
    GlassDialog(
        onDismissRequest = onDismiss,
        show = show,
        backdrop = StageBackdrop,
        title = title,
        summary = summary,
    ) {
        DialogButtons(
            confirm,
            onDismiss,
            {
                onConfirm()
                onDismiss()
            },
            role = GlassDialogButtonRole.Destructive,
        )
    }
}

@Composable
private fun DialogButtons(
    confirm: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    enabled: Boolean = true,
    role: GlassDialogButtonRole = GlassDialogButtonRole.Primary,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassDialogButton(onCancel, Modifier.weight(1f)) {
            Text(stringResource(R.string.cancel), style = MiuixTheme.textStyles.button)
        }
        GlassDialogButton(onConfirm, Modifier.weight(1f), enabled = enabled, role = role) {
            Text(confirm, style = MiuixTheme.textStyles.button)
        }
    }
}
