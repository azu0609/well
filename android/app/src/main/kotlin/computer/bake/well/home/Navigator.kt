package computer.bake.well.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.createChildTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import computer.bake.well.model.Tab
import kotlin.math.roundToInt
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
        scope.launch {
            // Compose `to` before the clock starts, or its first frame swallows the beginning.
            if (state.currentState == state.targetState) state.seekTo(0f, to)
            state.animateTo(to, if (to == Place.Session) Motion else null)
        }
    }

    fun toggle(to: Place) = go(if (place == to) Place.Session else to)

    suspend fun peek(back: Flow<NavBackEvent>) = back.collect {
        state.seekTo(it.progress, Place.Session)
    }

    fun stay() {
        scope.launch {
            animate(state.fraction, 0f, animationSpec = Motion) { fraction, _ ->
                launch { if (fraction > 0f) state.seekTo(fraction) else state.snapTo(place) }
            }
        }
    }
}

internal fun Transition<Place>.shows(place: Place) = currentState == place || targetState == place

private val Motion = spring(dampingRatio = 0.85f, stiffness = 250f, visibilityThreshold = 0.001f)
private val CardLanding = spring(0.77f, 160f, Rect.VisibilityThreshold)
private val DraftLanding = spring(1f, 250f, Rect.VisibilityThreshold)
private const val Timeline = 500
private val DraftBlur = 40.dp

internal fun <T> during(from: Float, to: Float) =
    tween<T>(
        durationMillis = ((to - from) * Timeline).roundToInt(),
        delayMillis = (from * Timeline).roundToInt(),
        easing = LinearEasing,
    )

@Composable
internal fun AnimatedVisibilityScope.presence(until: Float = 1f) =
    transition.animateFloat({ during(0f, until) }) {
        if (it == EnterExitState.Visible) 1f else 0f
    }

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
    scale: ContentScale = ContentScale.FillWidth,
    enter: EnterTransition = EnterTransition.None,
    exit: ExitTransition = ExitTransition.None,
): Modifier {
    val presence by visibility.presence()
    return with(shared) {
            sharedBounds(
                rememberSharedContentState(tab),
                visibility,
                enter = enter,
                exit = exit,
                boundsTransform = { from, to ->
                    when {
                        to.height >= from.height -> during(0f, 1f)
                        tab.draft != null -> DraftLanding
                        else -> CardLanding
                    }
                },
                resizeMode =
                    ResizeMode.scaleToBounds(
                        scale,
                        if (tab.draft != null) Alignment.Center else Alignment.TopCenter,
                    ),
                zIndexInOverlay = zIndex,
                clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(CardRadius)),
            )
        }
        .graphicsLayer {
            val blur = if (tab.draft != null) DraftBlur.toPx() * (1f - presence) else 0f
            renderEffect = if (blur > 0f) BlurEffect(blur, blur, TileMode.Clamp) else null
        }
}
