package computer.bake.well.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.Menu
import computer.bake.well.design.Mono
import computer.bake.well.design.PictogramIcon
import computer.bake.well.design.Solar
import computer.bake.well.design.ifEnabled
import computer.bake.well.design.modal
import computer.bake.well.design.readable
import computer.bake.well.home.HomeSlide
import computer.bake.well.model.Draft
import computer.bake.well.model.Well
import computer.bake.well.text.baseName
import computer.bake.well.text.tilde
import computer.bake.well.widget.HomeGap
import computer.bake.well.widget.HomeMargin
import computer.bake.well.widget.HomePadding
import computer.bake.well.widget.HomeSurface
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.FloatingToolbar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun Welcome(
    well: Well,
    draft: Draft,
    active: Boolean,
    padding: PaddingValues,
    pull: HomeSlide?,
    picker: FocusRequester,
    hostsOpener: FocusRequester,
    onPick: () -> Unit,
    onAddHost: () -> Unit,
) {
    val greetings = stringArrayResource(R.array.greetings)
    val greeting = remember(draft) { greetings.indices.random() }
    var hosts by remember(draft) { mutableStateOf(false) }
    Column(
        Modifier.readable()
            .fillMaxHeight()
            .padding(padding)
            .then(pull?.modifier ?: Modifier)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HomeMargin, vertical = HomePadding),
        verticalArrangement = Arrangement.Center,
    ) {
        HomeSurface(draft, active) {
            Text(
                stringResource(R.string.app_name),
                style = MiuixTheme.textStyles.title1,
                fontWeight = FontWeight.Bold,
            )
            Text(
                greetings[greeting],
                style = MiuixTheme.textStyles.title1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Row(
            Modifier.padding(top = HomePadding),
            horizontalArrangement = Arrangement.spacedBy(HomeGap),
        ) {
            val anchor = rememberGlassPopupAnchor()
            Chip(
                draft.host.name,
                Solar.AltArrowDownLinear,
                Modifier.glassPopupAnchor(anchor, cornerRadius = 20.dp).focusRequester(hostsOpener),
            ) {
                hosts = true
            }
            Menu { backdrop ->
                GlassIconDropdownMenu(
                    show = hosts,
                    onDismissRequest = { hosts = false },
                    modifier = Modifier.modal(hosts, hostsOpener) { hosts = false },
                    anchor = anchor,
                    anchorContent = { Chip(draft.host.name, Solar.AltArrowDownLinear) {} },
                    backdrop = backdrop,
                    horizontalAlignment = Alignment.Start,
                    entries =
                        listOf(
                            DropdownEntry(
                                well.hosts.map {
                                    DropdownItem(
                                        it.name,
                                        selected = it == draft.host,
                                        onClick = { draft.move(it) },
                                        icon = { modifier ->
                                            PictogramIcon(it.icon, modifier.size(24.dp))
                                        },
                                    )
                                }
                            ),
                            DropdownEntry(
                                listOf(
                                    DropdownItem(
                                        stringResource(R.string.add_host_ellipsis),
                                        onClick = {
                                            hosts = false
                                            onAddHost()
                                        },
                                    )
                                )
                            ),
                        ),
                )
            }
            Chip(
                baseName(tilde(draft.dir)),
                Solar.AltArrowRightLinear,
                Modifier.focusRequester(picker),
                enabled = draft.host.error == null,
                onClick = onPick,
            )
        }
    }
}

@Composable
private fun Chip(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.ifEnabled(enabled)
    FloatingToolbar(modifier, cornerRadius = 20.dp, outSidePadding = PaddingValues(0.dp)) {
        Button(
            onClick = onClick,
            enabled = enabled,
            cornerRadius = 20.dp,
            minHeight = 36.dp,
            colors = ButtonDefaults.buttonColors(color = Color.Transparent),
            insideMargin = PaddingValues(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(text, fontFamily = Mono, fontSize = 14.sp, color = tint, maxLines = 1)
            Icon(icon, null, Modifier.padding(start = 8.dp).size(14.dp), tint = tint)
        }
    }
}

@Composable
internal fun Hostless(opener: FocusRequester, onAddHost: () -> Unit) {
    Column(
        Modifier.readable().fillMaxHeight().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(R.string.app_name),
            style = MiuixTheme.textStyles.title1,
            fontWeight = FontWeight.Bold,
        )
        Text(
            stringResource(R.string.hostless),
            Modifier.padding(top = 8.dp),
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        TextButton(
            stringResource(R.string.add_host),
            onClick = onAddHost,
            modifier = Modifier.padding(top = 16.dp).focusRequester(opener),
        )
    }
}
