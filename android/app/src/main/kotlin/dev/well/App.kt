package dev.well

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.well.design.Stage
import dev.well.design.WellTheme
import dev.well.home.Home
import dev.well.platform.Platform
import dev.well.settings.CatalogPage
import dev.well.settings.DictationPage
import dev.well.settings.HostPage
import dev.well.settings.HostsPage
import dev.well.settings.SettingsPage
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

@Serializable
sealed interface Route : NavKey {
    @Serializable data object Home : Route

    @Serializable data object Settings : Route

    @Serializable data object Hosts : Route

    @Serializable data class Host(val id: String) : Route

    @Serializable data object Dictation : Route

    @Serializable data object Catalog : Route
}

@Composable
fun App(platform: Platform) {
    WellTheme {
        val scope = rememberCoroutineScope()
        val well = remember { Well(platform, scope) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val hosts = well.hosts
        LaunchedEffect(hosts.map { it.id to it.address }) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                hosts.forEach { host ->
                    launch { host.loadModels() }
                    launch { host.watch() }
                }
            }
        }
        LaunchedEffect(well) { platform.models.errors.collect { well.toast(it) } }
        val stack = rememberNavBackStack<Route>(Route.Home)
        val back: () -> Unit = { stack.removeLastOrNull() }
        fun go(from: Route, to: Route) {
            if (stack.last() == from) stack.add(to)
        }
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = {
                SnackbarHost(
                    well.snackbar,
                    Modifier.navigationBarsPadding().imePadding().padding(bottom = 96.dp),
                )
            },
        ) {
            Stage {
                NavDisplay(stack) {
                    entry<Route.Home> {
                        Home(
                            well,
                            onSettings = { go(Route.Home, Route.Settings) },
                        )
                    }
                    entry<Route.Settings>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        SettingsPage(
                            well,
                            onBack = back,
                            onHosts = { go(Route.Settings, Route.Hosts) },
                            onDictation = { go(Route.Settings, Route.Dictation) },
                        )
                    }
                    entry<Route.Hosts>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        HostsPage(
                            well,
                            onBack = back,
                            onHost = { go(Route.Hosts, Route.Host(it.id)) },
                        )
                    }
                    entry<Route.Host>(swipeDismiss = NavSwipeDirection.LeftToRight) { route ->
                        well.host(route.id)?.let { HostPage(well, it, onBack = back) }
                    }
                    entry<Route.Dictation>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        DictationPage(
                            platform.models,
                            onBack = back,
                            onBrowse = { go(Route.Dictation, Route.Catalog) },
                        )
                    }
                    entry<Route.Catalog>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        CatalogPage(platform.models, onBack = back)
                    }
                }
            }
        }
    }
}
