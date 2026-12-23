package computer.bake.well.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Empty
import computer.bake.well.design.Footed
import computer.bake.well.design.SearchField
import computer.bake.well.design.Sheet
import computer.bake.well.design.Solar
import computer.bake.well.design.cardItems
import computer.bake.well.design.readable
import computer.bake.well.dictation.DictationModels
import computer.bake.well.dictation.Download
import computer.bake.well.dictation.Recommended
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun CatalogPage(models: DictationModels, onBack: () -> Unit) {
    val catalog = remember(models.downloads) { models.downloads?.groupBy { it.variant }?.values }
    LaunchedEffect(Unit) { models.loadCatalog() }
    val search = rememberTextFieldState()
    val list = rememberLazyListState()
    var picked by remember { mutableStateOf(emptyList<Download>()) }
    var viewing by remember { mutableStateOf(false) }
    var opener by remember { mutableStateOf<FocusRequester?>(null) }
    val row: @Composable (List<Download>) -> Unit = { files ->
        ModelRow(models, files) { row ->
            picked = files
            opener = row
            viewing = true
        }
    }
    SettingsScaffold(stringResource(R.string.browse_models), onBack, list.canScrollBackward) {
        padding ->
        Footed(
            {
                SearchField(
                    search,
                    stringResource(R.string.search_models),
                    backdrop,
                    Modifier.readable(),
                )
            },
            under = list.canScrollForward,
            surface = MiuixTheme.colorScheme.surface,
        ) { viewport, room ->
            PullToRefresh(
                isRefreshing = models.loading,
                onRefresh = { models.loadCatalog(refresh = true) },
                modifier = viewport.fillMaxSize(),
                contentPadding = padding,
            ) {
                val query = search.text.toString()
                val found =
                    catalog.orEmpty().filter { it.first().name.contains(query, ignoreCase = true) }
                val direction = LocalLayoutDirection.current
                LazyColumn(
                    Modifier.fillMaxSize().readable(),
                    list,
                    PaddingValues(
                        start = padding.calculateStartPadding(direction) + 12.dp,
                        top = padding.calculateTopPadding(),
                        end = padding.calculateEndPadding(direction) + 12.dp,
                        bottom = room,
                    ),
                ) {
                    if (catalog == null) return@LazyColumn
                    val (recommended, more) = found.partition { it.first().variant in Recommended }
                    section(R.string.recommended, recommended, row)
                    section(R.string.more_models, more, row)
                    if (found.isEmpty())
                        item(key = "empty") {
                            if (catalog.isEmpty())
                                Empty(
                                    Solar.CloudXBoldDuotone,
                                    stringResource(R.string.empty_catalog),
                                    stringResource(R.string.empty_catalog_hint),
                                    Modifier.fillParentMaxHeight(0.6f),
                                )
                            else
                                Empty(
                                    Solar.MagnifierBoldDuotone,
                                    stringResource(R.string.no_results),
                                    stringResource(R.string.no_models_match, query),
                                    Modifier.fillParentMaxHeight(0.6f),
                                )
                        }
                    else
                        item(key = "source") {
                            Footnote(
                                stringResource(R.string.catalog_source),
                                inset = 16.dp,
                            )
                        }
                }
            }
        }
    }
    ModelSheet(viewing, opener, picked, models) { viewing = false }
}

private fun LazyListScope.section(
    @StringRes title: Int,
    groups: List<List<Download>>,
    row: @Composable (List<Download>) -> Unit,
) {
    if (groups.isEmpty()) return
    item(key = title) {
        SmallTitle(stringResource(title), insideMargin = PaddingValues(16.dp, 8.dp))
    }
    cardItems(groups, key = { it.first().variant }, row = row)
}

@Composable
private fun ModelRow(
    models: DictationModels,
    files: List<Download>,
    onClick: (opener: FocusRequester) -> Unit,
) {
    val item = files.first()
    val opener = remember { FocusRequester() }
    ArrowPreference(
        title = item.name,
        modifier = Modifier.focusRequester(opener),
        summary =
            stringResource(
                R.string.starting_from,
                details(null, item.size, item.languages, item.streaming),
            ),
        endActions = { Check(files.any { it.filename == models.selected?.filename }) },
        onClick = { onClick(opener) },
    )
}

@Composable
private fun ModelSheet(
    show: Boolean,
    opener: FocusRequester?,
    files: List<Download>,
    models: DictationModels,
    onDismiss: () -> Unit,
) {
    val item = files.firstOrNull()
    val colors = MiuixTheme.colorScheme
    Sheet(show, item?.name.orEmpty(), opener, onDismiss) {
        if (item == null) return@Sheet
        GlassCard {
            LinkRow(
                stringResource(R.string.hugging_face),
                item.repo,
                "https://huggingface.co/${item.repo}",
            )
            BasicComponent(
                title = stringResource(R.string.license),
                endActions = { Text(item.license, color = colors.onSurfaceVariantSummary) },
            )
        }
        SmallTitle(
            stringResource(R.string.downloads),
            insideMargin = PaddingValues(start = 16.dp, top = 8.dp),
        )
        GlassCard { files.forEach { DownloadRow(models, it) } }
    }
}

@Composable
private fun DownloadRow(models: DictationModels, item: Download) {
    val installed = models.installed.find { it.filename == item.filename }
    val transfer = models.transfers.find { it.filename == item.filename }
    if (transfer != null) {
        Progress(transfer, item.quant, size(item.size))
        return
    }
    val colors = MiuixTheme.colorScheme
    BasicComponent(
        title = item.quant,
        summary =
            listOfNotNull(size(item.size), installed?.let { stringResource(R.string.installed) })
                .joinToString(" · "),
        endActions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (Recommended[item.variant] == item.quant)
                    Badge(containerColor = colors.primary, contentColor = colors.onPrimary) {
                        Text(stringResource(R.string.recommended))
                    }
                when {
                    installed == null ->
                        Icon(
                            Solar.DownloadMinimalisticBoldDuotone,
                            stringResource(R.string.download),
                            Modifier.size(24.dp),
                            tint = colors.primary,
                        )
                    installed == models.selected -> Check(true)
                }
            }
        },
        onClick = { if (installed != null) models.select(installed) else models.download(item) },
    )
}
