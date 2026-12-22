package computer.bake.well.chat

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import computer.bake.well.R
import computer.bake.well.design.Solar
import computer.bake.well.model.Attached
import computer.bake.well.model.Row
import computer.bake.well.text.baseName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun Brought(attached: Attached) {
    when (attached) {
        is Attached.Image -> Picture(attached)
        is Attached.Audio -> File(Solar.FileAudioBoldDuotone, baseName(attached.path), null)
        is Attached.Text ->
            File(
                Solar.FileTextBoldDuotone,
                baseName(attached.path),
                pluralStringResource(R.plurals.lines, attached.lines, attached.lines),
            )
    }
}

@Composable
private fun File(icon: ImageVector, name: String, detail: String?) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MiuixTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onPrimary)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                name,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (detail != null)
                Text(
                    detail,
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
        }
    }
}

private val Pictures = LruCache<String, ImageBitmap>(24)

@Composable
private fun Picture(image: Attached.Image) {
    val picture by
        produceState(Pictures[image.url], image.url) {
            if (value == null)
                value =
                    withContext(Dispatchers.Default) { decode(image.url) }
                        ?.also { Pictures.put(image.url, it) }
        }
    val bitmap = picture ?: return File(Solar.FileTextBoldDuotone, baseName(image.path), null)
    Image(
        bitmap,
        baseName(image.path),
        Modifier.padding(top = 2.dp, bottom = 6.dp)
            .fillMaxWidth()
            .aspectRatio((bitmap.width.toFloat() / bitmap.height).coerceIn(0.6f, 2f))
            .clip(RoundedCornerShape(12.dp)),
        contentScale = ContentScale.Crop,
    )
}

private fun decode(url: String): ImageBitmap? {
    val bytes =
        runCatching { Base64.decode(url.substringAfter("base64,"), Base64.DEFAULT) }.getOrNull()
            ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
