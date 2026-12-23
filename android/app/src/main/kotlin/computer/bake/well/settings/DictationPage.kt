package computer.bake.well.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import computer.bake.well.R
import computer.bake.well.design.Solar
import computer.bake.well.dictation.DictationModels
import computer.bake.well.dictation.VoiceModel
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun DictationPage(models: DictationModels, onBack: () -> Unit, onBrowse: () -> Unit) {
    val model = models.selected
    var choosing by remember { mutableStateOf(false) }
    val chooser = remember { FocusRequester() }
    var removal by remember { mutableStateOf<VoiceModel?>(null) }
    var inUse by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var remover by remember { mutableStateOf<FocusRequester?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(models::importFile)
        }
    SettingsLayout(
        stringResource(R.string.dictation),
        onBack,
        actions = {
            BarButton(Solar.UploadMinimalisticBoldDuotone, stringResource(R.string.import_model)) {
                picker.launch(arrayOf("*/*"))
            }
        },
    ) {
        Section {
            ArrowPreference(
                title = stringResource(R.string.language),
                modifier = Modifier.focusRequester(chooser),
                summary = Language(models.language, stringResource(R.string.automatic)).name,
                enabled = model == null || model.languages.size > 1,
                onClick = { choosing = true },
            )
        }
        Section(stringResource(R.string.model)) {
            BasicComponent(
                title = stringResource(R.string.system_speech),
                summary = stringResource(R.string.system_speech_summary),
                endActions = { Check(model == null) },
                onClick = { models.select(null) },
            )
            models.installed.forEach { installed ->
                key(installed.id) {
                    RemovableRow(
                        stringResource(R.string.remove_model),
                        first = false,
                        last = installed == models.installed.last() && models.transfers.isEmpty(),
                        onClick = { models.select(installed) },
                        onRemove = { opener ->
                            removal = installed
                            remover = opener
                            inUse = installed == model
                            removing = true
                        },
                    ) { modifier ->
                        BasicComponent(
                            title = installed.name,
                            summary =
                                details(
                                    installed.quant,
                                    installed.size,
                                    installed.languages.count { it.isNotEmpty() },
                                ),
                            endActions = { Check(installed == model) },
                            modifier = modifier,
                        )
                    }
                }
            }
            models.transfers.forEach { Progress(it) }
        }
        Section {
            ArrowPreference(title = stringResource(R.string.browse_all_models), onClick = onBrowse)
        }
    }
    LanguageSheet(choosing, chooser, models) { choosing = false }
    removal?.let { removed ->
        ConfirmDialog(
            removing,
            remover,
            stringResource(R.string.remove_named, removed.name),
            stringResource(R.string.remove),
            onDismiss = { removing = false },
            onConfirm = { models.remove(removed) },
            summary =
                if (inUse)
                    stringResource(
                        R.string.remove_active_model_summary,
                        size(removed.size),
                        stringResource(R.string.system_speech),
                    )
                else stringResource(R.string.remove_model_summary, size(removed.size)),
        )
    }
}
