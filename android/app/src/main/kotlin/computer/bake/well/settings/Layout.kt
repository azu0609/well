package computer.bake.well.settings

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.ContextMenu
import computer.bake.well.design.Heading
import computer.bake.well.design.Solar
import computer.bake.well.design.TopBar
import computer.bake.well.design.contextMenuTrigger
import computer.bake.well.design.readable
import computer.bake.well.design.rememberContextMenuState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    scrolled: Boolean,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val backdrop = rememberLayerBackdrop()
    Scaffold(
        topBar = {
            TopBar(
                backdrop,
                scrolled,
                navigation = {
                    BarButton(
                        Solar.AltArrowLeftLinear,
                        stringResource(R.string.back),
                        onClick = onBack,
                    )
                },
                actions = actions,
            ) {
                Heading(title)
            }
        }
    ) { padding ->
        Box(
            Modifier.fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.surface)
        ) {
            content(padding)
        }
    }
}

@Composable
internal fun SettingsLayout(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    SettingsScaffold(title, onBack, scroll.canScrollBackward, actions) { padding ->
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll)
                .padding(padding)
                .readable()
                .padding(bottom = 12.dp),
            content = content,
        )
    }
}

@Composable
internal fun BarButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    GlassIconButton(onClick = onClick, modifier = modifier) {
        Icon(icon, label, Modifier.size(24.dp), tint = tint)
    }
}

@Composable
internal fun Section(
    title: String? = null,
    footer: String? = null,
    rows: @Composable ColumnScope.() -> Unit,
) {
    if (title != null) SmallTitle(title) else Spacer(Modifier.height(12.dp))
    Card(Modifier.padding(horizontal = 12.dp), content = rows)
    if (footer != null) Footnote(footer)
}

// A row of a Section that can be removed from its menu. `row` applies the modifier it is given.
@Composable
internal fun RemovableRow(
    remove: String,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
    onRemove: (opener: FocusRequester) -> Unit,
    row: @Composable (Modifier) -> Unit,
) {
    val menu = rememberContextMenuState()
    val top = if (first) CardDefaults.CornerRadius else 0.dp
    val bottom = if (last) CardDefaults.CornerRadius else 0.dp
    row(
        Modifier.contextMenuTrigger(menu)
            .combinedClickable(
                interactionSource = menu.interactions,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClickLabel = remove,
                onLongClick = menu::open,
            )
    )
    ContextMenu(
        menu,
        listOf(DropdownItem(remove, onClick = { onRemove(menu.opener) })),
        modifier =
            Modifier.squircleSurface(CardDefaults.defaultColors().color, top, top, bottom, bottom),
    )
}

@Composable
internal fun Footnote(text: String, inset: Dp = 28.dp) {
    Text(
        text,
        Modifier.padding(horizontal = inset, vertical = 8.dp),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
internal fun LinkRow(title: String, summary: String, url: String) {
    val browser = LocalUriHandler.current
    BasicComponent(
        title = title,
        summary = summary,
        endActions = {
            Icon(
                Solar.ArrowRightUpLinear,
                stringResource(R.string.open_in_browser),
                Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
        onClick = { browser.openUri(url) },
    )
}

@Composable
internal fun Check(checked: Boolean) {
    if (checked)
        Icon(
            Solar.CheckCircleLineDuotone,
            stringResource(R.string.checked),
            Modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
}
