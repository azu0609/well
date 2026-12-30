package computer.bake.well.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.chat.Avatar
import computer.bake.well.design.Empty
import computer.bake.well.design.NavBarHeight
import computer.bake.well.design.Solar
import computer.bake.well.design.backdrop
import computer.bake.well.design.sinking
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
import computer.bake.well.text.baseName
import computer.bake.well.text.tilde
import computer.bake.well.widget.prose
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val CardRadius = 20.dp
private val CardHeight = 196.dp

@Composable
internal fun Tabs(well: Well, morph: @Composable (Tab) -> Modifier, onOpen: (Tab) -> Unit) {
    val tabs = well.opened
    val grid = remember {
        val at = tabs.indexOf(well.tab)
        LazyGridState(if (at < 4) 0 else at)
    }
    val behind = MiuixTheme.colorScheme.backdrop
    val insets = WindowInsets.systemBars.asPaddingValues()
    val bottom = insets.calculateBottomPadding() + NavBarHeight + 24.dp
    LazyVerticalGrid(
        GridCells.Adaptive(152.dp),
        Modifier.fillMaxSize().background(behind).sinking(behind, bottom),
        grid,
        PaddingValues(16.dp, insets.calculateTopPadding() + 16.dp, 16.dp, bottom),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(R.string.tabs),
                Modifier.padding(start = 4.dp, bottom = 4.dp),
                style = MiuixTheme.textStyles.title2,
                fontWeight = FontWeight.Bold,
            )
        }
        if (tabs.isEmpty())
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Empty(
                    Solar.LayersBoldDuotone,
                    stringResource(R.string.empty_tabs),
                    stringResource(R.string.empty_tabs_hint),
                    Modifier.padding(top = 160.dp),
                )
            }
        items(tabs, key = { System.identityHashCode(it) }) { tab ->
            TabCard(
                tab,
                current = tab === well.tab,
                onOpen = { onOpen(tab) },
                onClose = { well.close { it === tab } },
                Modifier.animateItem().then(morph(tab)),
            )
        }
    }
}

@Composable
private fun TabCard(
    tab: Tab,
    current: Boolean,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(CardRadius)
    val chat = tab.chat ?: return
    val session = chat.host.sessions?.find { it.path == chat.path }
    val said = session?.last.orEmpty()
    val body = remember(said) { prose(said).trim() }.ifEmpty { tab.composer.field.text.toString() }
    Column(
        modifier
            .height(CardHeight)
            .clip(shape)
            .background(colors.surface)
            .border(2.dp, if (current) colors.primary else Color.Transparent, shape)
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, bottom = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(chat.path, size = 24.dp)
            Row(Modifier.weight(1f).padding(start = 8.dp)) { session?.let { Mark(it) } }
            IconButton(onClose, minWidth = 44.dp, minHeight = 44.dp) {
                Icon(
                    Solar.CloseLinear,
                    stringResource(R.string.close_tab),
                    Modifier.size(18.dp),
                    tint = colors.onSurfaceVariantSummary,
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(end = 14.dp)) {
            Text(
                chat.host.title(chat.path),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                body,
                Modifier.padding(top = 4.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            baseName(tilde(chat.dir)),
            Modifier.padding(top = 8.dp, end = 14.dp),
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
