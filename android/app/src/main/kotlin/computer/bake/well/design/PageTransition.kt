package computer.bake.well.design

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.layout
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import top.yukonga.miuix.kmp.nav.transition.NavTransitions

// miuix-nav keeps covered pages composed and focusable. Cancelling focus alone isn't enough, as
// arrow keys would still pick a covered target and go nowhere, so leave covered pages unplaced too.
class PageTransition(private val stack: NavBackStack) :
    NavTransition by NavTransitions.MiuixDefault {
    override fun Modifier.transformEntry(scope: NavTransitionScope): Modifier =
        with(NavTransitions.MiuixDefault) { transformEntry(scope) }
            .layout { measurable, constraints ->
                val page = measurable.measure(constraints)
                layout(page.width, page.height) { if (scope.relativeDepth < 1f) page.place(0, 0) }
            }
            .focusProperties {
                onEnter = { if (scope.entryKey != stack.lastOrNull()) cancelFocusChange() }
            }
            .focusGroup()
}
