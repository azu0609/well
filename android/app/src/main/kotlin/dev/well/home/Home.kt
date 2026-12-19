package dev.well.home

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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.well.Well
import dev.well.chat.SessionPage
import dev.well.composer.ComposerState
import dev.well.composer.DictationOverlay
import dev.well.design.Drawer
import dev.well.design.currentDock
import dev.well.design.rememberDrawerState
import dev.well.platform.Shortcut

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
        drawer.close()
    }
    val shortcuts = Modifier.shortcuts { shortcut ->
        when (shortcut) {
            Shortcut.NewSession -> {
                newChat()
                composer.focusRequested = true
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
                    onOpen = { host, path ->
                        well.open(host, path)
                        drawer.close()
                    },
                    onNew = newChat,
                    onSettings = onSettings,
                    modifier = modifier,
                )
            },
        ) {
            SessionPage(
                well,
                composer,
                onMenu = drawer::open.takeIf { dock == null },
                onSettings = onSettings,
            )
        }
        DictationOverlay(composer, well.platform.dictation)
    }
}

// Shortcuts that what's focused in here leaves, or that all leave with nothing focused, while no
// page is over this one.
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
