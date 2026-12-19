package dev.well.platform

import android.view.KeyEvent
import android.view.KeyboardShortcutInfo

// What a keyboard does wherever it is, as the system's list of shortcuts shows it.
enum class Shortcut(val label: String, val keyCode: Int, val modifiers: Int = 0) {
    NewSession("New session", KeyEvent.KEYCODE_N, KeyEvent.META_CTRL_ON),
    Stop("Stop", KeyEvent.KEYCODE_ESCAPE);

    val info
        get() = KeyboardShortcutInfo(label, keyCode, modifiers)

    companion object {
        fun of(event: KeyEvent): Shortcut? = entries.find {
            event.action == KeyEvent.ACTION_DOWN &&
                event.repeatCount == 0 &&
                event.keyCode == it.keyCode &&
                event.hasModifiers(it.modifiers)
        }
    }
}
