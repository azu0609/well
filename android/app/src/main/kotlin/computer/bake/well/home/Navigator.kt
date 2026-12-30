package computer.bake.well.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.createChildTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import computer.bake.well.model.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.nav.gesture.NavBackEvent

internal enum class Place {
    Session,
    Tabs,
}

@Stable
internal class Navigator(private val scope: CoroutineScope) {
    val state = SeekableTransitionState(Place.Session)

    var place by mutableStateOf(Place.Session)
        private set

    fun go(to: Place) {
        place = to
        scope.launch { state.animateTo(to) }
    }

    fun toggle(to: Place) = go(if (place == to) Place.Session else to)

    suspend fun peek(back: Flow<NavBackEvent>) = back.collect {
        state.seekTo(it.progress, Place.Session)
    }

    fun stay() {
        scope.launch {
            animate(state.fraction, 0f) { fraction, _ ->
                launch { if (fraction > 0f) state.seekTo(fraction) else state.snapTo(place) }
            }
        }
    }
}

internal fun Transition<Place>.shows(place: Place) = currentState == place || targetState == place

// The incoming side turns opaque before the outgoing one fades, so nothing behind shows through.
internal val Appear = fadeIn(tween(120))
internal val Vanish = fadeOut(tween(180, delayMillis = 60))
private val Bounds =
    spring(dampingRatio = 0.86f, stiffness = 380f, visibilityThreshold = Rect(1f, 1f, 1f, 1f))

// The deck and navigation bar stay composed on both sides of the transition.
@Composable
internal fun Transition<Place>.visibility(place: Place): AnimatedVisibilityScope {
    val child =
        createChildTransition(place.name) {
            if (it == place) EnterExitState.Visible else EnterExitState.PostExit
        }
    return remember(child) {
        object : AnimatedVisibilityScope {
            override val transition = child
        }
    }
}

@Composable
internal fun Modifier.morph(
    shared: SharedTransitionScope,
    tab: Tab,
    visibility: AnimatedVisibilityScope,
    zIndex: Float = 0f,
): Modifier {
    return with(shared) {
        sharedBounds(
            rememberSharedContentState(tab),
            visibility,
            enter = Appear,
            exit = Vanish,
            boundsTransform = { _, _ -> Bounds },
            resizeMode =
                ResizeMode.scaleToBounds(
                    ContentScale.FillWidth,
                    if (tab.draft != null) Alignment.Center else Alignment.TopCenter,
                ),
            zIndexInOverlay = zIndex,
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(CardRadius)),
        )
    }
}
