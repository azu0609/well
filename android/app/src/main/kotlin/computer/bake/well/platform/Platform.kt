package computer.bake.well.platform

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import computer.bake.well.R
import computer.bake.well.net.WellException
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Attachment(val name: String, val data: ByteArray, val image: Boolean)

// Must be constructed with the activity: registerForActivityResult requires it during creation.
class Platform(activity: ComponentActivity) {
    private val context: Context = activity.applicationContext

    val prefs = Prefs(context)
    val resources: Resources = context.resources
    val quit = activity::finish

    private val microphone = Asking(activity, ActivityResultContracts.RequestPermission())
    private val camera = Asking(activity, ActivityResultContracts.TakePicture())
    private val images = Asking(activity, ActivityResultContracts.PickMultipleVisualMedia(8))
    private val documents = Asking(activity, ActivityResultContracts.OpenMultipleDocuments())

    suspend fun askMicrophone(): Boolean = microphone.ask(Manifest.permission.RECORD_AUDIO)

    fun copy(text: String) {
        context
            .getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(resources.getString(R.string.app_name), text))
    }

    suspend fun takePhoto(): Attachment? {
        val file = File(File(context.cacheDir, "photos").apply { mkdirs() }, "photo.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        try {
            if (!camera.ask(uri)) return null
        } catch (_: ActivityNotFoundException) {
            throw WellException(R.string.no_camera)
        }
        return withContext(Dispatchers.IO) { read(uri, "photo.jpg").also { file.delete() } }
    }

    suspend fun pickImages(): List<Attachment> =
        read(images.ask(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)))

    suspend fun pickFiles(): List<Attachment> = read(documents.ask(arrayOf("*/*")))

    private suspend fun read(picked: List<Uri>): List<Attachment> =
        withContext(Dispatchers.IO) { picked.map { read(it, null) } }

    private fun read(uri: Uri, fallbackName: String?): Attachment {
        val resolver = context.contentResolver
        val name =
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: fallbackName ?: uri.lastPathSegment ?: "file"
        val type = resolver.getType(uri).orEmpty()
        val bytes =
            resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw WellException(R.string.file_unreadable, name)
        if (type.startsWith("image/") && type !in SENDABLE_IMAGES) {
            return Attachment(
                name.substringBeforeLast('.') + ".jpg",
                toJpeg(resolver, uri),
                image = true,
            )
        }
        return Attachment(name, bytes, image = type.startsWith("image/"))
    }
}

private class Asking<I, O>(activity: ComponentActivity, contract: ActivityResultContract<I, O>) {
    private var answer: CompletableDeferred<O>? = null
    private val launcher = activity.registerForActivityResult(contract) { answer?.complete(it) }

    suspend fun ask(input: I): O {
        val answer = CompletableDeferred<O>().also { answer = it }
        launcher.launch(input)
        return answer.await()
    }
}
