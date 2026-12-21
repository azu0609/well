package dev.well.settings

import android.icu.util.ULocale
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.well.design.Glyphs
import dev.well.design.SearchField
import dev.well.design.Sheet
import dev.well.design.SheetTitle
import dev.well.design.Solar
import dev.well.design.glassCardItems
import dev.well.platform.DictationModels
import dev.well.platform.Transfer
import dev.well.platform.VoiceModel
import java.text.Collator
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val SystemSpeech = "Android speech recognition"

@Composable
fun DictationPage(models: DictationModels, onBack: () -> Unit, onBrowse: () -> Unit) {
    val model = models.selected
    var choosing by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<VoiceModel?>(null) }
    var inUse by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(models::importFile)
        }
    SettingsLayout(
        "Dictation",
        onBack,
        actions = {
            BarButton(Solar.UploadMinimalisticBoldDuotone, "Import a model") {
                picker.launch(arrayOf("*/*"))
            }
        },
    ) {
        Section {
            ArrowPreference(
                title = "Language",
                summary = Language(models.language).name,
                enabled = model == null || model.languages.size > 1,
                onClick = { choosing = true },
            )
        }
        Section("Model") {
            BasicComponent(
                title = SystemSpeech,
                summary = "System service · May use the network",
                endActions = { Check(model == null) },
                onClick = { models.select(null) },
            )
            for (installed in models.installed) {
                BasicComponent(
                    title = installed.name,
                    summary =
                        details(
                            installed.quant,
                            installed.size,
                            installed.languages.count { it.isNotEmpty() },
                        ),
                    endActions = { Check(installed == model) },
                    modifier =
                        Modifier.combinedClickable(
                            onClick = { models.select(installed) },
                            onLongClickLabel = "Remove model",
                            onLongClick = {
                                removal = installed
                                inUse = installed == model
                                removing = true
                            },
                        ),
                )
            }
            models.transfers.forEach { Progress(it) }
        }
        Section { ArrowPreference(title = "Browse all models", onClick = onBrowse) }
    }
    LanguageSheet(choosing, models) { choosing = false }
    removal?.let { removed ->
        ConfirmDialog(
            removing,
            "Remove “${removed.name}”?",
            "Remove",
            onDismiss = { removing = false },
            onConfirm = { models.remove(removed) },
            summary =
                "Frees ${size(removed.size)}." +
                    if (inUse) " Dictation switches to $SystemSpeech." else "",
        )
    }
}

private class Language(val code: String) {
    private val locale = Locale.forLanguageTag(code)

    val name = if (code.isEmpty()) "Automatic" else locale.displayName.ifBlank { code }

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
private fun LanguageSheet(show: Boolean, models: DictationModels, onDismiss: () -> Unit) {
    val model = models.selected
    val languages =
        remember(model) {
            val codes =
                model?.languages ?: (listOf("") + Locale.getAvailableLocales().map { it.language })
            codes
                .distinct()
                .map(::Language)
                .sortedWith(
                    compareBy<Language> { it.code.isNotEmpty() }
                        .thenBy(Collator.getInstance()) { it.name }
                )
        }
    val automatic = if (model == null) "Follows your device" else "Detects the spoken language"
    val search = rememberTextFieldState()
    Sheet(
        show,
        title = { SheetTitle("Language") },
        opener = null,
        onDismiss = onDismiss,
        onBack = null,
        bottomAction = { SearchField(search, "Search languages", backdrop) },
        onDismissFinished = { search.clearText() },
    ) { viewport ->
        val query = search.text.toString()
        val shown = languages.filter { it.matches(query) }
        ListPage(viewport, spacing = 0.dp) {
            glassCardItems(shown, key = { it.code }) { language ->
                BasicComponent(
                    title = language.name,
                    summary = if (language.code.isEmpty()) automatic else language.native,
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
                        "No languages match “$query”",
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

@Composable
internal fun Progress(
    transfer: Transfer,
    title: String = transfer.name,
    detail: String? = transfer.quant,
) {
    val accent = MiuixTheme.colorScheme.primary
    BasicComponent(
        title = title,
        summary = listOfNotNull(detail, transfer.percent?.let { "$it%" }).joinToString(" · "),
        endActions = {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = transfer.percent?.div(100f),
                    colors =
                        ProgressIndicatorDefaults.progressIndicatorColors(
                            backgroundColor = accent.copy(alpha = 0.25f)
                        ),
                    strokeWidth = 2.5.dp,
                    size = 22.dp,
                )
                Icon(Glyphs.Stop, "Cancel", Modifier.size(16.dp), tint = accent)
            }
        },
        onClick = transfer::cancel,
    )
}

@Composable
internal fun Check(checked: Boolean) {
    if (checked)
        Icon(
            Solar.CheckCircleLineDuotone,
            "Selected",
            Modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
}

@Composable
internal fun size(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
internal fun details(quant: String?, bytes: Long, languages: Int, streaming: Boolean = false) =
    listOfNotNull(
            quant,
            size(bytes),
            when (languages) {
                0 -> null
                1 -> "1 language"
                else -> "$languages languages"
            },
            if (streaming) "Streaming" else null,
        )
        .joinToString(" · ")
