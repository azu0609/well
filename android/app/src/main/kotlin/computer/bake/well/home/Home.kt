package computer.bake.well.home

import android.view.KeyEvent
import android.view.View
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import computer.bake.well.chat.ChatPage
import computer.bake.well.composer.ComposerState
import computer.bake.well.composer.DictationOverlay
import computer.bake.well.composer.TileSize
import computer.bake.well.design.Drawer
import computer.bake.well.design.currentDock
import computer.bake.well.design.rememberDrawerState
import computer.bake.well.model.Well
import computer.bake.well.platform.Shortcut

@Composable
fun Home(well: Well, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    val composer = remember { ComposerState(well, scope) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val drawer = rememberDrawerState()
    val chat = well.chat
    if (chat != null)
        LaunchedEffect(chat) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { chat.run() } }
    val blur by animateDpAsState(if (composer.dictating) 24.dp else 0.dp)
    val dock = currentDock()
    val newChat = {
        well.newChat()
        if (dock == null) drawer.close()
    }
    val shared = well.platform.shared
    val previewSize = with(LocalDensity.current) { TileSize.roundToPx() }
    if (shared != null && well.destination != null)
        LaunchedEffect(shared) {
            if (well.chat != null) well.newChat()
            well.draft?.let { composer.receive(it, shared, previewSize) }
            if (dock == null) drawer.close()
            well.platform.shared = null
        }
    val shortcuts = Modifier.shortcuts { shortcut ->
        when (shortcut) {
            Shortcut.NewSession -> {
                newChat()
                composer.focusRequested = true
                true
            }
            Shortcut.Sidebar -> {
                drawer.toggle()
                true
            }
            Shortcut.Stop -> {
                val running = chat?.takeIf { it.running } ?: return@shortcuts false
                well.launch { running.stop() }
                true
            }
        }
    }
    Box(Modifier.fillMaxSize().then(shortcuts)) {
        Drawer(
            state = drawer,
            dock = dock,
            blur = { blur },
            sidebar = { modifier ->
                Sidebar(
                    well,
                    open = drawer.isOpen,
                    onOpen = { host, path ->
                        well.open(host, path)
                        if (dock == null) drawer.close()
                    },
                    onNew = newChat,
                    onSettings = onSettings,
                    modifier = modifier,
                )
            },
        ) {
            ChatPage(
                well,
                composer,
                inset = dock != null,
                onMenu = drawer::toggle,
            )
        }
        DictationOverlay(composer, well.dictation)
    }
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
