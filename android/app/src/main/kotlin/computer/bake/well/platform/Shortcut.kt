package computer.bake.well.platform

import android.content.res.Resources
import android.view.KeyEvent
import android.view.KeyboardShortcutInfo
import androidx.annotation.StringRes
import computer.bake.well.R

enum class Shortcut(@param:StringRes val label: Int, val keyCode: Int, val modifiers: Int = 0) {
    NewSession(R.string.new_session, KeyEvent.KEYCODE_N, KeyEvent.META_CTRL_ON),
    NextTab(R.string.next_tab, KeyEvent.KEYCODE_TAB, KeyEvent.META_CTRL_ON),
    PreviousTab(
        R.string.previous_tab,
        KeyEvent.KEYCODE_TAB,
        KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON,
    ),
    CloseTab(R.string.close_tab, KeyEvent.KEYCODE_W, KeyEvent.META_CTRL_ON),
    Sidebar(R.string.toggle_sidebar, KeyEvent.KEYCODE_B, KeyEvent.META_CTRL_ON),
    Stop(R.string.stop, KeyEvent.KEYCODE_ESCAPE);

    fun info(resources: Resources) =
        KeyboardShortcutInfo(resources.getString(label), keyCode, modifiers)

    companion object {
        fun of(event: KeyEvent): Shortcut? = entries.find {
            event.action == KeyEvent.ACTION_DOWN &&
                event.repeatCount == 0 &&
                event.keyCode == it.keyCode &&
                event.hasModifiers(it.modifiers)
        }
    }
}
