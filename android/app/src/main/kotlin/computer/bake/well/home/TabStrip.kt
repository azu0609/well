package computer.bake.well.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.PictogramBadge
import computer.bake.well.design.Solar
import computer.bake.well.model.Tab
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val TabCorner = 12.dp
private val TabMargin = 3.dp

@Composable
internal fun TabStrip(
    tabs: List<Tab>,
    current: Tab?,
    sidebar: Boolean,
    unread: Boolean,
    onSidebar: () -> Unit,
    onSelect: (Tab) -> Unit,
    onClose: (Tab) -> Unit,
    onHome: () -> Unit,
) {
    val tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val label = stringResource(if (unread) R.string.sidebar_unread else R.string.toggle_sidebar)
    Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onSidebar,
            Modifier.padding(horizontal = TabMargin).size(48.dp).semantics {
                contentDescription = label
            },
            cornerRadius = TabCorner,
        ) {
            SidebarIcon(sidebar, unread, tint)
        }
        if (current == null) return@Row
        HomeButton(current.draft != null, tint, onHome)
        if (tabs.isEmpty()) return@Row
        val index = tabs.indexOf(current)
        val state = rememberLazyListState(index.coerceAtLeast(0))
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = (maxWidth / tabs.size).coerceIn(188.dp, 256.dp).coerceAtMost(maxWidth)
            val center = with(LocalDensity.current) { ((maxWidth - width) / 2).roundToPx() }
            LaunchedEffect(current, index, maxWidth) {
                if (index < 0) return@LaunchedEffect
                val info = state.layoutInfo
                val item = info.visibleItemsInfo.find { it.index == index }
                if (
                    item == null ||
                        item.offset < 0 ||
                        item.offset + item.size > info.viewportEndOffset
                )
                    state.animateScrollToItem(index, -center)
            }
            LazyRow(Modifier.selectableGroup(), state) {
                items(tabs, key = { System.identityHashCode(it) }) { tab ->
                    SessionTab(
                        tab,
                        current === tab,
                        onSelect = { onSelect(tab) },
                        onClose = { onClose(tab) },
                        Modifier.width(width),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeButton(selected: Boolean, tint: Color, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    IconButton(
        onClick,
        Modifier.padding(horizontal = TabMargin).size(48.dp).semantics { this.selected = selected },
        backgroundColor = colors.onSurface.copy(alpha = if (selected) 0.1f else 0f),
        cornerRadius = TabCorner,
    ) {
        Icon(
            Solar.HomeLinear,
            stringResource(R.string.home),
            Modifier.size(24.dp),
            tint = if (selected) colors.onSurface else tint,
        )
    }
}

@Composable
private fun SessionTab(
    tab: Tab,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val chat = tab.chat ?: return
    val session = chat.host.sessions?.find { it.path == chat.path }
    val title = chat.host.title(chat.path)
    val colors = MiuixTheme.colorScheme
    Row(
        modifier
            .height(48.dp)
            .padding(horizontal = TabMargin)
            .clip(RoundedCornerShape(TabCorner))
            .selectable(selected, role = Role.Tab, onClick = onSelect)
            .background(colors.onSurface.copy(alpha = if (selected) 0.1f else 0f))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Mark(session) {
                PictogramBadge(
                    picture(chat.dir, session?.icon),
                    size = 24.dp,
                    shape = RoundedCornerShape(7.dp),
                    background = colors.onSurface.copy(alpha = 0.08f),
                )
            }
        }
        Text(
            title,
            Modifier.weight(1f).padding(start = 10.dp),
            style = MiuixTheme.textStyles.body1,
            color = if (selected) colors.onSurface else colors.onSurfaceVariantSummary,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClose, Modifier.size(48.dp)) {
            Icon(
                Solar.CloseLinear,
                stringResource(R.string.close_named_tab, title),
                Modifier.size(18.dp),
                tint = colors.onSurfaceVariantSummary,
            )
        }
    }
}
