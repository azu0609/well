package computer.bake.well

import android.os.Bundle
import android.view.KeyboardShortcutGroup
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import computer.bake.well.dictation.Dictation
import computer.bake.well.dictation.DictationModels
import computer.bake.well.platform.Platform
import computer.bake.well.platform.Shortcut

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val platform = Platform(this)
        val models = DictationModels(applicationContext, platform.prefs, lifecycleScope)
        val dictation =
            Dictation(applicationContext, models, lifecycleScope, platform::askMicrophone)
        if (savedInstanceState == null) platform.receive(intent)
        addOnNewIntentListener(platform::receive)
        setContent { App(platform, dictation) }
    }

    override fun onProvideKeyboardShortcuts(
        data: MutableList<KeyboardShortcutGroup>,
        menu: Menu?,
        deviceId: Int,
    ) {
        data += KeyboardShortcutGroup(title, Shortcut.entries.map { it.info(resources) })
    }
}
