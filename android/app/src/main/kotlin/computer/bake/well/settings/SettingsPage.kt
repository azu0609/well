package computer.bake.well.settings

import androidx.compose.runtime.Composable
import computer.bake.well.model.Well
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun SettingsPage(well: Well, onBack: () -> Unit, onHosts: () -> Unit, onDictation: () -> Unit) {
    SettingsLayout("Settings", onBack) {
        Section {
            ArrowPreference(
                title = "Hosts",
                summary = well.hosts.joinToString { it.name }.ifEmpty { "None yet" },
                onClick = onHosts,
            )
            ArrowPreference(
                title = "Dictation",
                summary = well.dictation.models.selected?.name ?: SystemSpeech,
                onClick = onDictation,
            )
        }
    }
}
