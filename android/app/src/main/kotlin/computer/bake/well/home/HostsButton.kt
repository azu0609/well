package computer.bake.well.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.AvatarGroup
import computer.bake.well.design.Menu
import computer.bake.well.design.PictogramIcon
import computer.bake.well.design.Solar
import computer.bake.well.design.modal
import computer.bake.well.model.Well
import computer.bake.well.settings.AddHostDialog
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun HostsButton(
    well: Well,
    backdrop: Backdrop,
    onSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val shown = well.hosts.filter { it.id !in well.hidden }
    val faces = shown.take(4)
    val label =
        when {
            well.hosts.isEmpty() -> stringResource(R.string.no_hosts)
            shown.isEmpty() -> stringResource(R.string.no_hosts_selected)
            shown.size == 1 -> shown.single().name
            shown.size > faces.size -> stringResource(R.string.more_hosts, shown.size - faces.size)
            else -> null
        }
    val anchor = rememberGlassPopupAnchor()
    val button =
        @Composable { modifier: Modifier ->
            GlassFloatingToolbar(
                modifier,
                backdrop = backdrop,
                outSidePadding = PaddingValues(0.dp),
            ) {
                Button(
                    onClick = { open = true },
                    cornerRadius = 24.dp,
                    minHeight = 48.dp,
                    colors = ButtonDefaults.buttonColors(color = Color.Transparent),
                    insideMargin =
                        PaddingValues(
                            start = if (faces.isEmpty()) 18.dp else 10.dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp,
                        ),
                ) {
                    if (faces.isNotEmpty()) AvatarGroup(faces.map { it.icon })
                    if (label != null)
                        Text(
                            label,
                            Modifier.padding(start = if (faces.isEmpty()) 0.dp else 8.dp),
                            style = MiuixTheme.textStyles.body1,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    Icon(
                        Solar.AltArrowDownLinear,
                        null,
                        Modifier.padding(start = 10.dp).size(16.dp),
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    val opener = remember { FocusRequester() }
    button(Modifier.glassPopupAnchor(anchor, cornerRadius = 24.dp).focusRequester(opener))
    Menu { menuBackdrop ->
        GlassIconDropdownMenu(
            show = open,
            onDismissRequest = { open = false },
            modifier = Modifier.modal(open, opener) { open = false },
            anchor = anchor,
            anchorContent = { button(Modifier) },
            backdrop = menuBackdrop,
            horizontalAlignment = Alignment.Start,
            entries =
                listOfNotNull(
                    well.hosts
                        .map { host ->
                            val shown = host.id !in well.hidden
                            DropdownItem(
                                host.name,
                                selected = shown,
                                onClick = { well.show(host, !shown) },
                                icon = { PictogramIcon(host.icon, it.size(24.dp)) },
                            )
                        }
                        .takeIf { it.isNotEmpty() }
                        ?.let(::DropdownEntry),
                    DropdownEntry(
                        listOf(
                            DropdownItem(
                                stringResource(R.string.add_host_ellipsis),
                                onClick = {
                                    open = false
                                    adding = true
                                },
                            ),
                            DropdownItem(
                                stringResource(R.string.settings),
                                onClick = {
                                    open = false
                                    onSettings()
                                },
                            ),
                        )
                    ),
                ),
            collapseOnSelection = false,
        )
    }
    AddHostDialog(adding, opener, well) { adding = false }
}
