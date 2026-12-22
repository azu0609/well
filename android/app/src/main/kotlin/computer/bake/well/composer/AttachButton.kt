package computer.bake.well.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.design.Menu
import computer.bake.well.design.Solar
import computer.bake.well.design.ifEnabled
import computer.bake.well.design.modal
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import computer.bake.well.model.mention
import computer.bake.well.platform.Attachment
import computer.bake.well.platform.decodeImage
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AttachButton(state: ComposerState, well: Well, host: Host) {
    var open by remember { mutableStateOf(false) }
    val size = with(LocalDensity.current) { TileSize.roundToPx() }

    fun pick(source: suspend () -> List<Attachment>) {
        open = false
        well.launch {
            val picked = source()
            if (picked.isEmpty()) return@launch
            state.uploading++
            try {
                picked.forEach { attachment ->
                    val path = host.server.upload(attachment.name, attachment.data)
                    val preview = if (attachment.image) decodeImage(attachment.data, size) else null
                    if (preview != null) state.previews[path] = preview
                    state.insert(mention(path))
                }
            } finally {
                state.uploading--
            }
        }
    }

    val anchor = rememberGlassPopupAnchor()
    val opener = remember { FocusRequester() }
    Box(Modifier.glassPopupAnchor(anchor, cornerRadius = 18.dp).focusRequester(opener)) {
        ToolButton(
            Solar.AddCircleBoldDuotone,
            stringResource(R.string.attach),
            enabled = host.error == null,
        ) {
            open = true
        }
    }
    Menu { backdrop ->
        GlassTransformPopup(
            show = open,
            onDismissRequest = { open = false },
            modifier = Modifier.modal(open, opener) { open = false },
            anchor = anchor,
            backdrop = backdrop,
            anchorContent = {
                Box(Modifier.size(36.dp), Alignment.Center) {
                    Icon(
                        Solar.AddCircleBoldDuotone,
                        null,
                        Modifier.size(24.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            },
            horizontalAlignment = Alignment.Start,
        ) {
            Column(
                Modifier.width(260.dp).padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AttachTile(
                        Solar.CameraMinimalisticBoldDuotone,
                        stringResource(R.string.camera),
                    ) {
                        pick { listOfNotNull(well.platform.takePhoto()) }
                    }
                    AttachTile(Solar.AlbumBoldDuotone, stringResource(R.string.photos)) {
                        pick { well.platform.pickImages() }
                    }
                    AttachTile(Solar.FileStackBoldDuotone, stringResource(R.string.files)) {
                        pick { well.platform.pickFiles() }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AttachTile(
                        Solar.MentionCircleBoldDuotone,
                        stringResource(R.string.mention_host_file),
                    ) {
                        open = false
                        state.focusRequested = true
                        state.insert("@", open = true)
                    }
                    val text = state.field.text.toString()
                    AttachTile(
                        Solar.SlashCircleBoldDuotone,
                        stringResource(R.string.slash_commands),
                        enabled = text.isBlank() || isCommand(text),
                    ) {
                        open = false
                        if (state.field.text.isBlank()) state.field.setTextAndPlaceCursorAtEnd("/")
                        state.focusRequested = true
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.AttachTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier.weight(1f)
            .height(56.dp)
            .tileSurface()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            Modifier.size(30.dp),
            tint = MiuixTheme.colorScheme.primary.ifEnabled(enabled),
        )
    }
}

@Composable
private fun Modifier.tileSurface(): Modifier {
    val colors = MiuixTheme.colorScheme
    val radius = GlassCardDefaults.CornerRadius
    if (colors.background.luminance() < 0.5f)
        return squircleSurface(GlassCardDefaults.color(), radius)

    val tint = colors.primary
    val wash =
        remember(tint) {
            Brush.verticalGradient(listOf(tint.copy(alpha = 0.07f), tint.copy(alpha = 0.14f)))
        }
    return squircleClip(radius)
        .edgeStroke(remember { GlassShape(radius) }, GlassEdgeStrokes.SmallLight)
        .background(wash)
}
