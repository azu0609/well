package computer.bake.well.platform

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val IMAGE_EDGE = 2048
internal val SENDABLE_IMAGES = setOf("image/png", "image/jpeg", "image/gif", "image/webp")

suspend fun decodeImage(data: ByteArray, size: Int): ImageBitmap? =
    withContext(Dispatchers.Default) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val edge = minOf(bounds.outWidth, bounds.outHeight)
        if (edge <= 0) return@withContext null
        sampled(data, edge, size)?.asImageBitmap()
    }

private val previews = Dispatchers.Default.limitedParallelism(1)

suspend fun decodeImage(url: String): ImageBitmap? =
    withContext(previews) {
        if (!url.startsWith("data:image/") || url.length > 28 * 1024 * 1024) return@withContext null
        val data =
            runCatching { Base64.decode(url.substringAfter(";base64,", ""), Base64.DEFAULT) }
                .getOrNull() ?: return@withContext null
        decodeImage(data)
    }

suspend fun decodeImage(data: ByteArray): ImageBitmap? =
    withContext(previews) {
        runCatching { scaled(ImageDecoder.createSource(data), 1440).asImageBitmap() }.getOrNull()
    }

private fun scaled(source: ImageDecoder.Source, edge: Int): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = minOf(1f, edge.toFloat() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(
            (info.size.width * scale).toInt().coerceAtLeast(1),
            (info.size.height * scale).toInt().coerceAtLeast(1),
        )
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

internal fun toJpeg(resolver: ContentResolver, uri: Uri): ByteArray {
    val bitmap = scaled(ImageDecoder.createSource(resolver, uri), IMAGE_EDGE)
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
    bitmap.recycle()
    return out.toByteArray()
}

private fun sampled(data: ByteArray, edge: Int, target: Int): Bitmap? {
    var sample = 1
    while (edge / (sample * 2) >= target) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(data, 0, data.size, options)
}
