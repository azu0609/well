package computer.bake.well.home

import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import computer.bake.well.chat.ChatPage
import computer.bake.well.chat.Hostless
import computer.bake.well.composer.Composer
import computer.bake.well.composer.DictationOverlay
import computer.bake.well.composer.TileSize
import computer.bake.well.design.Drawer
import computer.bake.well.design.InsetCorner
import computer.bake.well.design.LocalCover
import computer.bake.well.design.currentWorkspace
import computer.bake.well.design.rememberDrawerState
import computer.bake.well.model.Tab
import computer.bake.well.model.Well
import computer.bake.well.platform.Shortcut
import computer.bake.well.settings.AddHostDialog
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.gesture.PredictiveBackHandler
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun Home(well: Well, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState()
    val workspace = currentWorkspace()
    val strip = workspace.strip
    val nav = remember(strip) { Navigator(scope) }
    val docked = workspace.dock != null
    val modal = !docked && drawer.isOpen
    val active = nav.place == Place.Session && !modal
    val tab = well.tab
    val composer = tab?.composer
    val home = well.home
    val origin = well.selected
    val haptics = LocalHapticFeedback.current
    val deck =
        if (home == null) null
        else
            remember(home) {
                val pull =
                    HomeSlide(scope, haptics, tab === home) {
                        if (well.tab === home) well.back() else well.newTab()
                    }
                DeckState(origin ?: home, pull)
            }

    val focus = LocalFocusManager.current
    LaunchedEffect(active) { if (!active) focus.clearFocus() }
    BackHandler(enabled = active && well.canGoBack(tab), onBack = well::back)
    PredictiveBackHandler(
        enabled = nav.place == Place.Tabs && !modal,
        onProgress = nav::peek,
        onCommit = { nav.go(Place.Session) },
        onCancel = nav::stay,
    )

    fun show(to: Tab?) {
        if (modal) drawer.close()
        scope.launch {
            if (nav.place == Place.Session) return@launch
            if (to != null) deck?.snap(to)
            nav.go(Place.Session)
        }
    }
    fun newTab() {
        if (nav.place == Place.Session && tab?.draft != null) composer?.focusRequested = true
        show(well.newTab())
    }
    fun select(to: Tab) {
        well.select(to)
        show(to)
    }

    val shared = well.platform.shared
    val previewSize = with(LocalDensity.current) { TileSize.roundToPx() }
    if (shared != null && tab != null)
        LaunchedEffect(shared) {
            val to = well.newTab()
            to?.draft?.let { to.composer.receive(it, shared, previewSize) }
            show(to)
            well.platform.shared = null
        }

    val tabs = well.opened
    val shortcuts = Modifier.shortcuts { shortcut ->
        when (shortcut) {
            Shortcut.NewSession -> {
                val to = well.newTab()
                to?.composer?.focusRequested = true
                show(to)
                true
            }
            Shortcut.NextTab,
            Shortcut.PreviousTab -> {
                if (origin == null) return@shortcuts false
                val index = tabs.indexOf(tab)
                select(
                    if (shortcut == Shortcut.NextTab) tabs.getOrNull(index + 1) ?: tabs.first()
                    else tabs.getOrNull(index - 1) ?: tabs.last()
                )
                true
            }
            Shortcut.CloseTab -> {
                if (!active || tab == null || origin == null) return@shortcuts false
                if (tab === home) well.back() else well.close(tab)
                true
            }
            Shortcut.Sidebar -> {
                drawer.toggle()
                true
            }
            Shortcut.Stop -> composer?.stop(tab.chat) == true
        }
    }

    val sliding = active && tab !== home && well.opened.size > 1
    val unread by
        remember(well) {
            derivedStateOf {
                well.hosts.any { host ->
                    host.id !in well.hidden && host.sessions.orEmpty().any { it.ready }
                }
            }
        }
    val places = rememberTransition(nav.state)
    val blur by animateDpAsState(if (composer?.dictating == true) 24.dp else 0.dp)
    val corner = if (workspace.framed) InsetCorner else rememberNavSystemCornerRadius()

    Box(Modifier.fillMaxSize().then(shortcuts)) {
        Drawer(
            state = drawer,
            workspace = workspace,
            blur = { blur },
            header = {
                if (strip)
                    TabStrip(
                        tabs,
                        tab,
                        sidebar = drawer.isOpen,
                        unread = unread,
                        onSidebar = drawer::toggle,
                        onSelect = ::select,
                        onClose = well::close,
                        onHome = ::newTab,
                    )
            },
            sidebar = { modifier ->
                Sidebar(
                    well,
                    open = drawer.isOpen,
                    onOpen = { target, new -> show(well.browse(target, new)) },
                    onSettings = onSettings,
                    modifier = modifier,
                )
            },
        ) {
            // Only the page's drawing needs shared bounds, not lookahead layout of every message.
            val moving = places.currentState != places.targetState || places.isRunning
            val frame = if (moving) rememberGraphicsLayer() else null
            val session =
                Modifier.placedIf { places.shows(Place.Session) }
                    .drawWithContent {
                        if (frame == null) drawContent()
                        else frame.record { this@drawWithContent.drawContent() }
                    }
            if (home == null || deck == null || tab == null) Welcoming(well, session)
            else
                Deck(
                    deck,
                    well,
                    home,
                    corner,
                    workspace.bottom,
                    session,
                    composer = { backdrop, modifier ->
                        Composer(
                            well,
                            tab,
                            active,
                            backdrop,
                            Modifier.slidesDeck(deck, sliding).then(modifier),
                        )
                    },
                ) { page, visible, covered ->
                    val current = page === tab
                    key(page.current) {
                        ChatPage(
                            well,
                            page,
                            visible = visible && places.shows(Place.Session),
                            active = current && active,
                            covered = covered,
                            workspace = workspace,
                            slide =
                                deck.pull.takeIf {
                                    (active && current && origin != null) ||
                                        (it.launching && page === origin)
                                },
                        )
                    }
                }
            if (strip) return@Drawer
            val visibility = places.visibility(Place.Session)
            val tabsVisibility = places.visibility(Place.Tabs)
            val sessionAlpha by visibility.presence(until = 0.5f)
            val selected by animateFloatAsState(if (nav.place == Place.Session) 1f else 0f)
            val homeShape = remember(corner) { HomeShape(corner) }
            SharedTransitionLayout(
                Modifier.fillMaxSize().onSizeChanged { homeShape.height = it.height }
            ) {
                places.AnimatedVisibility(
                    { it == Place.Tabs },
                    enter = EnterTransition.None,
                    exit = ExitTransition.None,
                ) {
                    Tabs(
                        well,
                        this@SharedTransitionLayout,
                        live = !places.shows(Place.Session),
                        onOpen = ::select,
                    )
                }
                if (places.shows(Place.Session)) {
                    val morph =
                        if (tab == null) Modifier
                        else
                            Modifier.morph(
                                this@SharedTransitionLayout,
                                tab,
                                visibility,
                                shape = if (tab === home) homeShape else CardShape,
                            )
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer { alpha = sessionAlpha }
                            .then(morph)
                            .drawBehind { if (frame != null) drawLayer(frame) }
                    )
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    NavBar(
                        sidebar = drawer.isOpen,
                        unread = unread,
                        new = {
                            selected * (deck?.pull?.progress ?: 0f)
                        },
                        newTarget =
                            if (home != null && places.shows(Place.Tabs))
                                Modifier.morph(
                                    this@SharedTransitionLayout,
                                    home,
                                    tabsVisibility,
                                    shape = homeShape,
                                )
                            else Modifier,
                        tabs = nav.place == Place.Tabs,
                        open = well.opened.size,
                        onSidebar = drawer::toggle,
                        onNew = ::newTab,
                        onTabs = { nav.toggle(Place.Tabs) },
                        Modifier.renderInSharedTransitionScopeOverlay(zIndexInOverlay = 2f)
                            .then(
                                if (sliding && deck != null) Modifier.slidesDeck(deck, true)
                                else Modifier
                            )
                            .windowInsetsPadding(WindowInsets.navigationBars),
                    )
                }
            }
        }
        if (composer != null) DictationOverlay(composer, well.dictation)
    }
}

private class HomeShape(private val corner: Dp) : Shape {
    var height by mutableIntStateOf(0)

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        with(density) {
            val button = NewButtonHeight.roundToPx()
            val expanded =
                ((size.height - button) / (height - button).coerceAtLeast(1)).coerceIn(0f, 1f)
            val radius = lerp(button / 2f, corner.toPx(), expanded)
            RoundedCornerShape(radius).createOutline(size, layoutDirection, density)
        }
}

private fun Modifier.placedIf(shown: () -> Boolean) = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    layout(content.width, content.height) { if (shown()) content.place(0, 0) }
}

@Composable
private fun Welcoming(well: Well, modifier: Modifier) {
    var adding by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    Box(modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        Hostless(opener) { adding = true }
    }
    AddHostDialog(adding, opener, well) { adding = false }
}

@Composable
private fun Modifier.shortcuts(onShortcut: (Shortcut) -> Boolean): Modifier {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val cover = LocalCover.current
    val current by rememberUpdatedState(onShortcut)
    val take = { event: KeyEvent ->
        (cover == null || cover.modals == 0) &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            Shortcut.of(event)?.let { current(it) } == true
    }
    DisposableEffect(view) {
        val listener = View.OnUnhandledKeyEventListener { _, event -> take(event) }
        view.addOnUnhandledKeyEventListener(listener)
        onDispose { view.removeOnUnhandledKeyEventListener(listener) }
    }
    return onPreviewKeyEvent {
            it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_TAB && take(it.nativeKeyEvent)
        }
        .onKeyEvent { take(it.nativeKeyEvent) }
}
