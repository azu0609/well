package computer.bake.well.home

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import computer.bake.well.chat.PullToNew
import computer.bake.well.chat.touchScroll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val Rise = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)
private val Slide = spring<Float>(dampingRatio = 0.92f, stiffness = 210f)

@Stable
internal class HomeSlide(
    private val scope: CoroutineScope,
    private val haptics: HapticFeedback,
    private var atHome: Boolean,
    private val switch: () -> Unit,
) : NestedScrollConnection {
    private var flight: Job? = null
    private var touching = false
    private var distance = 0f
    private var trigger = 1f
    private var travel = { 1f }
    private val threshold
        get() = minOf(trigger, travel() / 3f)

    var departure by mutableStateOf<PullToNew?>(null)
        private set

    val launching
        get() = departure != null

    var progress by mutableFloatStateOf(if (atHome) 1f else 0f)
        private set

    fun size(travel: () -> Float, trigger: Float) {
        this.travel = travel
        this.trigger = trigger
    }

    fun rise(pull: PullToNew, speed: Float) {
        atHome = true
        switch()
        settle(speed / travel(), pull = pull)
    }

    fun show(home: Boolean, snap: Boolean = false) {
        if (!snap && home == atHome) return
        atHome = home
        settle(0f, snap)
    }

    private fun settle(velocity: Float, snap: Boolean = false, pull: PullToNew? = null) {
        flight?.cancel()
        distance = 0f
        val end = if (atHome) 1f else 0f
        if (snap || progress == end) {
            progress = end
            departure = null
            return
        }
        departure = pull
        val motion = if (pull != null) Rise else Slide
        flight = scope.launch {
            animate(progress, end, velocity, motion) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
            progress = end
            departure = null
        }
    }

    private fun drag(delta: Float): Offset {
        val height = travel()
        val before = distance
        distance = (before + delta).coerceIn(0f, height)
        if (before < threshold && distance >= threshold)
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        progress = 1f - distance / height
        return Offset(0f, distance - before)
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || distance == 0f) return Offset.Zero
        return drag(available.y)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (!atHome || !touching || source != NestedScrollSource.UserInput || available.y <= 0f)
            return Offset.Zero
        if (flight?.isActive == true) {
            flight?.cancel()
            departure = null
            distance = (1f - progress) * travel()
        }
        return drag(available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (distance == 0f) return Velocity.Zero
        if (distance >= threshold) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            atHome = false
            switch()
        }
        settle((-available.y / travel()).coerceIn(-5f, 5f))
        return Velocity(0f, available.y)
    }

    val modifier =
        Modifier.touchScroll(this) {
            touching = it
            if (!touching && distance > 0f) settle(0f)
        }
}
