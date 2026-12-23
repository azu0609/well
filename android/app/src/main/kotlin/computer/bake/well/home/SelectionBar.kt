package computer.bake.well.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Solar
import computer.bake.well.text.count
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun RowScope.SelectionBar(
    chosen: List<Line>,
    all: Boolean,
    backdrop: Backdrop,
    onCancel: () -> Unit,
    onToggleAll: () -> Unit,
    onRead: () -> Unit,
    onDelete: (opener: FocusRequester) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val opener = remember { FocusRequester() }
    GlassFloatingToolbar(backdrop = backdrop, outSidePadding = PaddingValues(0.dp)) {
        Button(
            onClick = onCancel,
            cornerRadius = 24.dp,
            minHeight = 48.dp,
            colors = ButtonDefaults.buttonColors(color = Color.Transparent),
            insideMargin = PaddingValues(start = 12.dp, end = 18.dp),
        ) {
            Icon(
                Solar.CloseLinear,
                stringResource(R.string.cancel),
                Modifier.size(24.dp),
                tint = colors.onSurface,
            )
            Text(
                count(chosen.size).read(),
                Modifier.padding(start = 8.dp),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.weight(1f))
    GlassFloatingToolbar(backdrop = backdrop, outSidePadding = PaddingValues(0.dp)) {
        Row {
            Action(
                Solar.ChecklistMinimalisticLinear,
                stringResource(if (all) R.string.deselect_all else R.string.select_all),
                if (all) colors.primary else colors.onSurface,
                onClick = onToggleAll,
            )
            Action(
                Solar.CheckReadLinear,
                stringResource(R.string.mark_as_read),
                colors.onSurface,
                enabled = chosen.any { it.session.ready },
                onClick = onRead,
            )
            Action(
                Solar.TrashBinTrashLinear,
                stringResource(R.string.delete),
                colors.error,
                Modifier.focusRequester(opener),
                enabled = chosen.isNotEmpty(),
                onClick = { onDelete(opener) },
            )
        }
    }
}

@Composable
private fun Action(
    icon: ImageVector,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick, modifier, enabled, minHeight = 48.dp, minWidth = 48.dp) {
        Icon(
            icon,
            label,
            Modifier.size(24.dp),
            tint = if (enabled) color else color.copy(alpha = 0.3f),
        )
    }
}
