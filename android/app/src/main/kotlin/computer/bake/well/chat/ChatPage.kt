package computer.bake.well.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.composer.Composer
import computer.bake.well.composer.ComposerState
import computer.bake.well.design.Heading
import computer.bake.well.design.Solar
import computer.bake.well.design.TopBar
import computer.bake.well.design.readable
import computer.bake.well.model.Chat
import computer.bake.well.model.Destination
import computer.bake.well.model.Draft
import computer.bake.well.model.Move
import computer.bake.well.model.Well
import computer.bake.well.net.Live
import computer.bake.well.net.State
import computer.bake.well.net.Stream
import computer.bake.well.settings.AddHostDialog
import computer.bake.well.text.tilde
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val CompactPercent = 95
internal const val CompactAt = CompactPercent / 100f

private class Arrival(val from: Chat, val to: Draft, val feed: Feed) {
    val progress = Animatable(0f)
}

private val Rise = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)

@Composable
fun ChatPage(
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
    val hostsOpener = remember { FocusRequester() }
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
                            stringResource(R.string.sessions),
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
                    if (pages.isEmpty()) Heading(stringResource(R.string.new_session))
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
                                    is Chat -> Heading(page.host.title(page.path), page.status())
                                    is Draft ->
                                        Heading(
                                            stringResource(R.string.new_session),
                                            tilde(page.dir),
                                        )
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
                        stringResource(R.string.jump_to_end),
                        Modifier.size(24.dp),
                        tint = colors.onSurface.copy(alpha = shown),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(colors.surface)) {
            if (pages.isEmpty()) Hostless(hostsOpener) { adding = true }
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
                                    hostsOpener,
                                    onPick = { sheet = "directory" },
                                    onAddHost = { adding = true },
                                )
                        }
                    }
                }
            }
        }
    }
    AddHostDialog(adding, hostsOpener, well) { adding = false }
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

@Composable
private fun Chat.status(): String =
    when {
        !connected -> stringResource(R.string.connecting)
        stopping -> stringResource(R.string.stopping)
        running -> activity(live)
        state == State.Owed -> stringResource(R.string.interrupted)
        else ->
            listOfNotNull(settings.model, settings.effort).joinToString(" · ").ifEmpty {
                tilde(dir)
            }
    }

@Composable
private fun activity(live: List<Live>): String {
    val last = live.lastOrNull() ?: return stringResource(R.string.waiting)
    val tool = last.name.ifEmpty { stringResource(R.string.unnamed_call) }
    return when (last.kind) {
        Stream.Thought -> stringResource(R.string.reasoning)
        Stream.Agent -> stringResource(R.string.writing)
        Stream.Call -> stringResource(R.string.writing_call, tool)
        Stream.Output -> stringResource(R.string.running_call, tool)
    }
}
