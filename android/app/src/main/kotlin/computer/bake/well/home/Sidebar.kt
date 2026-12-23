package computer.bake.well.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import computer.bake.well.R
import computer.bake.well.design.Empty
import computer.bake.well.design.Fleeting
import computer.bake.well.design.Menu
import computer.bake.well.design.Solar
import computer.bake.well.design.Trouble
import computer.bake.well.design.modal
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import computer.bake.well.net.Summary
import computer.bake.well.settings.IconSheet
import computer.bake.well.text.Phrase
import computer.bake.well.text.count
import computer.bake.well.text.day
import computer.bake.well.text.directoryOf
import computer.bake.well.text.parentOf
import computer.bake.well.text.period
import computer.bake.well.text.stem
import java.time.LocalDate
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun ready(session: Summary) = session.unread && !session.running

private class Line(val host: Host, val session: Summary, val depth: Int)

private data class Held(val host: Host, val session: Summary, val at: Rect)

private val List<Line>.newest
    get() = maxOf { it.session.mtime }

@Composable
fun Sidebar(
    well: Well,
    onOpen: (Host, String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState { Page.entries.size }
    val lists = Page.entries.map { rememberLazyListState() }
    val list = lists[pager.currentPage]
    val hosts = well.hosts.filter { it.id !in well.hidden }
    val folded = remember { mutableStateMapOf<String, Boolean>() }
    val backdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    var head by remember { mutableIntStateOf(0) }
    var bar by remember { mutableIntStateOf(0) }
    var held by remember { mutableStateOf<Held?>(null) }
    var asking by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val position = pager::position
    val raised = {
        val from = position().toInt()
        val to = (from + 1).coerceAtMost(lists.lastIndex)
        val a = lists[from].raised(head)
        a + (lists[to].raised(head) - a) * (position() - from)
    }

    Box(modifier.fillMaxSize()) {
        val sides = Modifier.padding(horizontal = 16.dp)
        val top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
        Box(
            Modifier.fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.surface)
        ) {
            // Declared before the lists so Tab reaches it first; zIndex keeps it drawn on top.
            Carousel(
                pager,
                hosts.sumOf { it.sessions.orEmpty().count(::ready) },
                Modifier.zIndex(1f)
                    .padding(top = top)
                    .onSizeChanged { head = it.height }
                    .offset { IntOffset(0, -raised().roundToInt()) }
                    .scrollable(list, Orientation.Vertical, reverseDirection = true),
            )
            HorizontalPager(pager, Modifier.fillMaxSize(), overscrollEffect = null) { index ->
                val page = Page.entries[index]
                val sections =
                    hosts
                        .flatMap { trees(it, it.sessions.orEmpty().filter(page.keep)) }
                        .sortedByDescending { it.newest }
                        .groupBy { period(it.newest) }
                        .map { (period, trees) -> Section(period, trees.flatten()) }
                LazyColumn(
                    state = lists[index],
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        PaddingValues(top = top, bottom = with(density) { bar.toDp() }),
                ) {
                    item(key = "carousel") {
                        Spacer(Modifier.height(with(density) { head.toDp() }))
                    }
                    hosts.forEach { host ->
                        val error = host.error ?: return@forEach
                        item(key = "error.${host.id}") {
                            Trouble(host.name, error.read(), sides.padding(bottom = 8.dp))
                        }
                    }
                    when {
                        well.hosts.isEmpty() ->
                            item(key = "empty") {
                                Empty(
                                    Solar.Server2BoldDuotone,
                                    stringResource(R.string.empty_hosts),
                                    stringResource(R.string.empty_hosts_sidebar_hint),
                                    Modifier.fillParentMaxHeight(0.6f),
                                )
                            }
                        hosts.isEmpty() ->
                            item(key = "empty") {
                                Empty(
                                    Solar.Server2BoldDuotone,
                                    stringResource(R.string.empty_selection),
                                    stringResource(R.string.empty_selection_hint),
                                    Modifier.fillParentMaxHeight(0.6f),
                                )
                            }
                        sections.isEmpty() && hosts.any { it.sessions != null } ->
                            item(key = "empty") {
                                if (page == Page.Unread)
                                    Empty(
                                        Solar.CupHotBoldDuotone,
                                        stringResource(R.string.empty_unread),
                                        stringResource(R.string.empty_unread_hint),
                                        Modifier.fillParentMaxHeight(0.6f),
                                    )
                                else
                                    Empty(
                                        Solar.ChatRoundDotsBoldDuotone,
                                        stringResource(R.string.empty_sessions),
                                        stringResource(R.string.empty_sessions_hint),
                                        Modifier.fillParentMaxHeight(0.6f),
                                    )
                            }
                    }
                    sections.forEach { section ->
                        val fold = "${page.name}.${section.period}"
                        val open = folded[fold]?.not() ?: (page == Page.Unread || section.recent)
                        item(key = "section.${section.period}") {
                            SectionHeader(
                                section,
                                open,
                                onToggle = { folded[fold] = open },
                                modifier = sides,
                            )
                        }
                        item(key = "lines.${section.period}") {
                            AnimatedVisibility(
                                open,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                                modifier =
                                    sides
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(MiuixTheme.colorScheme.surfaceContainer),
                            ) {
                                Column {
                                    section.lines.forEach { line ->
                                        key(line.host.id, line.session.path) {
                                            val (host, session) = line.host to line.session
                                            val current =
                                                well.chat?.let {
                                                    it.host == host && it.path == session.path
                                                } == true
                                            val show = { onOpen(host, session.path) }
                                            if (line.depth > 0)
                                                SubagentRow(session, line.depth, current, show)
                                            else
                                                SessionRow(
                                                    session,
                                                    host,
                                                    named = hosts.size > 1,
                                                    current = current,
                                                    onClick = show,
                                                    onHold = {
                                                        held = Held(host, session, it)
                                                        asking = true
                                                    },
                                                )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val surface = MiuixTheme.colorScheme.surface
        val shade = remember(surface) { GlassTopAppBarDefaults.bandBrush(surface) }
        val band by
            animateFloatAsState(
                if (list.canScrollBackward) 1f else 0f,
                tween(100, easing = LinearEasing),
            )
        Box(
            Modifier.align(Alignment.TopCenter)
                .fillMaxWidth()
                .graphicsLayer { alpha = band }
                .progressiveTextureBlur(
                    backdrop,
                    RectangleShape,
                    blurRadius = 12f,
                    enabled = band > 0f,
                )
                .background(shade)
                .windowInsetsTopHeight(WindowInsets.statusBars)
        )
        Row(
            Modifier.align(Alignment.BottomCenter)
                .onSizeChanged { bar = it.height }
                .navigationBarsPadding()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HostsButton(well, backdrop, onSettings)
            Spacer(Modifier.weight(1f))
            GlassIconButton(onClick = onNew, backdrop = backdrop, size = 48.dp) {
                Icon(
                    Solar.AddLinear,
                    stringResource(R.string.new_session),
                    Modifier.size(24.dp),
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
    held?.let { (host, session, at) ->
        Menu { menuBackdrop ->
            GlassPopup(
                show = asking,
                onDismissRequest = { asking = false },
                modifier = Modifier.modal(asking, null) { asking = false },
                anchorBounds = at,
                backdrop = menuBackdrop,
                horizontalAlignment = Alignment.Start,
            ) {
                GlassPopupItem(
                    stringResource(R.string.change_icon),
                    onClick = {
                        asking = false
                        picking = true
                    },
                )
            }
        }
        val half = with(density) { (LocalWindowInfo.current.containerSize.height / 2).toDp() }
        IconSheet(
            picking,
            picture(host.sessions?.find { it.path == session.path } ?: session),
            height = half,
            onPick = { well.launch { host.depict(directoryOf(session.path), it) } },
        ) {
            picking = false
        }
    }
}

private fun LazyListState.raised(head: Int) =
    if (firstVisibleItemIndex > 0) head.toFloat() else firstVisibleItemScrollOffset.toFloat()

private class Section(val period: Phrase, val lines: List<Line>) {
    val recent = day(lines.newest).isAfter(LocalDate.now().minusDays(2))
}

@Composable
private fun SectionHeader(
    section: Section,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = MiuixTheme.colorScheme.onBackgroundVariant
    val turn by animateFloatAsState(if (open) 90f else 0f)
    Row(
        modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            section.period.read(),
            Modifier.weight(1f),
            style = MiuixTheme.textStyles.subtitle,
            color = color,
            maxLines = 1,
        )
        Fleeting(!open) {
            Text(
                count(section.lines.size).read(),
                style = MiuixTheme.textStyles.footnote1,
                color = color,
            )
        }
        Icon(
            Solar.AltArrowRightLinear,
            stringResource(if (open) R.string.fold else R.string.unfold),
            Modifier.padding(start = 6.dp).size(16.dp).graphicsLayer { rotationZ = turn },
            tint = color,
        )
    }
}

private fun trees(host: Host, sessions: List<Summary>): List<List<Line>> {
    val listed = sessions.mapTo(HashSet()) { it.path }
    fun parent(session: Summary): String? {
        val folder = parentOf(session.path)
        if ("/.well/" !in "$folder/") return null
        val inside = "$folder.well"
        val beside = "${directoryOf(session.path)}/${stem(folder)}.well"
        return listOf(inside, beside).firstOrNull { it in listed }
    }
    val children = sessions.groupBy(::parent)
    fun MutableList<Line>.visit(session: Summary, depth: Int) {
        add(Line(host, session, depth))
        children[session.path].orEmpty().forEach { visit(it, depth + 1) }
    }
    return children[null].orEmpty().map { buildList { visit(it, 0) } }
}
