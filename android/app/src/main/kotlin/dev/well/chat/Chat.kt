package dev.well.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.Well
import dev.well.baseName
import dev.well.composer.Composer
import dev.well.composer.ComposerState
import dev.well.design.Avatar
import dev.well.design.Heading
import dev.well.design.Menu
import dev.well.design.Mono
import dev.well.design.PictogramIcon
import dev.well.design.Readable
import dev.well.design.Solar
import dev.well.design.TopBar
import dev.well.design.ifEnabled
import dev.well.design.modal
import dev.well.design.readable
import dev.well.home.DirectoryPicker
import dev.well.net.Live
import dev.well.net.State
import dev.well.net.Stream
import dev.well.session.Chat
import dev.well.session.Destination
import dev.well.session.Draft
import dev.well.session.Pending
import dev.well.settings.AddHostDialog
import dev.well.stem
import dev.well.tilde
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.FloatingToolbar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixOverscrollEffect

internal const val CompactPercent = 95
internal const val CompactAt = CompactPercent / 100f

private val Greetings =
    listOf(
        "drop a message down the well",
        "the well is listening",
        "what shall we fish up today?",
        "echo… echo… echo…",
        "well, well, well",
        "deep breath, then ask",
    )

private class Feed {
    val list = LazyListState()
    var follow by mutableStateOf(true)
    val overscroll = MiuixOverscrollEffect()

    suspend fun plunge(fling: FlingBehavior, decay: DecayAnimationSpec<Float>, speed: Float) {
        val reach = decay.calculateTargetValue(0f, speed) / 2
        var ahead = 0f
        list.scroll { ahead = scrollBy(reach) }
        if (list.canScrollForward) list.scrollToItem(list.layoutInfo.totalItemsCount - 1)
        // Run the fling around the overscroll: MiuixOverscrollEffect would brake it mid-fling.
        var left = 0f
        list.scroll {
            scrollBy(-ahead)
            left = with(fling) { performFling(speed) }
        }
        overscroll.applyToFling(Velocity(0f, -left)) { Velocity.Zero }
    }
}

private class Arrival(val from: Chat, val to: Draft, val feed: Feed) {
    val progress = Animatable(0f)
}

private val Rise = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)

@Composable
fun SessionPage(
    well: Well,
    composer: ComposerState,
    onMenu: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    val chat = well.chat
    val draft = well.draft
    val backdrop = rememberLayerBackdrop()
    val feed = remember(chat) { Feed() }
    val fling = ScrollableDefaults.flingBehavior()
    val decay = rememberSplineBasedDecay<Float>()
    val plunge = with(LocalDensity.current) { 4000.dp.toPx() }
    var sheet by remember(chat ?: draft) { mutableStateOf<String?>(null) }
    val opener = remember { FocusRequester() }
    val onTop by remember(feed) { derivedStateOf { feed.list.canScrollBackward } }
    val behind by remember(feed) { derivedStateOf { feed.list.canScrollForward } }
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val window = LocalWindowInfo.current.containerSize
    var arrival by remember { mutableStateOf<Arrival?>(null) }
    val moving = arrival?.takeIf { chat == null && it.to == draft }
    val pages = listOfNotNull<Destination>(moving?.from, chat ?: draft)
    fun rise(page: Destination): Float {
        val progress = moving?.progress?.value?.coerceAtMost(1f) ?: return 0f
        return if (page == moving.to) progress - 1f else progress
    }
    fun newSession(from: Chat, speed: Float) {
        well.newChat(from.host, from.dir)
        well.draft?.let { to ->
            val next = Arrival(from, to, feed)
            arrival = next
            scope.launch {
                next.progress.animateTo(1f, Rise, speed / window.height)
                if (arrival == next) arrival = null
            }
        }
    }
    val go = { move: Move ->
        if (move.path != null) well.open(move.host, move.path)
        else well.newChat(move.host, move.dir)
        if (move.text.isNotEmpty()) composer.input(move.text)
    }

    Scaffold(
        topBar = {
            TopBar(
                backdrop,
                scrolled = onTop,
                navigation = {
                    GlassIconButton(onClick = onMenu) {
                        Icon(
                            Solar.PanelLeftLinear,
                            "Sessions",
                            Modifier.size(24.dp),
                            tint = colors.onSurface,
                        )
                    }
                },
                actions = {
                    when {
                        chat != null ->
                            GlassIconButton(
                                onClick = { sheet = "info" },
                                modifier = Modifier.focusRequester(opener),
                            ) {
                                Avatar(
                                    chat.path,
                                    size = GlassTopAppBarDefaults.ButtonSize - 6.dp,
                                    ring = chat.fullness(),
                                    ringMark = CompactAt,
                                )
                            }
                    }
                },
            ) {
                var bottom by remember { mutableFloatStateOf(0f) }
                Box(
                    Modifier.onPlaced { bottom = it.boundsInWindow().bottom },
                    contentAlignment = Alignment.Center,
                ) {
                    if (pages.isEmpty()) Heading("New session")
                    for (page in pages) {
                        key(page) {
                            Box(
                                Modifier.graphicsLayer {
                                    val rise = rise(page)
                                    if (page == moving?.to) {
                                        translationY = -window.height * rise
                                    } else {
                                        translationY = -bottom * rise
                                        alpha = 1f - rise
                                        scaleX = 1f - 0.06f * rise
                                        scaleY = scaleX
                                    }
                                }
                            ) {
                                when (page) {
                                    is Chat -> Heading(stem(page.path), page.status())
                                    is Draft -> Heading("New session", tilde(page.dir))
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            val destination = chat ?: draft ?: return@Scaffold
            Composer(
                composer,
                well,
                destination,
                backdrop,
                onStop = { chat?.let { well.launch { it.stop() } } },
                stopping = chat?.stopping == true,
                modifier =
                    Modifier.windowInsetsPadding(
                            WindowInsets.navigationBars.union(WindowInsets.ime)
                        )
                        .padding(bottom = 8.dp)
                        .readable(),
            )
        },
        floatingActionButton = {
            // Let the button fade itself; a fading layer here would clip off its shadow.
            AnimatedVisibility(
                chat != null && !feed.follow && behind,
                enter = scaleIn(),
                exit = scaleOut(),
            ) {
                val shown by transition.animateFloat {
                    if (it == EnterExitState.Visible) 1f else 0f
                }
                GlassIconButton(
                    onClick = { scope.launch { feed.plunge(fling, decay, plunge) } },
                    backdrop = backdrop,
                    modifier = Modifier.padding(end = 4.dp),
                    surfaceAlpha = shown,
                ) {
                    Icon(
                        Solar.AltArrowDownLinear,
                        "Jump to the end",
                        Modifier.size(24.dp),
                        tint = colors.onSurface.copy(alpha = shown),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(colors.surface)) {
            if (pages.isEmpty()) Hostless { adding = true }
            for (page in pages) {
                key(page) {
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer {
                                if (page == moving?.to) translationY = -size.height * rise(page)
                            }
                            .background(colors.surface)
                    ) {
                        when (page) {
                            is Chat ->
                                Messages(
                                    well,
                                    page,
                                    composer,
                                    if (page == moving?.from) moving.feed else feed,
                                    padding,
                                    go,
                                    onNewSession = { speed -> newSession(page, speed) },
                                )
                            is Draft ->
                                Welcome(
                                    well,
                                    page,
                                    opener,
                                    onPick = { sheet = "directory" },
                                    onAddHost = { adding = true },
                                )
                        }
                    }
                }
            }
        }
    }
    AddHostDialog(adding, well) { adding = false }
    if (chat != null) {
        InfoSheet(
            sheet == "info",
            chat,
            well,
            opener,
            onTree = { sheet = "tree" },
            onDismiss = { sheet = null },
        )
        TreeSheet(sheet == "tree", chat, well, opener, onMove = go, onDismiss = { sheet = null })
    } else if (draft != null) {
        DirectoryPicker(
            sheet == "directory",
            well,
            draft.host,
            draft.dir,
            opener,
            onPick = { draft.dir = it },
            onDismiss = { sheet = null },
        )
    }
}

private fun Chat.fullness(): Float? {
    val used = usage?.context ?: return null
    val window = settings.context?.takeIf { it > 0 } ?: return null
    return used.toFloat() / window
}

private fun Chat.status(): String =
    when {
        !connected -> "connecting…"
        stopping -> "stopping…"
        running -> activity(live)
        state == State.Owed -> "interrupted"
        else ->
            listOfNotNull(settings.model, settings.effort).joinToString(" · ").ifEmpty {
                tilde(dir)
            }
    }

private fun activity(live: List<Live>): String {
    val last = live.lastOrNull() ?: return "waiting…"
    val tool = last.name.ifEmpty { "a call" }
    return when (last.kind) {
        Stream.Thought -> "thinking…"
        Stream.Agent -> "writing…"
        Stream.Call -> "writing $tool…"
        Stream.Output -> "running $tool…"
    }
}

@Composable
private fun Welcome(
    well: Well,
    draft: Draft,
    picker: FocusRequester,
    onPick: () -> Unit,
    onAddHost: () -> Unit,
) {
    val greeting = remember { Greetings.random() }
    var hosts by remember { mutableStateOf(false) }
    val hostsOpener = remember { FocusRequester() }
    Column(
        Modifier.readable().fillMaxHeight().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("well", style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
        Text(
            greeting,
            style = MiuixTheme.textStyles.title1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val anchor = rememberGlassPopupAnchor()
            Chip(
                draft.host.name,
                Solar.AltArrowDownLinear,
                Modifier.glassPopupAnchor(anchor, cornerRadius = 20.dp).focusRequester(hostsOpener),
            ) {
                hosts = true
            }
            Menu { backdrop ->
                GlassIconDropdownMenu(
                    show = hosts,
                    onDismissRequest = { hosts = false },
                    modifier = Modifier.modal(hosts, hostsOpener) { hosts = false },
                    anchor = anchor,
                    anchorContent = { Chip(draft.host.name, Solar.AltArrowDownLinear) {} },
                    backdrop = backdrop,
                    horizontalAlignment = Alignment.Start,
                    entries =
                        listOf(
                            DropdownEntry(
                                well.hosts.map {
                                    DropdownItem(
                                        it.name,
                                        selected = it == draft.host,
                                        onClick = { draft.move(it) },
                                        icon = { modifier ->
                                            PictogramIcon(it.icon, modifier.size(24.dp))
                                        },
                                    )
                                }
                            ),
                            DropdownEntry(
                                listOf(
                                    DropdownItem(
                                        "Add a Host…",
                                        onClick = {
                                            hosts = false
                                            onAddHost()
                                        },
                                    )
                                )
                            ),
                        ),
                )
            }
            Chip(
                baseName(tilde(draft.dir)),
                Solar.AltArrowRightLinear,
                Modifier.focusRequester(picker),
                enabled = draft.host.error == null,
                onClick = onPick,
            )
        }
    }
}

@Composable
private fun Chip(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.ifEnabled(enabled)
    FloatingToolbar(modifier, cornerRadius = 20.dp, outSidePadding = PaddingValues(0.dp)) {
        Button(
            onClick = onClick,
            enabled = enabled,
            cornerRadius = 20.dp,
            minHeight = 36.dp,
            colors = ButtonDefaults.buttonColors(color = Color.Transparent),
            insideMargin = PaddingValues(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(text, fontFamily = Mono, fontSize = 14.sp, color = tint, maxLines = 1)
            Icon(icon, null, Modifier.padding(start = 8.dp).size(14.dp), tint = tint)
        }
    }
}

@Composable
private fun Hostless(onAddHost: () -> Unit) {
    Column(
        Modifier.readable().fillMaxHeight().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("well", style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
        Text(
            "Run well-serve on an address only you can reach, such as your machine's on Tailscale, and add it as a host.",
            Modifier.padding(top = 8.dp),
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        TextButton("Add a Host", onClick = onAddHost, modifier = Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun Messages(
    well: Well,
    chat: Chat,
    composer: ComposerState,
    feed: Feed,
    padding: PaddingValues,
    go: (Move) -> Unit,
    onNewSession: (speed: Float) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val release by rememberUpdatedState(onNewSession)
    val pull =
        remember(chat) {
            with(density) {
                PullToNew(
                    scope,
                    threshold = 120.dp.toPx(),
                    travel = 360.dp.toPx(),
                    speed = 1600.dp.toPx(),
                    onArmed = { armed ->
                        if (armed) {
                            haptics.performHapticFeedback(
                                HapticFeedbackType.GestureThresholdActivate
                            )
                        }
                    },
                    onRelease = { speed ->
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        release(speed)
                    },
                )
            }
        }
    val expanded = remember(chat) { mutableStateMapOf<String, Boolean>() }
    val list = feed.list
    LaunchedEffect(composer.sent) { feed.follow = true }
    LaunchedEffect(list) {
        launch {
            snapshotFlow { list.isScrollInProgress && list.canScrollForward }
                .collect { away -> if (away) feed.follow = false }
        }
        snapshotFlow { list.isScrollInProgress }
            .collect { scrolling -> if (!scrolling) feed.follow = !list.canScrollForward }
    }
    val rows = chat.rows + chat.queued.map(::Pending)
    val error = chat.error?.takeIf { !chat.connected }
    val keep = feed.follow
    SideEffect { if (keep && !list.isScrollInProgress) list.requestScrollToItem(rows.size + 1) }

    val actions =
        Actions(
            session = chat.path,
            expanded = expanded,
            onExpand = { feed.follow = false },
            onOpen = { well.open(chat.host, it) },
            onCopy = well.platform::copy,
            onEdit = { said -> well.launch { go(chat.host.move(chat.path, said.end, chat.dir)) } },
            onBranch = { reply ->
                val end = reply.end ?: return@Actions
                well.launch { go(chat.host.move(chat.path, end, chat.dir)) }
            },
            onRecall = { pending ->
                well.launch {
                    val text = chat.recall(pending.entry)
                    if (text == null) well.toast("A runner took it already")
                    else composer.restore(text)
                }
            },
        )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sides = 8.dp + ((maxWidth - Readable) / 2).coerceAtLeast(0.dp)
        LazyColumn(
            state = list,
            overscrollEffect = feed.overscroll,
            modifier =
                Modifier.fillMaxSize().then(pull.modifier).graphicsLayer {
                    val gone = (pull.flight / pull.travel).coerceIn(0f, 1f)
                    translationY = -(pull.offset + pull.flight)
                    alpha = 1f - gone
                    scaleX = 1f - 0.06f * gone
                    scaleY = scaleX
                },
            contentPadding =
                PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 8.dp,
                    start = sides,
                    end = sides,
                ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(
                rows,
                key = { _, row -> row.key },
                contentType = { _, row -> row::class },
            ) { i, row ->
                RowView(row, tail = side(rows.getOrNull(i + 1)) != side(row), actions)
            }
            item(key = "error") {
                if (error != null) {
                    Text(
                        error,
                        Modifier.padding(16.dp),
                        color = MiuixTheme.colorScheme.error,
                        style = MiuixTheme.textStyles.footnote1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            item(key = "end") { Spacer(Modifier.height(1.dp)) }
        }
        PullIndicator(
            pull,
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = padding.calculateBottomPadding() + 16.dp),
        )
    }
}
