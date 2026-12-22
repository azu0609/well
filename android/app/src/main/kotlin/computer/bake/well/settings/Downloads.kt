package computer.bake.well.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Glyphs
import computer.bake.well.dictation.Transfer
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun Progress(
    transfer: Transfer,
    title: String = transfer.name.read(),
    detail: String? = transfer.quant,
) {
    val accent = MiuixTheme.colorScheme.primary
    BasicComponent(
        title = title,
        summary =
            listOfNotNull(detail, transfer.percent?.let { stringResource(R.string.percent, it) })
                .joinToString(" · "),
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
                Icon(
                    Glyphs.Stop,
                    stringResource(R.string.cancel),
                    Modifier.size(16.dp),
                    tint = accent,
                )
            }
        },
        onClick = transfer::cancel,
    )
}

@Composable
internal fun size(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
internal fun details(quant: String?, bytes: Long, languages: Int, streaming: Boolean = false) =
    listOfNotNull(
            quant,
            size(bytes),
            if (languages > 0) pluralStringResource(R.plurals.languages, languages, languages)
            else null,
            if (streaming) stringResource(R.string.streaming) else null,
        )
        .joinToString(" · ")
