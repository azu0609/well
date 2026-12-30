package computer.bake.well.home

import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import computer.bake.well.chat.ChatPage
import computer.bake.well.chat.Hostless
import computer.bake.well.composer.DictationOverlay
import computer.bake.well.composer.TileSize
import computer.bake.well.design.Drawer
import computer.bake.well.design.InsetCorner
import computer.bake.well.design.currentDock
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
    val nav = remember { Navigator(scope) }
    val drawer = rememberDrawerState()
    val dock = currentDock()
    val docked = dock != null
    val modal = !docked && drawer.isOpen
    val active = nav.place == Place.Session && !modal
    val tab = well.tab
    val composer = tab?.composer
    val home = well.home
    val origin = well.selected
    val haptics = LocalHapticFeedback.current
    var typing by remember { mutableStateOf(false) }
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
    LaunchedEffect(active) {
        if (active) return@LaunchedEffect
        focus.clearFocus()
        typing = false
    }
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
            if (to != null && (nav.place != Place.Session || (tab === home && to !== origin)))
                deck?.snap(to)
            nav.go(Place.Session)
        }
    }
    val newTab = {
        if (nav.place == Place.Session && tab?.draft != null) composer?.focusRequested = true
        show(well.newTab())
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

    val shortcuts = Modifier.shortcuts { shortcut ->
        when (shortcut) {
            Shortcut.NewSession -> {
                well.newTab().also(::show)?.composer?.focusRequested = true
                true
            }
            Shortcut.Sidebar -> {
                drawer.toggle()
                true
            }
            Shortcut.Stop -> {
                val running = tab?.chat?.takeIf { it.running } ?: return@shortcuts false
                well.launch { running.stop() }
                true
            }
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
    val visibility = places.visibility(Place.Session)
    val tabsVisibility = places.visibility(Place.Tabs)
    val sessionAlpha by
        visibility.transition.animateFloat({ tween(180) }) {
            if (it == EnterExitState.Visible) 1f else 0f
        }
    val selected by animateFloatAsState(if (nav.place == Place.Session) 1f else 0f)
    val blur by animateDpAsState(if (composer?.dictating == true) 24.dp else 0.dp)
    val corner = if (docked) InsetCorner else rememberNavSystemCornerRadius()

    Box(Modifier.fillMaxSize().then(shortcuts)) {
        Drawer(
            state = drawer,
            dock = dock,
            blur = { blur },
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
            if (home == null || deck == null) Welcoming(well, session)
            else
                Deck(deck, well, home, corner, session) { page, visible ->
                    val current = page === tab
                    key(page.current) {
                        ChatPage(
                            well,
                            page,
                            visible = visible && places.shows(Place.Session),
                            active = current && active,
                            typing = typing,
                            onTyping = { typing = it },
                            inset = docked,
                            slide =
                                deck.pull.takeIf {
                                    (active && current && origin != null) ||
                                        (it.launching && page === origin)
                                },
                            sliding = { slidesDeck(deck, sliding) },
                        )
                    }
                }
            SharedTransitionLayout(Modifier.fillMaxSize()) {
                places.AnimatedVisibility({ it == Place.Tabs }, enter = Appear, exit = Vanish) {
                    Tabs(
                        well,
                        this@SharedTransitionLayout,
                        live = !places.shows(Place.Session),
                    ) {
                        well.select(it)
                        show(it)
                    }
                }
                if (places.shows(Place.Session)) {
                    val morph =
                        if (tab == null) Modifier
                        else
                            Modifier.morph(
                                this@SharedTransitionLayout,
                                tab,
                                visibility,
                                zIndex = 1f,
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
                                Modifier.morph(this@SharedTransitionLayout, home, tabsVisibility)
                            else Modifier,
                        tabs = nav.place == Place.Tabs,
                        open = well.opened.size,
                        onSidebar = drawer::toggle,
                        onNew = newTab,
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
    val current by rememberUpdatedState(onShortcut)
    val take = { event: KeyEvent ->
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            Shortcut.of(event)?.let { current(it) } == true
    }
    DisposableEffect(view) {
        val listener = View.OnUnhandledKeyEventListener { _, event -> take(event) }
        view.addOnUnhandledKeyEventListener(listener)
        onDispose { view.removeOnUnhandledKeyEventListener(listener) }
    }
    return onKeyEvent { take(it.nativeKeyEvent) }
}
