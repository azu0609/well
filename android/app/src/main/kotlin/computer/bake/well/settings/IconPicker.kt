package computer.bake.well.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.HostIcon
import computer.bake.well.design.Hues
import computer.bake.well.design.Pictograms
import computer.bake.well.design.SearchField
import computer.bake.well.design.Sheet
import computer.bake.well.design.SheetTitle
import computer.bake.well.design.Solar
import computer.bake.well.design.color
import computer.bake.well.design.fill
import computer.bake.well.design.icon
import computer.bake.well.design.modal
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import computer.bake.well.net.Pictogram
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun IconSheet(show: Boolean, well: Well, host: Host, height: Dp, onDismiss: () -> Unit) {
    val search = rememberTextFieldState()
    var tinting by remember { mutableStateOf(false) }
    val tints = rememberGlassPopupAnchor()
    val opener = remember { FocusRequester() }
    val icon = host.icon ?: Pictogram(HostIcon)
    val color = host.icon.color
    fun pick(picked: Pictogram) = well.launch { host.depict(picked) }
    Sheet(
        show,
        title = { SheetTitle(stringResource(R.string.icon)) },
        opener = null,
        onDismiss = onDismiss,
        onBack = null,
        bottomAction = { SearchField(search, stringResource(R.string.search_icons), backdrop) },
        onDismissFinished = { search.clearText() },
        endAction = {
            GlassIconButton(
                onClick = { tinting = true },
                modifier =
                    Modifier.glassPopupAnchor(
                            tints,
                            cornerRadius = GlassBottomSheetDefaults.ButtonSize / 2,
                        )
                        .focusRequester(opener),
            ) {
                Palette(color, Modifier.glassPopupAnchorContent(tints))
            }
        },
        menu = {
            GlassTransformPopup(
                show = tinting,
                onDismissRequest = { tinting = false },
                modifier = Modifier.modal(tinting, opener) { tinting = false },
                anchor = tints,
                backdrop = null,
                anchorContent = { Palette(color) },
            ) {
                Tints(host.icon?.tint) {
                    tinting = false
                    pick(icon.copy(tint = it))
                }
            }
        },
        dim = false,
    ) { viewport ->
        val query = search.text.toString()
        val matches =
            remember(query) {
                val words = query.lowercase().split(' ', '-').filter(String::isNotEmpty)
                Pictograms.all
                    .filter { entry -> words.all { it in entry.words } }
                    .groupBy { it.category }
            }
        GridPage(GridCells.Adaptive(56.dp), viewport.heightIn(max = height)) {
            matches.forEach { (category, entries) ->
                line("category $category") {
                    SmallTitle(category, insideMargin = PaddingValues(start = 16.dp, top = 8.dp))
                }
                items(entries, key = { it.name }) { entry ->
                    Box(
                        Modifier.aspectRatio(1f)
                            .clip(CircleShape)
                            .background(
                                if (entry.name == icon.name)
                                    MiuixTheme.colorScheme.tertiaryContainer
                                else GlassCardDefaults.color()
                            )
                            .clickable(onClickLabel = entry.label) {
                                pick(icon.copy(name = entry.name))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Pictograms.vector(entry.name),
                            entry.label,
                            Modifier.fillMaxSize(0.55f),
                            tint = color,
                        )
                    }
                }
            }
            line("credit") {
                Text(
                    if (matches.isEmpty()) stringResource(R.string.no_icons_match, query)
                    else stringResource(R.string.icon_credit),
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun LazyGridScope.line(key: String, content: @Composable () -> Unit) {
    item(key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun Palette(color: Color, modifier: Modifier = Modifier) {
    Icon(
        Solar.PaletteRoundBoldDuotone,
        stringResource(R.string.tint),
        modifier.size(24.dp),
        tint = color,
    )
}

@Composable
private fun Tints(tint: UInt?, onTint: (UInt?) -> Unit) {
    val accent = MiuixTheme.colorScheme.primary
    (listOf(R.string.accent to null) + Hues.map { (name, hue) -> name to hue.toArgb().toUInt() })
        .forEach { (name, choice) ->
            val color = choice?.let { Color(it.toInt()) } ?: accent
            GlassPopupItem(
                stringResource(name),
                onClick = { onTint(choice) },
                icon = Dot,
                selected = choice == tint,
                contentColor = color,
                selectedContentColor = color,
            )
        }
}

private val Dot = icon("Dot") { fill("M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20Z") }
