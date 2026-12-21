package dev.well.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val INSTALLED = "dictation.installed"
private const val ACTIVE = "dictation.active"

@Serializable
data class VoiceModel(
    val id: String,
    val name: String,
    val size: Long,
    val languages: List<String>,
    val filename: String? = null,
    val quant: String? = null,
)

internal data class Transfer(val name: String, val filename: String?, val percent: Int? = null)

class DictationModels(
    private val context: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    private val directory = File(context.filesDir, "dictation")
    private var transferJob: Job? = null

    var installed by
        mutableStateOf(
            prefs[INSTALLED]
                ?.let { Json.decodeFromString<List<VoiceModel>>(it) }
                .orEmpty()
                .filter { file(it).length() == it.size }
        )
        private set

    var selected by mutableStateOf(installed.find { it.id == prefs[ACTIVE] })
        private set

    var language by mutableStateOf(preference())
        private set

    internal var downloads by mutableStateOf(emptyList<Download>())
        private set

    internal var transfer by mutableStateOf<Transfer?>(null)
        private set

    var loading by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    fun file(model: VoiceModel) = File(directory, "${model.id}.gguf")

    private val languageKey
        get() = "dictation.language.${selected?.id ?: "system"}"

    private fun preference() = prefs[languageKey] ?: selected?.languages?.firstOrNull().orEmpty()

    fun select(model: VoiceModel?) {
        selected = model
        prefs[ACTIVE] = model?.id
        language = preference()
    }

    fun chooseLanguage(code: String) {
        language = code
        prefs[languageKey] = code
    }

    fun remove(model: VoiceModel) {
        if (file(model).exists() && !file(model).delete()) {
            error = "Could not remove ${model.name}"
            return
        }
        if (selected == model) select(null)
        save(installed - model)
    }

    private fun save(models: List<VoiceModel>) {
        installed = models
        prefs[INSTALLED] = Json.encodeToString(models)
    }

    fun loadCatalog(refresh: Boolean = false) {
        if (loading || (!refresh && downloads.isNotEmpty())) return
        loading = true
        scope.launch {
            try {
                downloads = withContext(Dispatchers.IO) { catalog(context, refresh) }
            } catch (e: Exception) {
                ensureActive()
                error = "Could not load model catalog: ${e.message}"
            } finally {
                loading = false
            }
        }
    }

    internal fun download(item: Download) =
        install(Transfer(item.name, item.filename)) { part ->
            val id = item.fetch { input, checksum ->
                val digest = copy(input, part, item.size)
                if (digest != checksum) throw IOException("Model verification failed")
                digest
            }
            VoiceModel(id, item.name, item.size, languages(part), item.filename, item.quant)
        }

    fun importFile(uri: Uri) =
        install(Transfer("Importing model", null)) { part ->
            val resolver = context.contentResolver
            val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            var name = "Imported model"
            var size: Long? = null
            resolver.query(uri, columns, null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0)?.removeSuffix(".gguf") ?: name
                    size = it.getLong(1).takeIf { n -> n > 0 }
                }
            }
            val id =
                resolver.openInputStream(uri)?.use { copy(it, part, size) }
                    ?: throw IOException("Cannot open model")
            VoiceModel(id, name, part.length(), languages(part))
        }

    private fun languages(file: File): List<String> =
        try {
            Speech.languages(file.absolutePath)?.toList()
                ?: throw IOException("Not a speech recognition model")
        } catch (_: IllegalStateException) {
            throw IOException("Unsupported model. Choose a transcribe.cpp GGUF file.")
        }

    private fun CoroutineScope.copy(input: InputStream, file: File, total: Long?): String {
        if (total != null && total > directory.usableSpace)
            throw IOException("Not enough space for this model")
        val hash = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        file.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (total != null && bytes > total) throw IOException("Unexpected model size")
                output.write(buffer, 0, count)
                hash.update(buffer, 0, count)
                if (total != null) {
                    val percent = (bytes * 100 / total).toInt()
                    if (transfer?.percent != percent) transfer = transfer?.copy(percent = percent)
                }
            }
        }
        ensureActive()
        if (bytes == 0L || total != null && bytes != total)
            throw IOException("Incomplete model file")
        return hash.digest().toHexString()
    }

    private fun install(pending: Transfer, load: CoroutineScope.(File) -> VoiceModel) {
        if (transfer != null) return
        transfer = pending
        error = null
        transferJob = scope.launch {
            val part = File(context.cacheDir, "${UUID.randomUUID()}.gguf")
            try {
                val model =
                    withContext(Dispatchers.IO) {
                        directory.mkdirs()
                        load(part)
                    }
                if (installed.any { it.id == model.id })
                    throw IOException("Model already installed")
                if (!part.renameTo(file(model))) throw IOException("Unable to save model")
                save(installed + model)
                select(model)
            } catch (_: LinkageError) {
                error = "On-device dictation is unavailable on this device"
            } catch (e: Exception) {
                ensureActive()
                error = e.message ?: "Could not install model"
            } finally {
                part.delete()
                transfer = null
            }
        }
    }

    fun cancel() {
        transferJob?.cancel()
    }

    fun dismissError() {
        error = null
    }
}
