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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.HostIcon
import computer.bake.well.design.Mono
import computer.bake.well.design.PictogramBadge
import computer.bake.well.design.Solar
import computer.bake.well.design.Trouble
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import computer.bake.well.net.Pictogram
import computer.bake.well.text.count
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
    val picker = remember { FocusRequester() }
    val renamer = remember { FocusRequester() }
    val mover = remember { FocusRequester() }
    val remover = remember { FocusRequester() }
    val colors = MiuixTheme.colorScheme
    SettingsLayout(
        "",
        onBack,
        actions = {
            BarButton(
                Solar.TrashBinTrashBoldDuotone,
                stringResource(R.string.remove_host),
                Modifier.focusRequester(remover),
                colors.error,
            ) {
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
            PictogramBadge(
                host.icon,
                Modifier.focusRequester(picker),
                onClick = if (host.online) ({ picking = true }) else null,
            )
            Row(
                Modifier.padding(top = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .focusRequester(renamer)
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
            Trouble(
                stringResource(R.string.unreachable),
                error.read(),
                Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp),
            )
        Section() {
            ArrowPreference(
                title = stringResource(R.string.address),
                modifier = Modifier.focusRequester(mover),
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
            Section(stringResource(R.string.metadata)) {
                BasicComponent(
                    title = stringResource(R.string.sessions),
                    endActions = {
                        Text(
                            host.sessions?.let { count(it.size).read() } ?: "…",
                            color = colors.onSurfaceVariantSummary,
                        )
                    },
                )
            }
    }
    val below = with(LocalDensity.current) { (window - head).coerceAtLeast(window / 2).toDp() }
    IconSheet(
        picking,
        picker,
        host.icon ?: Pictogram(HostIcon),
        height = below - 48.dp,
        onPick = { well.launch { host.depict(it) } },
    ) {
        picking = false
    }
    TextDialog(
        renaming,
        renamer,
        stringResource(R.string.name),
        host.hostname,
        onDismiss = { renaming = false },
        onConfirm = { well.launch { host.rename(it) } },
        initial = host.name.takeIf { it != host.hostname }.orEmpty(),
        allowEmpty = true,
    )
    TextDialog(
        moving,
        mover,
        stringResource(R.string.address),
        stringResource(R.string.address),
        onDismiss = { moving = false },
        onConfirm = { well.move(host, it) },
        initial = host.address,
        address = true,
    )
    RemoveHostDialog(removing, remover, host, onDismiss = { removing = false }) {
        onBack()
        well.remove(host)
    }
}

@Composable
internal fun RemoveHostDialog(
    show: Boolean,
    opener: FocusRequester?,
    host: Host,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDialog(
        show,
        opener,
        stringResource(R.string.remove_named, host.name),
        stringResource(R.string.remove),
        onDismiss,
        onConfirm,
        summary = stringResource(R.string.remove_host_summary),
    )
}
