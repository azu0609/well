package computer.bake.well.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.NavBarHeight
import computer.bake.well.design.Solar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val NewButtonHeight = 48.dp

@Composable
internal fun NavBar(
    sidebar: Boolean,
    unread: Boolean,
    new: () -> Float,
    newTarget: Modifier,
    tabs: Boolean,
    open: Int,
    onSidebar: () -> Unit,
    onNew: () -> Unit,
    onTabs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().wrapContentWidth().width(400.dp).height(NavBarHeight),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val sidebarLabel = stringResource(if (unread) R.string.sidebar_unread else R.string.sidebar)
        NavItem(sidebar, sidebarLabel, onSidebar) { tint ->
            SidebarIcon(sidebar, unread, tint)
        }
        Box {
            NewButton(new, onNew)
            Spacer(Modifier.matchParentSize().then(newTarget))
        }
        NavItem(tabs, pluralStringResource(R.plurals.open_tabs, open, open), onTabs) { tint ->
            TabCount(open, tabs, tint)
        }
    }
}

@Composable
internal fun SidebarIcon(open: Boolean, unread: Boolean, tint: Color) {
    Box {
        Icon(
            if (open) Solar.PanelLeftBold else Solar.PanelLeftLinear,
            null,
            Modifier.size(26.dp),
            tint = tint,
        )
        if (unread)
            Box(
                Modifier.align(Alignment.Center)
                    .offset(x = 12.dp, y = (-11).dp)
                    .size(8.dp)
                    .background(MiuixTheme.colorScheme.primary, CircleShape)
            )
    }
}

@Composable
private fun NavItem(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    icon: @Composable (tint: Color) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val pill by animateColorAsState(colors.onSurface.copy(alpha = if (selected) 0.08f else 0f))
    val tint by
        animateColorAsState(if (selected) colors.onSurface else colors.onSurfaceVariantSummary)
    Box(
        Modifier.size(72.dp, 48.dp)
            .clip(CircleShape)
            .background(pill)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        icon(tint)
    }
}

@Composable
private fun NewButton(selected: () -> Float, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, spring(0.6f, 700f))
    Box(
        Modifier.size(88.dp, NewButtonHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(colors.surfaceContainer)
            .drawWithContent {
                drawContent()
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    colors.dividerLine,
                    Offset(stroke / 2, stroke / 2),
                    Size(size.width - stroke, size.height - stroke),
                    CornerRadius((size.height - stroke) / 2),
                    Stroke(stroke),
                    alpha = selected(),
                )
            }
            .clickable(
                interactions,
                LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.selected = selected() > 0.5f },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Solar.AddLinear,
            stringResource(R.string.new_session),
            Modifier.size(26.dp),
            tint = colors.onSurface,
        )
    }
}

@Composable
private fun TabCount(open: Int, selected: Boolean, tint: Color) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier.size(23.dp)
            .then(
                if (selected) Modifier.background(tint, shape)
                else Modifier.border(1.75.dp, tint, shape)
            )
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (open > 0)
            Text(
                if (open > 99) "∞" else "$open",
                color = if (selected) MiuixTheme.colorScheme.surface else tint,
                fontSize = 11.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
    }
}
