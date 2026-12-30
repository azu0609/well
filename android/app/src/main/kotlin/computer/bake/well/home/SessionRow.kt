package computer.bake.well.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.chat.Avatar
import computer.bake.well.chat.hue
import computer.bake.well.design.ContextMenu
import computer.bake.well.design.ContextMenuState
import computer.bake.well.design.PictogramBadge
import computer.bake.well.design.PictogramIcon
import computer.bake.well.design.Solar
import computer.bake.well.design.color
import computer.bake.well.design.contextMenuTrigger
import computer.bake.well.design.hueColor
import computer.bake.well.design.rememberContextMenuState
import computer.bake.well.model.Host
import computer.bake.well.net.Pictogram
import computer.bake.well.net.State
import computer.bake.well.net.Summary
import computer.bake.well.text.baseName
import computer.bake.well.text.directoryOf
import computer.bake.well.text.oneLine
import computer.bake.well.text.tilde
import computer.bake.well.widget.prose
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Margin = 12.dp
private val Gap = 10.dp
private val Picture = 32.dp

internal fun picture(session: Summary) = picture(directoryOf(session.path), session.icon)

internal fun picture(dir: String, icon: Pictogram?): Pictogram =
    icon
        ?: if (tilde(dir) == "~") Pictogram("solar:home-2-bold-duotone")
        else
            Pictogram(
                "solar:folder-2-bold-duotone",
                hueColor(hue(baseName(dir))).toArgb().toUInt(),
            )

@Composable
internal fun SessionRow(
    session: Summary,
    host: Host,
    named: Boolean,
    current: Boolean,
    chosen: Boolean?,
    shape: Shape,
    onClick: () -> Unit,
    onOpenInTab: (() -> Unit)?,
    onSelect: () -> Unit,
    onChangeIcon: (opener: FocusRequester, bottom: Float) -> Unit,
    onDelete: (opener: FocusRequester) -> Unit,
) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val dir = directoryOf(session.path)
    val icon = picture(dir, session.icon)
    val menu = rememberContextMenuState()
    MenuRow(
        menu,
        listOfNotNull(
            onOpenInTab?.let {
                DropdownItem(stringResource(R.string.open_in_new_tab), onClick = it)
            },
            DropdownItem(
                stringResource(R.string.change_icon),
                onClick = { onChangeIcon(menu.opener, menu.bounds.bottom) },
            ),
            DropdownItem(stringResource(R.string.select), onClick = onSelect),
            DropdownItem(
                stringResource(R.string.delete_session),
                onClick = { onDelete(menu.opener) },
            ),
        ),
        current,
        chosen,
        shape,
        onClick,
        PaddingValues(horizontal = Margin, vertical = 10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            PictogramBadge(
                icon,
                Modifier.padding(top = 2.dp),
                size = Picture,
                shape = RoundedCornerShape(10.dp),
                background = icon.color.copy(alpha = 0.14f),
            )
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.heightIn(min = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (named) PictogramIcon(host.icon, Modifier.size(14.dp))
                    Text(
                        buildAnnotatedString {
                            if (named) append("${host.name} / ")
                            withStyle(SpanStyle(fontWeight = FontWeight.Medium)) {
                                append(baseName(tilde(dir)))
                            }
                        },
                        Modifier.weight(1f),
                        style = MiuixTheme.textStyles.footnote1,
                        color = gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Mark(session)
                }
                Text(
                    session.title,
                    style = MiuixTheme.textStyles.headline2,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val last =
                    remember(session.last) {
                        oneLine(prose(session.last.orEmpty()))
                    }
                if (last.isNotEmpty())
                    Text(
                        last,
                        Modifier.padding(top = 1.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
            }
        }
    }
}

@Composable
internal fun SubagentRow(
    session: Summary,
    depth: Int,
    current: Boolean,
    chosen: Boolean?,
    shape: Shape,
    onClick: () -> Unit,
    onOpenInTab: (() -> Unit)?,
    onSelect: () -> Unit,
    onDelete: (opener: FocusRequester) -> Unit,
) {
    val menu = rememberContextMenuState()
    MenuRow(
        menu,
        listOfNotNull(
            onOpenInTab?.let {
                DropdownItem(stringResource(R.string.open_in_new_tab), onClick = it)
            },
            DropdownItem(stringResource(R.string.select), onClick = onSelect),
            DropdownItem(
                stringResource(R.string.delete_session),
                onClick = { onDelete(menu.opener) },
            ),
        ),
        current,
        chosen,
        shape,
        onClick,
        PaddingValues(horizontal = Margin),
        Modifier.heightIn(max = 48.dp),
    ) {
        Row(
            Modifier.padding(start = Picture + Gap + 20.dp * (depth - 1).coerceAtMost(2)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(session.path, size = 22.dp)
            Text(
                session.title,
                Modifier.weight(1f),
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Mark(session)
        }
    }
}

@Composable
private fun MenuRow(
    menu: ContextMenuState,
    items: List<DropdownItem>,
    current: Boolean,
    chosen: Boolean?,
    shape: Shape,
    onClick: () -> Unit,
    insideMargin: PaddingValues,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val selecting = chosen != null
    BasicComponent(
        modifier =
            modifier
                .contextMenuTrigger(menu, enabled = !selecting)
                .combinedClickable(
                    interactionSource = menu.interactions,
                    indication = LocalIndication.current,
                    onClick = onClick,
                    onLongClickLabel =
                        if (selecting) null else stringResource(R.string.more_options),
                    onLongClick = if (selecting) null else ({ menu.open() }),
                ),
        insideMargin = insideMargin,
        holdDownState = chosen ?: current,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(selecting) {
                Checkbox(
                    ToggleableState(chosen == true),
                    onClick = null,
                    Modifier.padding(end = Gap),
                )
            }
            Box(Modifier.weight(1f)) { content() }
        }
    }
    ContextMenu(
        menu,
        items,
        modifier = Modifier.clip(shape).background(MiuixTheme.colorScheme.surface),
    )
}

@Composable
internal fun Mark(session: Summary) {
    when {
        session.running ->
            InfiniteProgressIndicator(
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                size = 16.dp,
            )
        session.state == State.Failed ->
            Icon(
                Solar.DangerTriangleBoldDuotone,
                stringResource(R.string.failed),
                Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.error,
            )
        session.unread ->
            Box(
                Modifier.padding(horizontal = 3.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(MiuixTheme.colorScheme.primary)
            )
    }
}
