package dev.well.settings

import androidx.compose.runtime.Composable
import dev.well.Well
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
                summary = well.platform.models.selected?.name ?: SystemSpeech,
                onClick = onDictation,
            )
        }
    }
}
