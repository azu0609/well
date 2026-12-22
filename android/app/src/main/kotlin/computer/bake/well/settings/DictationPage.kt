package computer.bake.well.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import computer.bake.well.design.Solar
import computer.bake.well.dictation.DictationModels
import computer.bake.well.dictation.VoiceModel
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.preference.ArrowPreference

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
