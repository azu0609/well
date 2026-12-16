package dev.well.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import dev.well.Host
import dev.well.Well
import dev.well.design.Menu
import dev.well.design.MenuHost
import dev.well.design.Solar
import dev.well.directoryOf
import dev.well.net.State
import dev.well.net.Summary
import dev.well.parentOf
import dev.well.stem
import dev.well.tilde
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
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

private enum class Filter(
    val icon: ImageVector,
    val tint: @Composable () -> Color,
    val label: String,
    val keep: (Summary) -> Boolean,
) {
    All(Solar.MailboxBoldDuotone, { MiuixTheme.colorScheme.primary }, "All", { true }),
    Running(
        Solar.LoaderBold,
        { MiuixTheme.colorScheme.onSurfaceVariantSummary },
        "In Progress",
        { it.running },
    ),
    Failed(
        Solar.DangerTriangleBoldDuotone,
        { MiuixTheme.colorScheme.error },
        "Failed",
        { it.state == State.Failed },
    ),
    Idle(
        Solar.CheckCircleLineDuotone,
        { MiuixTheme.colorScheme.primary },
        "Idle",
        { !it.running && it.state == State.Idle },
    ),
}

@Composable
fun Sidebar(
    well: Well,
    onOpen: (Host, String) -> Unit,
    onNew: (Host?) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState { Filter.entries.size }
    val filter = Filter.entries[pager.currentPage]
    val hosts = well.hosts.filter { it.id !in well.hidden }
    val backdrop = rememberLayerBackdrop()
    val list = rememberLazyListState()
    var bar by remember { mutableIntStateOf(0) }

    MenuHost(backdrop, modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            val sides = Modifier.padding(horizontal = 16.dp)
            LazyColumn(
                state = list,
                modifier =
                    Modifier.fillMaxSize()
                        .layerBackdrop(backdrop)
                        .background(MiuixTheme.colorScheme.surface),
                contentPadding =
                    PaddingValues(
                        top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding(),
                        bottom = with(LocalDensity.current) { bar.toDp() },
                    ),
            ) {
                item(key = "carousel") { Carousel(pager) }
                if (hosts.isEmpty()) {
                    item {
                        Empty(
                            if (well.hosts.isEmpty()) "No hosts yet. Add one in the settings."
                            else "No hosts selected.",
                            sides,
                        )
                    }
                }
                hosts.forEach { host ->
                    val sessions = nested(host.sessions.orEmpty().filter(filter.keep))
                    item(key = "header.${host.id}") {
                        HostHeader(host, onNew = { onNew(host) }, modifier = sides)
                    }
                    val error = host.error
                    when {
                        error != null ->
                            item(key = "empty.${host.id}") { Empty(error, sides, rounded = true) }
                        host.sessions == null -> {}
                        sessions.isEmpty() ->
                            item(key = "empty.${host.id}") {
                                Empty(
                                    if (filter == Filter.All) "No sessions yet."
                                    else "Nothing ${filter.label.lowercase()}.",
                                    sides,
                                    rounded = true,
                                )
                            }
                        else ->
                            itemsIndexed(
                                sessions,
                                key = { _, (session, _) -> "${host.id}:${session.path}" },
                            ) { index, (session, depth) ->
                                SessionRow(
                                    session = session,
                                    depth = depth,
                                    first = index == 0,
                                    last = index == sessions.lastIndex,
                                    current =
                                        well.chat?.let {
                                            it.host == host && it.path == session.path
                                        } == true,
                                    onClick = { onOpen(host, session.path) },
                                    modifier = sides,
                                )
                            }
                    }
                }
            }
            // As the glass top bar has it, once there's something under it.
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
                GlassIconButton(onClick = { onNew(null) }, backdrop = backdrop, size = 48.dp) {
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
}

@Composable
private fun Carousel(pager: PagerState) {
    val scope = rememberCoroutineScope()
    val settle = remember { spring<Float>(dampingRatio = 0.68f, stiffness = 320f) }
    // The pager clips to its height, so it's given room for the selected fill's shadow out of the
    // padding around it.
    val room = 12.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 24.dp - room, bottom = 12.dp - room)) {
        val page = 92.dp
        HorizontalPager(
            state = pager,
            pageSize = PageSize.Fixed(page),
            contentPadding = PaddingValues(horizontal = (maxWidth - page) / 2),
            flingBehavior =
                PagerDefaults.flingBehavior(
                    state = pager,
                    pagerSnapDistance = PagerSnapDistance.atMost(Filter.entries.size),
                    snapAnimationSpec = settle,
                ),
            modifier = Modifier.fillMaxWidth().height(page + room * 2),
        ) { index ->
            val filter = Filter.entries[index]
            // How close the page is to the middle, 0 to 1.
            val near = {
                val distance =
                    ((pager.currentPage - index) + pager.currentPageOffsetFraction).absoluteValue
                (1f - distance).coerceIn(0f, 1f)
            }
            Box(
                Modifier.size(page)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        scope.launch { pager.animateScrollToPage(index, animationSpec = settle) }
                    }
                    .graphicsLayer {
                        scaleX = 0.75f + 0.25f * near()
                        scaleY = scaleX
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.requiredSize(88.dp)
                        .graphicsLayer { alpha = near() }
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.surfaceContainer)
                )
                Icon(
                    filter.icon,
                    filter.label,
                    Modifier.size(lerp(40.dp, 48.dp, near())),
                    tint = filter.tint(),
                )
            }
        }
    }
}

@Composable
private fun HostHeader(host: Host, onNew: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            host.name,
            Modifier.weight(1f),
            style = MiuixTheme.textStyles.subtitle,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onNew, minWidth = 32.dp, minHeight = 32.dp) {
            Icon(
                Solar.AddLinear,
                "New session on ${host.name}",
                Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

// Each session, then its children beneath it, with how deep each sits. A child is a session in the
// directory named after another, as well(5) has it; one whose parent isn't listed, as when
// filtered out, stands on its own.
private fun nested(sessions: List<Summary>): List<Pair<Summary, Int>> {
    val listed = sessions.mapTo(HashSet()) { it.path }
    fun parent(session: Summary): String? {
        val folder = parentOf(session.path)
        if ("/.well/" !in "$folder/") return null
        val inside = "$folder.well"
        val beside = "${directoryOf(session.path)}/${stem(folder)}.well"
        return listOf(inside, beside).firstOrNull { it in listed }
    }
    val children = sessions.groupBy(::parent)
    val nested = mutableListOf<Pair<Summary, Int>>()
    fun visit(session: Summary, depth: Int) {
        nested += session to depth
        children[session.path].orEmpty().forEach { visit(it, depth + 1) }
    }
    children[null].orEmpty().forEach { visit(it, 0) }
    return nested
}

@Composable
private fun SessionRow(
    session: Summary,
    depth: Int,
    first: Boolean,
    last: Boolean,
    current: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val corner = 20.dp
    val shape =
        RoundedCornerShape(
            topStart = if (first) corner else 0.dp,
            topEnd = if (first) corner else 0.dp,
            bottomStart = if (last) corner else 0.dp,
            bottomEnd = if (last) corner else 0.dp,
        )
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    BasicComponent(
        modifier = modifier.clip(shape).background(MiuixTheme.colorScheme.surfaceContainer),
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
            }
        },
    ) {
        Text(
            tilde(directoryOf(session.path)),
            style = MiuixTheme.textStyles.footnote2,
            color = gray,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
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
private fun Empty(text: String, modifier: Modifier = Modifier, rounded: Boolean = false) {
    Text(
        text,
        modifier
            .fillMaxWidth()
            .then(
                if (rounded)
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(MiuixTheme.colorScheme.surfaceContainer)
                else Modifier
            )
            .padding(16.dp),
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        textAlign = if (rounded) TextAlign.Start else TextAlign.Center,
    )
}

@Composable
private fun HostsButton(
    well: Well,
    backdrop: top.yukonga.miuix.kmp.blur.Backdrop,
    onSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val shown = well.hosts.filter { it.id !in well.hidden }
    val label =
        when {
            well.hosts.isEmpty() -> "Add a Host"
            shown.size == 1 -> shown.single().name
            shown.isEmpty() -> "No Hosts Selected"
            else -> "${shown.size} Hosts Selected"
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
                    onClick = { if (well.hosts.isEmpty()) onSettings() else open = true },
                    cornerRadius = 24.dp,
                    minHeight = 48.dp,
                    colors = ButtonDefaults.buttonColors(color = Color.Transparent),
                    insideMargin =
                        PaddingValues(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                ) {
                    Text(
                        label,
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
    button(Modifier.glassPopupAnchor(anchor, cornerRadius = 24.dp))
    Menu { menuBackdrop ->
        GlassIconDropdownMenu(
            show = open,
            onDismissRequest = { open = false },
            anchor = anchor,
            anchorContent = { button(Modifier) },
            backdrop = menuBackdrop,
            horizontalAlignment = Alignment.Start,
            entries =
                listOf(
                    DropdownEntry(
                        well.hosts.map { host ->
                            val shown = host.id !in well.hidden
                            DropdownItem(
                                host.name,
                                selected = shown,
                                onClick = { well.show(host, !shown) },
                            )
                        }
                    ),
                    DropdownEntry(
                        listOf(
                            DropdownItem(
                                "Settings",
                                onClick = {
                                    open = false
                                    onSettings()
                                },
                            )
                        )
                    ),
                ),
            collapseOnSelection = false,
        )
    }
}
