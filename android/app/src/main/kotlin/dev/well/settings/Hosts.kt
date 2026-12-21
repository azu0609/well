package dev.well.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.Host
import dev.well.Well
import dev.well.design.Mono
import dev.well.design.PictogramBadge
import dev.well.design.Solar
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun HostsPage(well: Well, onBack: () -> Unit, onHost: (Host) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    SettingsLayout(
        "Hosts",
        onBack,
        actions = { BarButton(Solar.AddLinear, "Add a Host") { adding = true } },
    ) {
        if (well.hosts.isEmpty()) Empty { adding = true }
        else
            Section() {
                well.hosts.forEach { host ->
                    ArrowPreference(
                        title = host.name,
                        summary = host.error ?: host.address,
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

@Composable
fun AddHostDialog(show: Boolean, well: Well, onDismiss: () -> Unit) {
    TextDialog(
        show,
        "Add a Host",
        "Address",
        onDismiss = onDismiss,
        onConfirm = well::add,
        confirm = "Add",
        address = true,
    )
}

@Composable
private fun Empty(onAdd: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Solar.Server2BoldDuotone, null, Modifier.size(48.dp), tint = colors.primary)
        Text(
            "No hosts yet",
            Modifier.padding(top = 12.dp),
            style = MiuixTheme.textStyles.headline1,
        )
        Text(
            "Run well-serve on a machine you can reach, then add its address.",
            Modifier.padding(top = 4.dp),
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        TextButton(
            "Add a Host",
            onClick = onAdd,
            modifier = Modifier.padding(top = 20.dp),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

@Composable
fun HostPage(well: Well, host: Host, onBack: () -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var head by remember { mutableIntStateOf(0) }
    val window = LocalWindowInfo.current.containerSize.height
    var renaming by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme
    SettingsLayout(
        "",
        onBack,
        actions = {
            BarButton(Solar.TrashBinTrashBoldDuotone, "Remove Host", colors.error) {
                removing = true
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).onGloballyPositioned {
                head = it.boundsInWindow().bottom.roundToInt()
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PictogramBadge(host.icon, onClick = if (host.online) ({ picking = true }) else null)
            Row(
                Modifier.padding(top = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = host.online) { renaming = true }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    host.name,
                    style = MiuixTheme.textStyles.title2,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                if (host.online)
                    Icon(
                        Solar.AltArrowRightLinear,
                        null,
                        Modifier.padding(start = 4.dp).size(18.dp),
                        tint = colors.onSurfaceVariantSummary,
                    )
            }
        }
        val error = host.error
        Section() {
            ArrowPreference(
                title = "Address",
                endActions = {
                    Text(
                        host.address,
                        fontFamily = Mono,
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                },
                onClick = { moving = true },
            )
            if (error != null)
                BasicComponent(
                    title = "Unreachable",
                    summary = error,
                    titleColor = BasicComponentDefaults.titleColor(color = colors.error),
                )
        }
        if (error == null)
            Section("Metadata") {
                BasicComponent(
                    title = "Sessions",
                    endActions = {
                        Text(
                            host.sessions?.size?.toString() ?: "…",
                            color = colors.onSurfaceVariantSummary,
                        )
                    },
                )
            }
    }
    val below = with(LocalDensity.current) { (window - head).coerceAtLeast(window / 2).toDp() }
    IconSheet(picking, well, host, height = below - 48.dp) { picking = false }
    TextDialog(
        renaming,
        "Name",
        host.hostname,
        onDismiss = { renaming = false },
        onConfirm = { well.launch { host.rename(it) } },
        initial = host.name.takeIf { it != host.hostname }.orEmpty(),
        allowEmpty = true,
    )
    TextDialog(
        moving,
        "Address",
        "Address",
        onDismiss = { moving = false },
        onConfirm = { well.move(host, it) },
        initial = host.address,
        address = true,
    )
    ConfirmDialog(
        removing,
        "Remove “${host.name}”?",
        "Remove",
        onDismiss = { removing = false },
        onConfirm = {
            onBack()
            well.remove(host)
        },
        summary = "Its sessions won't be removed from the host.",
    )
}
