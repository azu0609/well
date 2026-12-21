package dev.well.home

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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import dev.well.Host
import dev.well.Well
import dev.well.day
import dev.well.design.AvatarGroup
import dev.well.design.Fleeting
import dev.well.design.Menu
import dev.well.design.PictogramIcon
import dev.well.design.Solar
import dev.well.design.modal
import dev.well.directoryOf
import dev.well.net.State
import dev.well.net.Summary
import dev.well.parentOf
import dev.well.period
import dev.well.settings.AddHostDialog
import dev.well.stem
import dev.well.tilde
import java.time.LocalDate
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class Page(val icon: ImageVector, val label: String, val keep: (Summary) -> Boolean) {
    Unread(Solar.InboxBoldDuotone, "Unread", { it.unread || it.running }),
    All(Solar.HistoryBoldDuotone, "All", { true }),
}

private fun ready(session: Summary) = session.unread && !session.running

private class Line(val host: Host, val session: Summary, val depth: Int)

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
                            Trouble(host.name, error, sides.padding(bottom = 8.dp))
                        }
                    }
                    when {
                        well.hosts.isEmpty() ->
                            item(key = "empty") {
                                Empty(
                                    Solar.Server2BoldDuotone,
                                    "No hosts yet",
                                    "Add one to see its sessions here.",
                                )
                            }
                        hosts.isEmpty() ->
                            item(key = "empty") {
                                Empty(
                                    Solar.Server2BoldDuotone,
                                    "No hosts selected",
                                    "Pick some from the menu below.",
                                )
                            }
                        sections.isEmpty() && hosts.any { it.sessions != null } ->
                            item(key = "empty") {
                                if (page == Page.Unread)
                                    Empty(
                                        Solar.CupHotBoldDuotone,
                                        "All caught up",
                                        "Nothing's waiting on you.",
                                    )
                                else
                                    Empty(
                                        Solar.ChatRoundDotsBoldDuotone,
                                        "No sessions yet",
                                        "Tap + to start one.",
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
                                            SessionRow(
                                                session = line.session,
                                                host = line.host.name.takeIf { hosts.size > 1 },
                                                depth = line.depth,
                                                current =
                                                    well.chat?.let {
                                                        it.host == line.host &&
                                                            it.path == line.session.path
                                                    } == true,
                                                onClick = {
                                                    onOpen(line.host, line.session.path)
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
                    "New session",
                    Modifier.size(24.dp),
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

private fun LazyListState.raised(head: Int) =
    if (firstVisibleItemIndex > 0) head.toFloat() else firstVisibleItemScrollOffset.toFloat()

private fun PagerState.position() = currentPage + currentPageOffsetFraction

@Composable
private fun Carousel(pager: PagerState, unread: Int, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val size = 92.dp
    Box(
        modifier
            .scrollable(
                pager,
                Orientation.Horizontal,
                reverseDirection = true,
                flingBehavior = PagerDefaults.flingBehavior(pager),
            )
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Page.entries.forEachIndexed { index, shown ->
            val near = { (1f - (pager.position() - index).absoluteValue).coerceIn(0f, 1f) }
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            Box(
                Modifier.offset {
                        IntOffset(((index - pager.position()) * size.toPx()).roundToInt(), 0)
                    }
                    .size(size)
                    .clickable(interactionSource = interaction, indication = null) {
                        scope.launch { pager.animateScrollToPage(index) }
                    }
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
                    shown.label,
                    Modifier.size(lerp(40.dp, 48.dp, near())),
                    tint = MiuixTheme.colorScheme.primary,
                )
                if (shown == Page.Unread && unread > 0)
                    Text(
                        if (unread > 99) "99+" else "$unread",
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
        }
    }
}

private class Section(val period: String, val lines: List<Line>) {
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
            section.period,
            Modifier.weight(1f),
            style = MiuixTheme.textStyles.subtitle,
            color = color,
            maxLines = 1,
        )
        Fleeting(!open) {
            Text("${section.lines.size}", style = MiuixTheme.textStyles.footnote1, color = color)
        }
        Icon(
            Solar.AltArrowRightLinear,
            if (open) "Fold" else "Unfold",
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

@Composable
private fun SessionRow(
    session: Summary,
    host: String?,
    depth: Int,
    current: Boolean,
    onClick: () -> Unit,
) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    BasicComponent(
        insideMargin =
            PaddingValues(
                start = 16.dp + 20.dp * depth.coerceAtMost(3),
                top = 16.dp,
                end = 16.dp,
                bottom = 16.dp,
            ),
        onClick = onClick,
        holdDownState = current,
        endActions = {
            when {
                session.running -> InfiniteProgressIndicator(color = gray, size = 20.dp)
                session.state == State.Failed ->
                    Icon(
                        Solar.DangerTriangleBoldDuotone,
                        "Failed",
                        Modifier.size(22.dp),
                        tint = MiuixTheme.colorScheme.error,
                    )
                session.unread ->
                    Box(
                        Modifier.size(10.dp)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.primary)
                    )
            }
        },
    ) {
        Row {
            if (host != null)
                Text(
                    "$host · ",
                    style = MiuixTheme.textStyles.footnote2,
                    color = gray,
                    maxLines = 1,
                )
            Text(
                tilde(directoryOf(session.path)),
                style = MiuixTheme.textStyles.footnote2,
                color = gray,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
        Text(
            stem(session.path),
            Modifier.padding(top = 2.dp),
            style = MiuixTheme.textStyles.headline1,
            fontWeight = FontWeight.Medium,
        )
        session.last
            ?.takeIf { it.isNotBlank() }
            ?.let {
                Text(
                    it.replace(Whitespace, " ").trim(),
                    Modifier.padding(top = 4.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = gray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
    }
}

private val Whitespace = Regex("\\s+")

@Composable
private fun LazyItemScope.Empty(icon: ImageVector, title: String, text: String) {
    Column(
        Modifier.fillParentMaxHeight(0.6f).fillMaxWidth().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            icon,
            null,
            Modifier.size(72.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            title,
            Modifier.padding(top = 16.dp),
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text,
            Modifier.padding(top = 6.dp),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Trouble(host: String, error: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .padding(16.dp)
    ) {
        Icon(
            Solar.DangerTriangleBoldDuotone,
            null,
            Modifier.size(22.dp),
            tint = MiuixTheme.colorScheme.error,
        )
        Column(Modifier.padding(start = 12.dp)) {
            Text(host, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            Text(
                error,
                Modifier.padding(top = 2.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun HostsButton(
    well: Well,
    backdrop: top.yukonga.miuix.kmp.blur.Backdrop,
    onSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val shown = well.hosts.filter { it.id !in well.hidden }
    val faces = shown.take(4)
    val label =
        when {
            well.hosts.isEmpty() -> "No Hosts"
            shown.isEmpty() -> "No Hosts Selected"
            shown.size == 1 -> shown.single().name
            shown.size > faces.size -> "+${shown.size - faces.size}"
            else -> null
        }
    val anchor = rememberGlassPopupAnchor()
    val button =
        @Composable { modifier: Modifier ->
            GlassFloatingToolbar(
                modifier,
                backdrop = backdrop,
                outSidePadding = PaddingValues(0.dp),
            ) {
                Button(
                    onClick = { open = true },
                    cornerRadius = 24.dp,
                    minHeight = 48.dp,
                    colors = ButtonDefaults.buttonColors(color = Color.Transparent),
                    insideMargin =
                        PaddingValues(
                            start = if (faces.isEmpty()) 18.dp else 10.dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp,
                        ),
                ) {
                    if (faces.isNotEmpty()) AvatarGroup(faces.map { it.icon })
                    if (label != null)
                        Text(
                            label,
                            Modifier.padding(start = if (faces.isEmpty()) 0.dp else 8.dp),
                            style = MiuixTheme.textStyles.body1,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    Icon(
                        Solar.AltArrowDownLinear,
                        null,
                        Modifier.padding(start = 10.dp).size(16.dp),
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    val opener = remember { FocusRequester() }
    button(Modifier.glassPopupAnchor(anchor, cornerRadius = 24.dp).focusRequester(opener))
    Menu { menuBackdrop ->
        GlassIconDropdownMenu(
            show = open,
            onDismissRequest = { open = false },
            modifier = Modifier.modal(open, opener) { open = false },
            anchor = anchor,
            anchorContent = { button(Modifier) },
            backdrop = menuBackdrop,
            horizontalAlignment = Alignment.Start,
            entries =
                listOfNotNull(
                    well.hosts
                        .map { host ->
                            val shown = host.id !in well.hidden
                            DropdownItem(
                                host.name,
                                selected = shown,
                                onClick = { well.show(host, !shown) },
                                icon = { PictogramIcon(host.icon, it.size(24.dp)) },
                            )
                        }
                        .takeIf { it.isNotEmpty() }
                        ?.let(::DropdownEntry),
                    DropdownEntry(
                        listOf(
                            DropdownItem(
                                "Add a Host…",
                                onClick = {
                                    open = false
                                    adding = true
                                },
                            ),
                            DropdownItem(
                                "Settings",
                                onClick = {
                                    open = false
                                    onSettings()
                                },
                            ),
                        )
                    ),
                ),
            collapseOnSelection = false,
        )
    }
    AddHostDialog(adding, well) { adding = false }
}
