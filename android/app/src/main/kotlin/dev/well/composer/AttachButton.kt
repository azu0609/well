package dev.well.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.well.Host
import dev.well.Well
import dev.well.design.Menu
import dev.well.design.Solar
import dev.well.design.modal
import dev.well.platform.Attachment
import dev.well.session.mention
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AttachButton(state: ComposerState, well: Well, host: Host) {
    var open by remember { mutableStateOf(false) }
    val size = with(LocalDensity.current) { TileSize.roundToPx() }

    fun pick(source: suspend () -> List<Attachment>) {
        well.launch {
            val picked = source()
            if (picked.isEmpty()) return@launch
            state.uploading++
            try {
                picked.forEach { attachment ->
                    val path = host.server.upload(attachment.name, attachment.data)
                    val preview =
                        if (attachment.image) well.platform.decodeImage(attachment.data, size)
                        else null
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
            "Attach",
            enabled = host.error == null,
        ) {
            open = true
        }
    }
    Menu { backdrop ->
        val choose = { action: () -> Unit ->
            open = false
            action()
        }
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
                    AttachTile(Solar.CameraMinimalisticBoldDuotone, "Camera") {
                        choose { pick { listOfNotNull(well.platform.takePhoto()) } }
                    }
                    AttachTile(Solar.AlbumBoldDuotone, "Photos") {
                        choose { pick { well.platform.pickImages() } }
                    }
                    AttachTile(Solar.FileStackBoldDuotone, "Files") {
                        choose { pick { well.platform.pickFiles() } }
                    }
                }
                Row {
                    AttachTile(Solar.Server2BoldDuotone, "On the host") {
                        choose {
                            state.focusRequested = true
                            state.insert("@", open = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.AttachTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    GlassCard(modifier = Modifier.weight(1f), onClick = onClick) {
        Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(30.dp), tint = MiuixTheme.colorScheme.primary)
        }
    }
}
