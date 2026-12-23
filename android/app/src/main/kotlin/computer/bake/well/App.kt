package computer.bake.well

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
import computer.bake.well.design.PageTransition
import computer.bake.well.design.Stage
import computer.bake.well.design.WellTheme
import computer.bake.well.dictation.Dictation
import computer.bake.well.home.Home
import computer.bake.well.model.Well
import computer.bake.well.platform.Platform
import computer.bake.well.settings.CatalogPage
import computer.bake.well.settings.DictationPage
import computer.bake.well.settings.HostPage
import computer.bake.well.settings.HostsPage
import computer.bake.well.settings.LibrariesPage
import computer.bake.well.settings.SettingsPage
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

    @Serializable data object Libraries : Route
}

@Composable
fun App(platform: Platform, dictation: Dictation) {
    WellTheme {
        val scope = rememberCoroutineScope()
        val well = remember { Well(platform, dictation, scope) }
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
        LaunchedEffect(well) { dictation.models.errors.collect { well.toast(it) } }
        val stack = rememberNavBackStack<Route>(Route.Home)
        val back: () -> Unit = { stack.removeLastOrNull() }
        LaunchedEffect(platform.shared) {
            if (platform.shared != null) while (stack.size > 1) back()
        }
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
                NavDisplay(stack, transition = remember(stack) { PageTransition(stack) }) {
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
                            onLibraries = { go(Route.Settings, Route.Libraries) },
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
                            dictation.models,
                            onBack = back,
                            onBrowse = { go(Route.Dictation, Route.Catalog) },
                        )
                    }
                    entry<Route.Catalog>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        CatalogPage(dictation.models, onBack = back)
                    }
                    entry<Route.Libraries>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        LibrariesPage(onBack = back)
                    }
                }
            }
        }
    }
}
