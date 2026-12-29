package computer.bake.well.home

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.withoutVisualEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import computer.bake.well.R
import computer.bake.well.design.Empty
import computer.bake.well.design.Solar
import computer.bake.well.design.Trouble
import computer.bake.well.design.backdrop
import computer.bake.well.model.Host
import computer.bake.well.model.Target
import computer.bake.well.model.Well
import computer.bake.well.net.Summary
import computer.bake.well.settings.ConfirmDialog
import computer.bake.well.settings.IconSheet
import computer.bake.well.text.directoryOf
import computer.bake.well.text.stem
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val CardRadius = 20.dp

private enum class Vacancy(
    val icon: ImageVector,
    @param:StringRes val title: Int,
    @param:StringRes val hint: Int,
) {
    Hosts(Solar.Server2BoldDuotone, R.string.empty_hosts, R.string.empty_hosts_sidebar_hint),
    Shown(Solar.Server2BoldDuotone, R.string.empty_selection, R.string.empty_selection_hint),
    Unread(Solar.CupHotBoldDuotone, R.string.empty_unread, R.string.empty_unread_hint),
    Sessions(Solar.ChatRoundDotsBoldDuotone, R.string.empty_sessions, R.string.empty_sessions_hint),
}

private class Removal(val targets: List<Target>, val opener: FocusRequester) {
    val nested = targets.any { target ->
        target.host.sessions.orEmpty().any { Target(target.host, it.path) in target }
    }
}

@Composable
fun Sidebar(
    well: Well,
    open: Boolean,
    onOpen: (Host, String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState { Page.entries.size }
    val lists = remember { Page.entries.map { LazyListState() } }
    val list = lists[pager.currentPage]
    val pull = rememberOverscrollEffect()
    val pulled = remember(pull) { pull?.withoutVisualEffect() }
    val hosts by remember(well) { derivedStateOf { well.hosts.filter { it.id !in well.hidden } } }
    val pages =
        remember(well) {
            Page.entries.map { page -> derivedStateOf { sections(hosts, page) } }
        }
    val folded = remember { mutableStateMapOf<String, Boolean>() }
    val backdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    var bar by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Pair<Host, Summary>?>(null) }
    var picking by remember { mutableStateOf(false) }
    var pickedBottom by remember { mutableFloatStateOf(0f) }
    var opener by remember { mutableStateOf<FocusRequester?>(null) }
    val half = LocalWindowInfo.current.containerSize.height / 2
    val covered =
        if (picking) (pickedBottom + with(density) { 12.dp.toPx() } - half).coerceAtLeast(0f)
        else 0f
    val lift by animateFloatAsState(covered)
    var removal by remember { mutableStateOf<Removal?>(null) }
    var removing by remember { mutableStateOf(false) }
    val remove = { targets: List<Target>, from: FocusRequester ->
        removal = Removal(targets, from)
        removing = true
    }
    var selection by remember { mutableStateOf<Set<Target>?>(null) }
    LaunchedEffect(open) { if (!open) selection = null }
    if (selection != null) BackHandler { selection = null }

    Box(modifier.fillMaxSize()) {
        val sides = Modifier.padding(horizontal = 16.dp)
        val top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
        Box(
            Modifier.fillMaxSize()
                .layerBackdrop(backdrop)
                .background(MiuixTheme.colorScheme.backdrop)
                .offset { IntOffset(0, -lift.roundToInt()) }
                .overscroll(pull)
        ) {
            // Declared before the lists so Tab reaches it first; zIndex keeps it drawn on top.
            Carousel(
                pager,
                hosts.sumOf { host -> host.sessions.orEmpty().count { it.ready } },
                onReadAll = { hosts.forEach { well.launch { it.read(it.sessions.orEmpty()) } } },
                Modifier.zIndex(1f)
                    .padding(top = top)
                    .offset {
                        val raised = lists.raised(pager.position(), CarouselHeight.toPx())
                        IntOffset(0, -raised.roundToInt())
                    }
                    .scrollable(list, Orientation.Vertical, pull, reverseDirection = true),
            )
            HorizontalPager(
                pager,
                Modifier.fillMaxSize(),
                beyondViewportPageCount = Page.entries.lastIndex,
                overscrollEffect = null,
            ) { index ->
                val page = Page.entries[index]
                val sections by pages[index]
                LazyColumn(
                    state = lists[index],
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        PaddingValues(top = top, bottom = with(density) { bar.toDp() }),
                    overscrollEffect = pulled,
                ) {
                    item(key = "carousel") { Spacer(Modifier.height(CarouselHeight)) }
                    hosts.forEach { host ->
                        val error = host.error ?: return@forEach
                        item(key = "error.${host.id}") {
                            Trouble(
                                host.name,
                                error.read(),
                                sides.padding(bottom = 8.dp),
                                MiuixTheme.colorScheme.surface,
                            )
                        }
                    }
                    val vacancy =
                        when {
                            well.hosts.isEmpty() -> Vacancy.Hosts
                            hosts.isEmpty() -> Vacancy.Shown
                            sections.isNotEmpty() || hosts.all { it.sessions == null } -> null
                            page == Page.Unread -> Vacancy.Unread
                            else -> Vacancy.Sessions
                        }
                    if (vacancy != null)
                        item(key = "empty.$vacancy") {
                            Empty(
                                vacancy.icon,
                                stringResource(vacancy.title),
                                stringResource(vacancy.hint),
                                Modifier.fillParentMaxHeight(0.6f),
                            )
                        }
                    sections.forEach { section ->
                        val fold = "$page.${section.period}"
                        val unfolded =
                            folded[fold]?.not() ?: (page == Page.Unread || section.recent)
                        item(key = "section.$fold", contentType = Section::class) {
                            SectionHeader(
                                section,
                                unfolded,
                                onToggle = { folded[fold] = unfolded },
                                modifier = sides,
                            )
                        }
                        item(key = "lines.$fold", contentType = Line::class) {
                            AnimatedVisibility(
                                unfolded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                                modifier =
                                    sides
                                        .clip(RoundedCornerShape(CardRadius))
                                        .background(MiuixTheme.colorScheme.surface),
                            ) {
                                Column {
                                    section.lines.forEachIndexed { i, line ->
                                        key(line.target) {
                                            val (host, session) = line.host to line.session
                                            val target = line.target
                                            val current =
                                                well.chat?.let { Target(it.host, it.path) } ==
                                                    target
                                            val chosen = selection?.contains(target)
                                            val shape =
                                                cardSlice(
                                                    first = i == 0,
                                                    last = i == section.lines.lastIndex,
                                                )
                                            val click = {
                                                when (val before = selection) {
                                                    null -> onOpen(host, session.path)
                                                    else ->
                                                        selection =
                                                            if (target in before) before - target
                                                            else before + target
                                                }
                                            }
                                            val select = { selection = setOf(target) }
                                            val delete = { row: FocusRequester ->
                                                remove(listOf(target), row)
                                            }
                                            if (line.depth > 0)
                                                SubagentRow(
                                                    session,
                                                    line.depth,
                                                    current,
                                                    chosen,
                                                    shape,
                                                    onClick = click,
                                                    onSelect = select,
                                                    onDelete = delete,
                                                )
                                            else
                                                SessionRow(
                                                    session,
                                                    host,
                                                    named = hosts.size > 1,
                                                    current = current,
                                                    chosen = chosen,
                                                    shape = shape,
                                                    onClick = click,
                                                    onSelect = select,
                                                    onChangeIcon = { row, bottom ->
                                                        opener = row
                                                        picked = host to session
                                                        pickedBottom = bottom
                                                        picking = true
                                                    },
                                                    onDelete = delete,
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
        val behind = MiuixTheme.colorScheme.backdrop
        val shade = remember(behind) { GlassTopAppBarDefaults.bandBrush(behind) }
        val band by
            animateFloatAsState(
                if (list.canScrollBackward || covered > 0f) 1f else 0f,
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
        Crossfade(
            selection != null,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { bar = it.height },
        ) { selecting ->
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    val lines = pages[pager.currentPage].value.flatMap { it.lines }
                    val chosen = lines.filter { it.target in selection.orEmpty() }
                    val all = lines.isNotEmpty() && chosen.size == lines.size
                    SelectionBar(
                        chosen,
                        all,
                        backdrop,
                        onCancel = { selection = null },
                        onToggleAll = {
                            selection =
                                if (all) emptySet() else lines.mapTo(HashSet()) { it.target }
                        },
                        onRead = {
                            chosen.groupBy({ it.host }, { it.session }).forEach { (host, sessions)
                                ->
                                well.launch { host.read(sessions) }
                            }
                            selection = null
                        },
                        onDelete = { from -> remove(chosen.map { it.target }, from) },
                    )
                } else {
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
        }
    }
    picked?.let { (host, session) ->
        IconSheet(
            picking,
            opener,
            picture(host.sessions?.find { it.path == session.path } ?: session),
            height = with(density) { half.toDp() },
            onPick = { well.launch { host.depict(directoryOf(session.path), it) } },
        ) {
            picking = false
        }
    }
    removal?.let {
        val targets = it.targets
        ConfirmDialog(
            removing,
            it.opener,
            targets.singleOrNull()?.let { only ->
                stringResource(R.string.delete_named, stem(only.path))
            } ?: pluralStringResource(R.plurals.delete_sessions, targets.size, targets.size),
            stringResource(R.string.delete),
            onDismiss = { removing = false },
            onConfirm = {
                well.delete(targets)
                selection = null
            },
            summary =
                stringResource(
                    if (it.nested) R.string.delete_session_nested_summary
                    else R.string.delete_session_summary
                ),
        )
    }
}

private fun List<LazyListState>.raised(position: Float, head: Float): Float {
    val from = position.toInt()
    val to = (from + 1).coerceAtMost(lastIndex)
    return lerp(this[from].raised(head), this[to].raised(head), position - from)
}

private fun LazyListState.raised(head: Float) =
    if (firstVisibleItemIndex > 0) head else firstVisibleItemScrollOffset.toFloat()

private fun cardSlice(first: Boolean, last: Boolean): Shape {
    val top = if (first) CardRadius else 0.dp
    val bottom = if (last) CardRadius else 0.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}
