package computer.bake.well.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import computer.bake.well.R
import computer.bake.well.composer.Composer
import computer.bake.well.design.Heading
import computer.bake.well.design.NavBarHeight
import computer.bake.well.design.Solar
import computer.bake.well.design.TopBar
import computer.bake.well.design.readable
import computer.bake.well.design.sinking
import computer.bake.well.home.HomeSlide
import computer.bake.well.model.Chat
import computer.bake.well.model.Draft
import computer.bake.well.model.Move
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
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

@Composable
internal fun Follow(chat: Chat) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(chat, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { chat.run() }
    }
}

@Composable
internal fun ChatPage(
    well: Well,
    tab: Tab,
    visible: Boolean,
    active: Boolean,
    typing: Boolean,
    onTyping: (Boolean) -> Unit,
    inset: Boolean,
    slide: HomeSlide?,
    sliding: @Composable Modifier.() -> Modifier,
) {
    var adding by remember { mutableStateOf(false) }
    val destination = tab.current.destination
    val chat = tab.chat
    val feed = tab.current.feed
    val composer = tab.composer
    val backdrop = rememberLayerBackdrop()
    val fling = ScrollableDefaults.flingBehavior()
    val decay = rememberSplineBasedDecay<Float>()
    val plunge = with(LocalDensity.current) { 4000.dp.toPx() }
    var sheet by remember(destination) { mutableStateOf<String?>(null) }
    val opener = remember { FocusRequester() }
    val hostsOpener = remember { FocusRequester() }
    val onTop by remember(feed) { derivedStateOf { feed.list.canScrollBackward } }
    val behind by remember(feed) { derivedStateOf { feed.list.canScrollForward } }
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    if (chat != null && visible) {
        Follow(chat)
        LaunchedEffect(chat, active, chat.unseen) { if (active && chat.unseen) chat.see() }
    }
    val go = { move: Move ->
        val to =
            if (move.path != null) well.open(move.host, move.path)
            else well.newTab(move.host, move.dir)
        if (move.text.isNotEmpty()) to?.composer?.input(move.text)
    }

    val leaving = slide?.takeIf { chat != null && it.launching }
    Scaffold(
        topBar = {
            Box(
                if (leaving == null) Modifier
                else
                    Modifier.graphicsLayer {
                        val progress = leaving.progress
                        translationY = -size.height * progress
                        alpha = 1f - progress
                        scaleX = 1f - 0.06f * progress
                        scaleY = scaleX
                    }
            ) {
                TopBar(
                    backdrop,
                    scrolled = onTop,
                    inset = inset,
                    navigation = {
                        if (well.canGoBack(tab))
                            GlassIconButton(onClick = well::back) {
                                Icon(
                                    if (tab.draft != null) Solar.AltArrowUpLinear
                                    else Solar.AltArrowLeftLinear,
                                    stringResource(R.string.back),
                                    Modifier.size(24.dp),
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
                    if (chat != null) Heading(chat.host.title(chat.path), chat.status())
                    else Heading(stringResource(R.string.new_session), tilde(destination.dir))
                }
            }
        },
        bottomBar = {
            Composer(
                composer,
                well,
                destination,
                active,
                typing,
                onTyping,
                backdrop,
                onStop = { chat?.let { well.launch { it.stop() } } },
                stopping = chat?.stopping == true,
                modifier =
                    Modifier.sliding()
                        .windowInsetsPadding(
                            WindowInsets.navigationBars
                                .add(WindowInsets(bottom = NavBarHeight))
                                .union(WindowInsets.ime.add(WindowInsets(bottom = 8.dp)))
                        )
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
        Box(
            Modifier.fillMaxSize()
                .layerBackdrop(backdrop)
                .background(colors.surface)
                .sinking(colors.surface, padding.calculateBottomPadding())
        ) {
            when (destination) {
                is Chat ->
                    Messages(
                        well,
                        destination,
                        composer,
                        feed,
                        padding,
                        go,
                        slide,
                    )
                is Draft ->
                    Welcome(
                        well,
                        destination,
                        active,
                        padding,
                        slide,
                        opener,
                        hostsOpener,
                        onPick = { sheet = "directory" },
                        onAddHost = { adding = true },
                    )
            }
        }
    }
    if (!active) return
    AddHostDialog(adding, hostsOpener, well) { adding = false }
    when (destination) {
        is Chat -> {
            InfoSheet(
                sheet == "info",
                destination,
                well,
                opener,
                onTree = { sheet = "tree" },
                onDismiss = { sheet = null },
            )
            TreeSheet(
                sheet == "tree",
                destination,
                well,
                opener,
                onMove = go,
                onDismiss = { sheet = null },
            )
        }
        is Draft ->
            DirectoryPicker(
                sheet == "directory",
                well,
                destination.host,
                destination.dir,
                opener,
                onPick = { destination.dir = it },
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
        running -> activity()
        state == State.Owed -> stringResource(R.string.interrupted)
        else ->
            listOfNotNull(settings.model, settings.effort).joinToString(" · ").ifEmpty {
                tilde(dir)
            }
    }

@Composable
private fun Chat.activity(): String {
    val (kind, name) = active ?: return stringResource(R.string.waiting)
    val tool = name.ifEmpty { stringResource(R.string.unnamed_call) }
    return when (kind) {
        Stream.Thought -> stringResource(R.string.reasoning)
        Stream.Agent -> stringResource(R.string.writing)
        Stream.Call -> stringResource(R.string.writing_call, tool)
        Stream.Output -> stringResource(R.string.running_call, tool)
    }
}
