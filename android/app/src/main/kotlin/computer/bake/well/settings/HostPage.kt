package computer.bake.well.settings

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
import computer.bake.well.design.Mono
import computer.bake.well.design.PictogramBadge
import computer.bake.well.design.Solar
import computer.bake.well.design.Trouble
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
        if (error != null)
            Trouble("Unreachable", error, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp))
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
