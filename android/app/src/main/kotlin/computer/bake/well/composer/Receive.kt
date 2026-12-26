package computer.bake.well.composer

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import computer.bake.well.model.Host
import computer.bake.well.model.Well
import java.lang.ref.Reference

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.receiveFiles(state: ComposerState, well: Well, host: Host): Modifier {
    val previewSize = with(LocalDensity.current) { TileSize.roundToPx() }
    return contentReceiver { content ->
        val files = mutableListOf<Uri>()
        val rest = content.consume { item ->
            item.uri?.scheme == ContentResolver.SCHEME_CONTENT && files.add(item.uri)
        }
        if (files.isNotEmpty())
            state.attach(host, previewSize) {
                // A keyboard's grant to read its image lasts only while the content is reachable.
                well.platform.read(files).also { Reference.reachabilityFence(content) }
            }
        rest
    }
}
