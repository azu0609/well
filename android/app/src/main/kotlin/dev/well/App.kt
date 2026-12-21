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
import dev.well.settings.ModelsPage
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

    @Serializable data object Models : Route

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
        val stack = rememberNavBackStack<Route>(Route.Home)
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
                            onSettings = {
                                if (stack.last() != Route.Settings) stack.add(Route.Settings)
                            },
                        )
                    }
                    entry<Route.Settings>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        SettingsPage(
                            well,
                            onBack = { stack.removeLastOrNull() },
                            onModels = {
                                if (stack.last() == Route.Settings) stack.add(Route.Models)
                            },
                        )
                    }
                    entry<Route.Models>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        ModelsPage(
                            platform.models,
                            onBack = { stack.removeLastOrNull() },
                            onBrowse = {
                                if (stack.last() == Route.Models) stack.add(Route.Catalog)
                            },
                        )
                    }
                    entry<Route.Catalog>(swipeDismiss = NavSwipeDirection.LeftToRight) {
                        CatalogPage(platform.models, onBack = { stack.removeLastOrNull() })
                    }
                }
            }
        }
    }
}
