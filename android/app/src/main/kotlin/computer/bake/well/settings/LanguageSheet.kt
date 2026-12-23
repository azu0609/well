package computer.bake.well.settings

import android.icu.util.ULocale
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.SearchField
import computer.bake.well.design.Sheet
import computer.bake.well.design.SheetTitle
import computer.bake.well.design.Solar
import computer.bake.well.design.glassCardItems
import computer.bake.well.dictation.DictationModels
import java.text.Collator
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class Language(val code: String, automatic: String) {
    private val locale = Locale.forLanguageTag(code)

    val name = if (code.isEmpty()) automatic else locale.displayName.ifBlank { code }

    val native =
        locale
            .getDisplayName(locale)
            .replaceFirstChar { it.titlecase(locale) }
            .takeIf { it.isNotBlank() && it != name }

    // Where it's spoken: the device's region when it's the device's language, else its likeliest.
    val flag =
        listOf(Locale.getDefault(), ULocale.addLikelySubtags(ULocale.forLocale(locale)).toLocale())
            .firstOrNull { it.language == locale.language && it.country.length == 2 }
            ?.country
            ?.let { region ->
                buildString { region.forEach { appendCodePoint(0x1F1E6 + (it - 'A')) } }
            }

    fun matches(query: String) =
        listOfNotNull(name, native, code).any { it.contains(query, ignoreCase = true) }
}

@Composable
internal fun LanguageSheet(
    show: Boolean,
    opener: FocusRequester,
    models: DictationModels,
    onDismiss: () -> Unit,
) {
    val model = models.selected
    val automatic = stringResource(R.string.automatic)
    val languages =
        remember(model, automatic) {
            val codes =
                model?.languages ?: (listOf("") + Locale.getAvailableLocales().map { it.language })
            codes
                .distinct()
                .map { Language(it, automatic) }
                .sortedWith(
                    compareBy<Language> { it.code.isNotEmpty() }
                        .thenBy(Collator.getInstance()) { it.name }
                )
        }
    val search = rememberTextFieldState()
    Sheet(
        show,
        title = { SheetTitle(stringResource(R.string.language)) },
        opener = opener,
        onDismiss = onDismiss,
        onBack = null,
        bottomAction = { SearchField(search, stringResource(R.string.search_languages), backdrop) },
        onDismissFinished = { search.clearText() },
    ) { viewport ->
        val query = search.text.toString()
        val shown = languages.filter { it.matches(query) }
        ListPage(viewport, spacing = 0.dp) {
            glassCardItems(shown, key = { it.code }) { language ->
                BasicComponent(
                    title = language.name,
                    summary = language.native,
                    startAction = { Emblem(language) },
                    endActions = { Check(language.code == models.language) },
                    onClick = {
                        models.chooseLanguage(language.code)
                        onDismiss()
                    },
                )
            }
            if (shown.isEmpty())
                item(key = "none") {
                    Text(
                        stringResource(R.string.no_languages_match, query),
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                    )
                }
        }
    }
}

@Composable
private fun Emblem(language: Language) {
    Box(Modifier.padding(end = 12.dp).size(32.dp), contentAlignment = Alignment.Center) {
        val flag = language.flag
        if (flag != null) Text(flag, fontSize = 24.sp)
        else
            Icon(
                if (language.code.isEmpty()) Solar.MagicStick3BoldDuotone
                else Solar.GlobalBoldDuotone,
                null,
                Modifier.size(28.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
    }
}
