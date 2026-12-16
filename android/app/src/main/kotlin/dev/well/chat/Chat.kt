package dev.well.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.Well
import dev.well.baseName
import dev.well.composer.Composer
import dev.well.composer.ComposerState
import dev.well.design.Avatar
import dev.well.design.Menu
import dev.well.design.MenuHost
import dev.well.design.Mono
import dev.well.design.Solar
import dev.well.home.DirectoryPicker
import dev.well.net.Live
import dev.well.net.State
import dev.well.net.Stream
import dev.well.session.Chat
import dev.well.session.Draft
import dev.well.session.Pending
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
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val Greetings =
    listOf(
        "drop a message down the well",
        "the well is listening",
        "what shall we fish up today?",
        "echo… echo… echo…",
        "well, well, well",
        "deep breath, then ask",
    )

// The session shown, or the draft of the next, with the composer under it.
@Composable
fun SessionPage(well: Well, composer: ComposerState, onMenu: () -> Unit, onSettings: () -> Unit) {
    val chat = well.chat
    val draft = well.draft
    val backdrop = rememberLayerBackdrop()
    val list = remember(chat) { LazyListState() }
    // Whether the list keeps to its end as the session grows.
    val follow = remember(chat) { mutableStateOf(true) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val onTop by remember(list) { derivedStateOf { list.canScrollBackward } }
    val behind by remember(list) { derivedStateOf { list.canScrollForward } }
    val colors = MiuixTheme.colorScheme
    // Where well-tree's moves lead: a session, or a draft, with the message to send again.
    val go = { move: Move ->
        if (move.path != null) well.open(move.host, move.path)
        else well.newChat(move.host, move.dir)
        if (move.text.isNotEmpty()) composer.field.setTextAndPlaceCursorAtEnd(move.text)
    }

    MenuHost(backdrop) {
        Scaffold(
            topBar = {
                GlassTopAppBar(
                    title = chat?.let { stem(it.path) } ?: "New session",
                    subtitle = chat?.status() ?: draft?.let { tilde(it.dir) }.orEmpty(),
                    isContentScrolled = onTop,
                    expandable = false,
                    progressiveBlur = true,
                    backdrop = backdrop,
                    navigationIcon = {
                        GlassIconButton(onClick = onMenu) {
                            Icon(
                                Solar.HamburgerMenuLineDuotone,
                                "Sessions",
                                Modifier.size(24.dp),
                                tint = colors.onSurface,
                            )
                        }
                    },
                    actions = {
                        when {
                            chat != null ->
                                GlassIconButton(onClick = { sheet = "info" }) {
                                    Avatar(
                                        chat.path,
                                        size = GlassTopAppBarDefaults.ButtonSize - 6.dp,
                                    )
                                }
                        }
                    },
                )
            },
            bottomBar = {
                val destination = chat ?: draft ?: return@Scaffold
                Composer(
                    composer,
                    well,
                    destination,
                    backdrop,
                    send = { message ->
                        if (chat != null) chat.send(message)
                        else if (draft != null) well.open(draft.host, draft.begin(message))
                    },
                    onStop = { chat?.let { well.launch { it.stop() } } },
                    stopping = chat?.stopping == true,
                    modifier =
                        Modifier.windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.ime)
                            )
                            .padding(bottom = 8.dp),
                )
            },
            floatingActionButton = {
                // Faded by the button itself: a fading layer is drawn offscreen, cut to the
                // button's
                // bounds, and the shadow around it with them.
                AnimatedVisibility(
                    chat != null && !follow.value && behind,
                    enter = scaleIn(),
                    exit = scaleOut(),
                ) {
                    val shown by transition.animateFloat {
                        if (it == EnterExitState.Visible) 1f else 0f
                    }
                    GlassIconButton(
                        onClick = { follow.value = true },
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
                when {
                    chat != null -> Messages(well, chat, composer, list, follow, padding, go)
                    draft != null ->
                        Welcome(
                            well,
                            draft,
                            onPick = { sheet = "directory" },
                            onSettings = onSettings,
                        )
                    else -> Hostless(onSettings)
                }
            }
        }
    }
    if (chat != null) {
        InfoSheet(
            sheet == "info",
            chat,
            well,
            backdrop,
            onTree = { sheet = "tree" },
            onDismiss = { sheet = null },
        )
        TreeSheet(sheet == "tree", chat, well, backdrop, onMove = go, onDismiss = { sheet = null })
    } else if (draft != null) {
        DirectoryPicker(
            sheet == "directory",
            well,
            draft.host,
            draft.dir,
            backdrop,
            onPick = { draft.dir = it },
            onDismiss = { sheet = null },
        )
    }
}

// As well-tui's status line has it.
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

private fun activity(live: List<Live>): String =
    when (live.lastOrNull()?.kind) {
        null -> "waiting…"
        Stream.Thought -> "thinking…"
        Stream.Agent -> "writing…"
        Stream.Call -> "writing a command…"
        Stream.Output -> "running a command…"
    }

@Composable
private fun Welcome(well: Well, draft: Draft, onPick: () -> Unit, onSettings: () -> Unit) {
    val greeting = remember { Greetings.random() }
    var hosts by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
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
                Modifier.glassPopupAnchor(anchor, cornerRadius = 20.dp),
            ) {
                hosts = true
            }
            Menu { backdrop ->
                GlassIconDropdownMenu(
                    show = hosts,
                    onDismissRequest = { hosts = false },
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
                                    )
                                }
                            ),
                            DropdownEntry(
                                listOf(DropdownItem("Add a Host…", onClick = onSettings))
                            ),
                        ),
                )
            }
            Chip(baseName(tilde(draft.dir)), Solar.AltArrowRightLinear, onClick = onPick)
        }
    }
}

@Composable
private fun Chip(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
    FloatingToolbar(modifier, cornerRadius = 20.dp, outSidePadding = PaddingValues(0.dp)) {
        Button(
            onClick = onClick,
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
private fun Hostless(onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("well", style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
        Text(
            "Run well-serve on an address only you can reach, such as your machine's on Tailscale, and add it as a host.",
            Modifier.padding(top = 8.dp),
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        TextButton("Add a Host", onClick = onSettings, modifier = Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun Messages(
    well: Well,
    chat: Chat,
    composer: ComposerState,
    list: LazyListState,
    following: MutableState<Boolean>,
    padding: PaddingValues,
    go: (Move) -> Unit,
) {
    val expanded = remember(chat) { mutableStateMapOf<String, Boolean>() }
    var follow by following
    LaunchedEffect(composer.sent) { follow = true }
    // Scrolling off the end lets go of it at once; coming to rest at the end takes it back.
    LaunchedEffect(list) {
        launch {
            snapshotFlow { list.isScrollInProgress && list.canScrollForward }
                .collect { away -> if (away) follow = false }
        }
        snapshotFlow { list.isScrollInProgress }
            .collect { scrolling -> if (!scrolling) follow = !list.canScrollForward }
    }
    val rows = chat.rows + chat.queued.map(::Pending)
    val error = chat.error?.takeIf { !chat.connected }
    val keep = follow
    SideEffect { if (keep && !list.isScrollInProgress) list.requestScrollToItem(rows.size + 1) }

    val actions =
        Actions(
            session = chat.path,
            expanded = expanded,
            onExpand = { follow = false },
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
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding =
            PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 8.dp,
                start = 8.dp,
                end = 8.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, row -> row::class }) {
            i,
            row ->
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
}
