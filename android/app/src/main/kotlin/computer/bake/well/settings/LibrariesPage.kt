package computer.bake.well.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.Library
import com.mikepenz.aboutlibraries.util.withJson
import computer.bake.well.R
import computer.bake.well.design.Sheet
import computer.bake.well.design.cardItems
import computer.bake.well.design.readable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun LibrariesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val libraries by
        produceState(emptyList<Library>()) {
            value =
                withContext(Dispatchers.IO) {
                    Libs.Builder().withJson(context, R.raw.aboutlibraries).build().libraries
                }
        }
    val list = rememberLazyListState()
    var picked by remember { mutableStateOf<Library?>(null) }
    var viewing by remember { mutableStateOf(false) }
    var opener by remember { mutableStateOf<FocusRequester?>(null) }
    SettingsScaffold(
        stringResource(R.string.open_source_libraries),
        onBack,
        list.canScrollBackward,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().readable(),
            list,
            padding + PaddingValues(12.dp),
        ) {
            cardItems(libraries, key = { it.uniqueId }) { library ->
                val row = remember { FocusRequester() }
                ArrowPreference(
                    title = library.name,
                    modifier = Modifier.focusRequester(row),
                    summary =
                        (listOfNotNull(library.artifactVersion) + library.licenses.map { it.name })
                            .joinToString(" · "),
                    onClick = {
                        picked = library
                        opener = row
                        viewing = true
                    },
                )
            }
        }
    }
    LibrarySheet(viewing, opener, picked) { viewing = false }
}

@Composable
private fun LibrarySheet(
    show: Boolean,
    opener: FocusRequester?,
    library: Library?,
    onDismiss: () -> Unit,
) {
    Sheet(show, library?.name.orEmpty(), opener, onDismiss) {
        if (library == null) return@Sheet
        library.website?.let { website ->
            GlassCard { LinkRow(stringResource(R.string.website), website, website) }
        }
        library.licenses.forEach { license ->
            SmallTitle(license.name, insideMargin = PaddingValues(start = 16.dp, top = 8.dp))
            GlassCard {
                Text(
                    license.licenseContent.orEmpty(),
                    Modifier.padding(16.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}
