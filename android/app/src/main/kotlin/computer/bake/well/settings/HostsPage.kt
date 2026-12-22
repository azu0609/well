package computer.bake.well.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Empty
import computer.bake.well.design.PictogramBadge
import computer.bake.well.design.Solar
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun HostsPage(well: Well, onBack: () -> Unit, onHost: (Host) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    SettingsLayout(
        stringResource(R.string.hosts),
        onBack,
        actions = {
            BarButton(Solar.AddLinear, stringResource(R.string.add_host)) { adding = true }
        },
    ) {
        if (well.hosts.isEmpty())
            Empty(
                Solar.Server2BoldDuotone,
                stringResource(R.string.empty_hosts),
                stringResource(R.string.empty_hosts_settings_hint),
                Modifier.padding(vertical = 48.dp),
            )
        else
            Section() {
                well.hosts.forEach { host ->
                    ArrowPreference(
                        title = host.name,
                        summary = host.error?.read() ?: host.address,
                        summaryColor =
                            if (host.error != null)
                                BasicComponentDefaults.summaryColor(
                                    color = MiuixTheme.colorScheme.error
                                )
                            else BasicComponentDefaults.summaryColor(),
                        startAction = {
                            PictogramBadge(host.icon, Modifier.padding(end = 12.dp), size = 40.dp)
                        },
                        onClick = { onHost(host) },
                    )
                }
            }
    }
    AddHostDialog(adding, well) { adding = false }
}
