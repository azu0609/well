package dev.well.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.well.design.Sheet
import dev.well.design.Solar
import dev.well.platform.DictationModels
import dev.well.platform.Download
import dev.well.platform.Transfer
import dev.well.platform.VoiceModel
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val SystemSpeech = "Android speech recognition"
private val Inset = Modifier.padding(horizontal = 12.dp)

@Composable
internal fun DictationSettings(models: DictationModels, onModels: () -> Unit) {
    val model = models.selected
    var choosing by remember { mutableStateOf(false) }
    SmallTitle("Dictation")
    Card(Inset) {
        ArrowPreference(title = "Model", summary = model?.name ?: SystemSpeech, onClick = onModels)
        ArrowPreference(
            title = "Language",
            summary = languageName(models.language),
            enabled = model == null || model.languages.size > 1,
            onClick = { choosing = true },
        )
    }
    Sheet(choosing, "Language", null, { choosing = false }) {
        val languages =
            remember(model) {
                val codes =
                    model?.languages
                        ?: (listOf("") + Locale.getAvailableLocales().map { it.language })
                codes.distinct().sortedBy { if (it.isEmpty()) "" else languageName(it) }
            }
        val query = rememberTextFieldState()
        if (languages.size > 20)
            TextField(
                state = query,
                label = "Search languages",
                lineLimits = TextFieldLineLimits.SingleLine,
            )
        Card {
            for (code in languages) {
                val name = languageName(code)
                if (
                    !name.contains(query.text, ignoreCase = true) &&
                        !code.contains(query.text, ignoreCase = true)
                )
                    continue
                BasicComponent(
                    title = name,
                    endActions = { Check(code == models.language) },
                    onClick = {
                        models.chooseLanguage(code)
                        choosing = false
                    },
                )
            }
        }
    }
}

private fun languageName(code: String) =
    if (code.isEmpty()) "Automatic" else Locale.forLanguageTag(code).displayName.ifBlank { code }

@Composable
fun ModelsPage(models: DictationModels, onBack: () -> Unit, onBrowse: () -> Unit) {
    var managing by remember { mutableStateOf<VoiceModel?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(models::importFile)
        }
    LaunchedEffect(models) { models.loadCatalog() }
    SettingsLayout("Dictation Models", onBack) {
        SmallTitle("Installed")
        Card(Inset) {
            BasicComponent(
                title = SystemSpeech,
                summary = "System service · May use the network",
                endActions = { Check(models.selected == null) },
                onClick = { models.select(null) },
            )
            for (model in models.installed) {
                BasicComponent(
                    title = model.name,
                    summary =
                        details(model.quant, model.size, model.languages.count { it.isNotEmpty() }),
                    endActions = { Check(models.selected == model) },
                    modifier =
                        Modifier.combinedClickable(
                            onClick = { models.select(model) },
                            onLongClickLabel = "Manage model",
                            onLongClick = { managing = model },
                        ),
                )
            }
            val transfer = models.transfer
            if (transfer != null && transfer.filename == null) Progress(transfer, models::cancel)
            else
                BasicComponent(
                    title = "Import model…",
                    summary = "transcribe.cpp GGUF",
                    enabled = transfer == null,
                    onClick = { picker.launch(arrayOf("*/*")) },
                )
        }
        val recommended = models.downloads.firstOrNull { it.recommended }
        if (recommended != null && models.installed.none { it.filename == recommended.filename }) {
            SmallTitle("Recommended")
            Card(Inset) { DownloadRow(models, recommended) }
        }
        models.transfer
            ?.takeIf { it.filename != null && it.filename != recommended?.filename }
            ?.let {
                SmallTitle("Downloading")
                Card(Inset) { Progress(it, models::cancel) }
            }
        Card(Inset.padding(top = 16.dp)) {
            ArrowPreference(title = "Browse all models", onClick = onBrowse)
        }
        Feedback(models)
    }
    Sheet(managing != null, managing?.name.orEmpty(), null, { managing = null }) {
        managing?.let { model ->
            Text(
                details(model.quant, model.size, model.languages.count { it.isNotEmpty() }),
                Modifier.padding(horizontal = 12.dp),
            )
            if (models.selected == model)
                Text(
                    "Removing this model switches dictation to Android speech recognition.",
                    Modifier.padding(horizontal = 12.dp),
                )
            val colors = MiuixTheme.colorScheme
            TextButton(
                "Remove model",
                onClick = {
                    models.remove(model)
                    managing = null
                },
                modifier = Modifier.fillMaxWidth(),
                colors =
                    ButtonDefaults.textButtonColorsPrimary(
                        color = colors.error,
                        textColor = colors.onError,
                    ),
            )
        }
    }
}

@Composable
fun CatalogPage(models: DictationModels, onBack: () -> Unit) {
    val all = remember(models.downloads) { models.downloads.groupBy { it.variant } }
    var options by remember { mutableStateOf(emptyList<Download>()) }
    val search = rememberTextFieldState()
    LaunchedEffect(models) { models.loadCatalog() }
    SettingsLayout("Browse Models", onBack) {
        TextField(
            state = search,
            label = "Search models",
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Inset.padding(top = 12.dp),
        )
        BasicComponent(
            title = "Refresh catalog",
            enabled = !models.loading,
            onClick = { models.loadCatalog(refresh = true) },
        )
        Feedback(models)
        val found = all.values.filter { it.first().name.contains(search.text, ignoreCase = true) }
        if (found.isEmpty() && !models.loading) SmallTitle("No matching models")
        Card(Inset) {
            for (files in found) {
                val item = files.first()
                ArrowPreference(
                    title = item.name,
                    summary = "From " + details(null, item.size, item.languages, item.streaming),
                    endActions = { Check(files.any { it.filename == models.selected?.filename }) },
                    onClick = { options = files },
                )
            }
        }
    }
    Sheet(
        options.isNotEmpty(),
        options.firstOrNull()?.name.orEmpty(),
        null,
        { options = emptyList() },
    ) {
        options.firstOrNull()?.let { item ->
            Text(
                "${item.license} · ${item.repo}",
                modifier = Modifier.padding(horizontal = 12.dp),
                style = MiuixTheme.textStyles.footnote1,
            )
            Card { options.forEach { DownloadRow(models, it, compact = true) } }
            Feedback(models)
        }
    }
}

@Composable
private fun DownloadRow(models: DictationModels, item: Download, compact: Boolean = false) {
    val installed = models.installed.find { it.filename == item.filename }
    val progress = models.transfer
    if (progress != null && progress.filename == item.filename) {
        Progress(progress, models::cancel)
        return
    }
    BasicComponent(
        title = if (compact) item.quant else item.name,
        summary = if (compact) size(item.size) else details(item.quant, item.size, item.languages),
        enabled = installed != null || progress == null,
        endActions = {
            if (installed != null && installed == models.selected) Check(true)
            else
                Text(
                    if (installed != null) "Use" else "Download",
                    color = MiuixTheme.colorScheme.primary,
                )
        },
        onClick = { if (installed != null) models.select(installed) else models.download(item) },
    )
}

@Composable
private fun Progress(transfer: Transfer, cancel: () -> Unit) {
    BasicComponent(
        title = transfer.name,
        summary = transfer.percent?.let { "$it%" },
        endActions = { Text("Cancel", color = MiuixTheme.colorScheme.primary) },
        onClick = cancel,
        bottomAction = { LinearProgressIndicator(progress = transfer.percent?.div(100f)) },
    )
}

@Composable
private fun Feedback(models: DictationModels) {
    if (models.loading) LinearProgressIndicator(Inset)
    models.error?.let { message ->
        BasicComponent(
            title = message,
            endActions = {
                Icon(
                    Solar.CloseLinear,
                    "Dismiss",
                    Modifier.size(20.dp),
                    tint = MiuixTheme.colorScheme.error,
                )
            },
            onClick = models::dismissError,
        )
    }
}

@Composable
private fun Check(checked: Boolean) {
    if (checked)
        Icon(
            Solar.CheckCircleLineDuotone,
            "Selected",
            Modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
}

@Composable
private fun size(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun details(quant: String?, bytes: Long, languages: Int, streaming: Boolean = false) =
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
