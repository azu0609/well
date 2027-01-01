package computer.bake.well.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.chat.Avatar
import computer.bake.well.chat.Follow
import computer.bake.well.design.NavBarHeight
import computer.bake.well.design.PictogramIcon
import computer.bake.well.design.Solar
import computer.bake.well.design.TopBand
import computer.bake.well.design.backdrop
import computer.bake.well.design.color
import computer.bake.well.design.sinking
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
import computer.bake.well.text.baseName
import computer.bake.well.text.tilde
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val CardRadius = 20.dp
internal val CardShape = RoundedCornerShape(CardRadius)
private val CardHeight = 208.dp
private val Gap = 12.dp
private val Compact = 56.dp
private const val Tilt = -4f

private fun Modifier.receding(distance: () -> Float) = graphicsLayer {
    val away = distance()
    scaleX = 1f - 0.08f * away
    scaleY = scaleX
    val blur = 20.dp.toPx() * away
    renderEffect = if (blur > 0f) BlurEffect(blur, blur, TileMode.Decal) else null
}

// While it morphs, the card is shorter than its bounds, so only ring it as the two meet.
private fun Modifier.ring(color: Color, presence: () -> Float) = drawWithContent {
    drawContent()
    val stroke = 2.dp.toPx()
    inset(stroke / 2) {
        drawRoundRect(
            color,
            cornerRadius = CornerRadius(CardRadius.toPx() - stroke / 2),
            style = Stroke(stroke),
            alpha = ((presence() - 0.8f) / 0.2f).coerceIn(0f, 1f),
        )
    }
}

@Composable
internal fun AnimatedVisibilityScope.Tabs(
    well: Well,
    shared: SharedTransitionScope,
    live: Boolean,
    onOpen: (Tab) -> Unit,
) {
    val tabs = well.opened
    val behind = MiuixTheme.colorScheme.backdrop
    val presence by presence()
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(behind)
            .receding { 1f - presence }
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        val columns = ((maxWidth - 32.dp + Gap) / (152.dp + Gap)).toInt().coerceAtLeast(1)
        val rows = (tabs.size + columns - 1) / columns
        val leading = rows * columns - tabs.size
        val bottom = NavBarHeight + 20.dp
        val available = maxHeight - bottom
        val space = available - CardHeight * rows - Gap * (rows - 1).coerceAtLeast(0)
        val header = (maxHeight * 0.2f).coerceIn(Compact, 144.dp)
        val top by animateDpAsState(maxOf(space, header))
        val density = LocalDensity.current
        val grid =
            remember(columns) {
                val index = tabs.indexOf(well.selected).coerceAtLeast(0)
                val offset =
                    with(density) {
                        (available - header - CardHeight).coerceAtLeast(0.dp).roundToPx()
                    }
                if (space >= header) LazyGridState()
                else LazyGridState(index + if (leading > 0) 1 else 0, -offset)
            }
        val backdrop = rememberLayerBackdrop { drawRect(behind) }
        LazyVerticalGrid(
            GridCells.Fixed(columns),
            Modifier.fillMaxSize().layerBackdrop(backdrop).sinking(behind, bottom),
            grid,
            PaddingValues(16.dp, top, 16.dp, bottom),
            verticalArrangement = Arrangement.spacedBy(Gap, Alignment.Bottom),
            horizontalArrangement = Arrangement.spacedBy(Gap),
        ) {
            if (leading > 0) item(key = "space", span = { GridItemSpan(leading) }) {}
            items(tabs, key = { System.identityHashCode(it) }) { tab ->
                val current = tab === well.tab
                TabCard(
                    tab,
                    current,
                    live,
                    presence = { if (current) presence else 1f },
                    onOpen = { onOpen(tab) },
                    onClose = { well.close(tab) },
                    Modifier.animateItem(placementSpec = spring(0.83f, 420f))
                        .morph(
                            shared,
                            tab,
                            this@Tabs,
                            zIndex = 1f,
                            scale = ContentScale.Fit,
                            enter = fadeIn(during(0.3f, 0.6f)),
                            exit = fadeOut(during(0f, 0.3f)),
                        ),
                )
            }
        }
        TabsTitle(grid, top, tabs.isEmpty(), backdrop)
    }
}

@Composable
private fun TabsTitle(grid: LazyGridState, top: Dp, empty: Boolean, backdrop: Backdrop) {
    val scrolled =
        if (grid.firstVisibleItemIndex == 0)
            with(LocalDensity.current) { grid.firstVisibleItemScrollOffset.toDp() }
        else top
    val height = (top - scrolled).coerceIn(Compact, top)
    val expanded = if (empty) 0f else ((height - Compact) / 96.dp).coerceAtMost(1f)
    Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        TopBand(
            backdrop,
            height == Compact && grid.canScrollBackward,
            Modifier.align(Alignment.TopCenter).height(Compact),
        )
        Text(
            stringResource(if (empty) R.string.empty_tabs else R.string.tabs),
            Modifier.semantics { heading() },
            style = MiuixTheme.textStyles.title2,
            fontSize = (22 + 18 * expanded).sp,
            lineHeight = (28 + 20 * expanded).sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun TabCard(
    tab: Tab,
    current: Boolean,
    live: Boolean,
    presence: () -> Float,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val chat = tab.chat ?: return
    val session = chat.host.sessions?.find { it.path == chat.path }
    val icon = picture(chat.dir, session?.icon)
    if (live && (session?.running == true || chat.running)) Follow(chat)
    Column(
        modifier
            .height(CardHeight)
            .clip(CardShape)
            .background(colors.surface)
            .then(if (current) Modifier.ring(colors.primary, presence) else Modifier)
            .semantics { selected = current }
            .clickable(role = Role.Button, onClick = onOpen)
    ) {
        Row(
            Modifier.height(54.dp).padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Avatar(chat.path, size = 26.dp)
            Text(
                chat.host.title(chat.path),
                Modifier.weight(1f),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TranscriptFrame(
            chat,
            session,
            tab.composer.field.text.toString(),
            icon.color,
            tilt = { Tilt * presence() },
            Modifier.weight(1f).padding(horizontal = 11.dp),
        )
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            PictogramIcon(icon, Modifier.size(16.dp))
            Text(
                baseName(tilde(chat.dir)),
                Modifier.weight(1f).padding(horizontal = 5.dp),
                style = MiuixTheme.textStyles.footnote2,
                fontWeight = FontWeight.Medium,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Mark(session)
            IconButton(onClose, minWidth = 48.dp, minHeight = 48.dp) {
                Icon(
                    Solar.CloseLinear,
                    stringResource(R.string.close_tab),
                    Modifier.size(18.dp),
                    tint = colors.onSurfaceVariantSummary,
                )
            }
        }
    }
}
