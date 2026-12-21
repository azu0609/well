package dev.well.settings

import androidx.compose.runtime.Composable
import dev.well.Well
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun SettingsPage(well: Well, onBack: () -> Unit, onHosts: () -> Unit, onModels: () -> Unit) {
    SettingsLayout("Settings", onBack) {
        Section {
            ArrowPreference(
                title = "Hosts",
                summary = well.hosts.joinToString { it.name }.ifEmpty { "None yet" },
                onClick = onHosts,
            )
        }
        DictationSettings(well.platform.models, onModels)
    }
}
