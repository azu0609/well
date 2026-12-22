package computer.bake.well.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SearchClearButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.glass.glassShadow
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

// The search pill of miuix's GlassSearchOverlay, on its own, as glass over `backdrop`.
@Composable
fun SearchField(
    query: TextFieldState,
    label: String,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val pill = remember { GlassShape(GlassSearchOverlayDefaults.BarHeight / 2) }
    BasicTextField(
        query,
        modifier
            .fillMaxWidth()
            .height(GlassSearchOverlayDefaults.BarHeight)
            .glassShadow(pill, GlassSearchOverlayDefaults.shadow())
            .glass(
                backdrop,
                pill,
                material = GlassSearchOverlayDefaults.material(),
                stroke = GlassSearchOverlayDefaults.stroke(),
                shading = false,
            )
            .focusRequester(focus),
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { keyboard?.hide() },
        decorator = { field ->
            Row(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Solar.MagnifierLinear,
                    null,
                    Modifier.size(20.dp),
                    tint = colors.onSurfaceContainerHigh,
                )
                Box(Modifier.weight(1f)) {
                    if (query.text.isEmpty())
                        Text(
                            label,
                            color = colors.onSurfaceContainerHigh,
                            style = MiuixTheme.textStyles.body1,
                            maxLines = 1,
                        )
                    field()
                }
                if (query.text.isNotEmpty())
                    SearchClearButton(
                        onClick = {
                            query.clearText()
                            focus.requestFocus()
                        },
                        modifier = Modifier.size(24.dp),
                    )
            }
        },
    )
}
