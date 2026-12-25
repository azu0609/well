package computer.bake.well.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import computer.bake.well.R
import computer.bake.well.model.Well
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun SettingsPage(
    well: Well,
    onBack: () -> Unit,
    onHosts: () -> Unit,
    onLibraries: () -> Unit,
) {
    SettingsLayout(stringResource(R.string.settings), onBack) {
        Section {
            ArrowPreference(
                title = stringResource(R.string.hosts),
                summary =
                    well.hosts
                        .joinToString { it.name }
                        .ifEmpty { stringResource(R.string.none_yet) },
                onClick = onHosts,
            )
        }
        Section {
            ArrowPreference(
                title = stringResource(R.string.open_source_libraries),
                onClick = onLibraries,
            )
        }
    }
}
