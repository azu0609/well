package dev.well.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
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
    Box(Modifier.fillMaxSize()) {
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
                    onNew = {
                        well.newChat()
                        drawer.close()
                    },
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
