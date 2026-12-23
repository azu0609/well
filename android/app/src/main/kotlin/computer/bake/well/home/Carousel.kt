package computer.bake.well.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import computer.bake.well.R
import computer.bake.well.design.ContextMenu
import computer.bake.well.design.Solar
import computer.bake.well.design.contextMenuTrigger
import computer.bake.well.design.rememberContextMenuState
import computer.bake.well.net.Summary
import computer.bake.well.text.count
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class Page(
    val icon: ImageVector,
    @param:StringRes val label: Int,
    val keep: (Summary) -> Boolean,
) {
    Unread(Solar.InboxBoldDuotone, R.string.unread, { it.unread || it.running }),
    All(Solar.HistoryBoldDuotone, R.string.all, { true }),
}

private val Slot = 92.dp
private val Above = 24.dp
private val Below = 12.dp

internal val CarouselHeight = Above + Slot + Below

internal fun PagerState.position() = currentPage + currentPageOffsetFraction

@Composable
internal fun Carousel(
    pager: PagerState,
    unread: Int,
    onReadAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val readAll = stringResource(R.string.mark_all_as_read)
    Box(
        modifier
            .scrollable(
                pager,
                Orientation.Horizontal,
                reverseDirection = true,
                flingBehavior = PagerDefaults.flingBehavior(pager),
            )
            .fillMaxWidth()
            .padding(top = Above, bottom = Below),
        contentAlignment = Alignment.Center,
    ) {
        Page.entries.forEachIndexed { index, shown ->
            val near = { (1f - (pager.position() - index).absoluteValue).coerceIn(0f, 1f) }
            val markable = shown == Page.Unread && unread > 0
            val menu = rememberContextMenuState()
            val focused by menu.interactions.collectIsFocusedAsState()
            Box(
                Modifier.offset {
                        IntOffset(((index - pager.position()) * Slot.toPx()).roundToInt(), 0)
                    }
                    .size(Slot)
                    .contextMenuTrigger(menu, enabled = markable)
                    .combinedClickable(
                        interactionSource = menu.interactions,
                        indication = null,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        onLongClickLabel = if (markable) readAll else null,
                        onLongClick = if (markable) ({ menu.open() }) else null,
                    )
                    .graphicsLayer {
                        scaleX = 0.75f + 0.25f * near()
                        scaleY = scaleX
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.requiredSize(88.dp)
                        .graphicsLayer { alpha = if (focused) 1f else near() }
                        .clip(CircleShape)
                        .background(
                            if (focused) MiuixTheme.colorScheme.surfaceContainerHighest
                            else MiuixTheme.colorScheme.surfaceContainer
                        )
                )
                Icon(
                    shown.icon,
                    stringResource(shown.label),
                    Modifier.size(48.dp).graphicsLayer {
                        scaleX = lerp(40f / 48f, 1f, near())
                        scaleY = scaleX
                    },
                    tint = MiuixTheme.colorScheme.primary,
                )
                if (markable)
                    Text(
                        if (unread > 99) stringResource(R.string.more_than, 99)
                        else count(unread).read(),
                        Modifier.offset(x = 22.dp, y = (-20).dp)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.primary)
                            .defaultMinSize(minWidth = 20.dp)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
            }
            if (shown == Page.Unread)
                ContextMenu(
                    menu,
                    listOf(DropdownItem(readAll, onClick = onReadAll)),
                    alignment = Alignment.CenterHorizontally,
                )
        }
    }
}
