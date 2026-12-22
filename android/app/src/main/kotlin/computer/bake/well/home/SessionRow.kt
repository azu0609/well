package computer.bake.well.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Solar
import computer.bake.well.net.State
import computer.bake.well.net.Summary
import computer.bake.well.text.directoryOf
import computer.bake.well.text.stem
import computer.bake.well.text.tilde
import computer.bake.well.widget.prose
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SessionRow(
    session: Summary,
    host: String?,
    depth: Int,
    current: Boolean,
    onClick: () -> Unit,
) {
    val gray = MiuixTheme.colorScheme.onSurfaceVariantSummary
    BasicComponent(
        insideMargin =
            PaddingValues(
                start = 16.dp + 20.dp * depth.coerceAtMost(3),
                top = 16.dp,
                end = 16.dp,
                bottom = 16.dp,
            ),
        onClick = onClick,
        holdDownState = current,
        endActions = {
            when {
                session.running -> InfiniteProgressIndicator(color = gray, size = 20.dp)
                session.state == State.Failed ->
                    Icon(
                        Solar.DangerTriangleBoldDuotone,
                        stringResource(R.string.failed),
                        Modifier.size(22.dp),
                        tint = MiuixTheme.colorScheme.error,
                    )
                session.unread ->
                    Box(
                        Modifier.size(10.dp)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.primary)
                    )
            }
        },
    ) {
        Row {
            if (host != null)
                Text(
                    "$host · ",
                    style = MiuixTheme.textStyles.footnote2,
                    color = gray,
                    maxLines = 1,
                )
            Text(
                tilde(directoryOf(session.path)),
                style = MiuixTheme.textStyles.footnote2,
                color = gray,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
        Text(
            stem(session.path),
            Modifier.padding(top = 2.dp),
            style = MiuixTheme.textStyles.headline1,
            fontWeight = FontWeight.Medium,
        )
        val last =
            remember(session.last) {
                prose(session.last.orEmpty()).replace(Whitespace, " ").trim()
            }
        if (last.isNotEmpty())
            Text(
                last,
                Modifier.padding(top = 4.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = gray,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
    }
}

private val Whitespace = Regex("\\s+")
