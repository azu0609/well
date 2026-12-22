package computer.bake.well.dictation

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.bake.well.R
import computer.bake.well.net.WellException
import computer.bake.well.net.reason
import computer.bake.well.platform.Prefs
import computer.bake.well.text.Joined
import computer.bake.well.text.Phrase
import computer.bake.well.text.Verbatim
import computer.bake.well.text.phrase
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.receiveAsFlow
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

internal class Transfer(val name: Phrase, val quant: String?, val filename: String?) {
    var percent by mutableStateOf<Int?>(null)
        internal set

    internal var job: Job? = null

    fun cancel() {
        job?.cancel()
    }
}

class DictationModels(
    private val context: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    private val directory = File(context.filesDir, "dictation")
    private val storage = context.getSystemService(StorageManager::class.java)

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

    // Null until the catalog has been looked for.
    internal var downloads by mutableStateOf<List<Download>?>(null)
        private set

    private var cataloging: Job? = null

    internal var transfers by mutableStateOf(emptyList<Transfer>())
        private set

    var loading by mutableStateOf(false)
        private set

    private val failures = Channel<Phrase>(Channel.UNLIMITED)
    val errors = failures.receiveAsFlow()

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
            failures.trySend(phrase(R.string.model_not_removed, model.name))
            return
        }
        if (selected == model) select(null)
        save(installed - model)
    }

    private fun save(models: List<VoiceModel>) {
        installed = models
        prefs[INSTALLED] = Json.encodeToString(models)
    }

    init {
        // Downloads cut short by the process dying leave these behind.
        directory.listFiles { file -> file.extension == "part" }?.forEach(File::delete)
    }

    fun loadCatalog(refresh: Boolean = false) {
        if (cataloging?.isActive == true || !refresh && !downloads.isNullOrEmpty()) return
        cataloging = scope.launch {
            try {
                val saved =
                    if (refresh) null else withContext(Dispatchers.IO) { readCatalog(context) }
                loading = saved == null
                downloads = saved ?: withContext(Dispatchers.IO) { fetchCatalog(context) }
            } catch (_: LinkageError) {
                failures.trySend(phrase(R.string.dictation_unavailable))
            } catch (e: Exception) {
                ensureActive()
                failures.trySend(phrase(R.string.catalog_not_loaded, e.reason))
            } finally {
                downloads = downloads.orEmpty()
                loading = false
            }
        }
    }

    internal fun download(item: Download) =
        install(Transfer(Verbatim(item.name), item.quant, item.filename)) { transfer, part ->
            val id = item.fetch { input, checksum ->
                val digest = copy(input, part, item.size, transfer)
                if (digest != checksum) throw WellException(R.string.model_unverified)
                digest
            }
            VoiceModel(id, item.name, item.size, languages(part), item.filename, item.quant)
        }

    fun importFile(uri: Uri) =
        install(Transfer(phrase(R.string.importing_model), null, null)) { transfer, part ->
            val resolver = context.contentResolver
            val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            var name = context.getString(R.string.imported_model)
            var size: Long? = null
            resolver.query(uri, columns, null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0)?.removeSuffix(".gguf") ?: name
                    size = it.getLong(1).takeIf { n -> n > 0 }
                }
            }
            val id =
                resolver.openInputStream(uri)?.use { copy(it, part, size, transfer) }
                    ?: throw WellException(R.string.model_unopenable)
            VoiceModel(id, name, part.length(), languages(part))
        }

    private fun languages(file: File): List<String> =
        try {
            Speech.languages(file.absolutePath)?.toList()
                ?: throw WellException(R.string.model_not_speech)
        } catch (_: IllegalStateException) {
            throw WellException(R.string.model_unsupported)
        }

    private fun CoroutineScope.copy(
        input: InputStream,
        file: File,
        total: Long?,
        transfer: Transfer,
    ): String {
        if (total != null && total > storage.getAllocatableBytes(storage.getUuidForPath(directory)))
            throw WellException(R.string.model_no_space)
        val hash = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        file.outputStream().use { output ->
            if (total != null) storage.allocateBytes(output.fd, total)
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (total != null && bytes > total) throw WellException(R.string.model_wrong_size)
                output.write(buffer, 0, count)
                hash.update(buffer, 0, count)
                if (total != null) transfer.percent = (bytes * 100 / total).toInt()
            }
        }
        ensureActive()
        if (bytes == 0L || total != null && bytes != total)
            throw WellException(R.string.model_incomplete)
        return hash.digest().toHexString()
    }

    private fun install(transfer: Transfer, load: CoroutineScope.(Transfer, File) -> VoiceModel) {
        if (transfer.filename != null && transfers.any { it.filename == transfer.filename }) return
        transfers += transfer
        transfer.job = scope.launch {
            val part = File(directory, "${UUID.randomUUID()}.part")
            try {
                val model =
                    withContext(Dispatchers.IO) {
                        directory.mkdirs()
                        load(transfer, part)
                    }
                if (installed.any { it.id == model.id })
                    throw WellException(R.string.model_already_installed)
                if (!part.renameTo(file(model))) throw WellException(R.string.model_not_saved)
                save(installed + model)
            } catch (_: LinkageError) {
                failures.trySend(phrase(R.string.dictation_unavailable))
            } catch (e: Exception) {
                ensureActive()
                val label =
                    Joined(listOfNotNull(transfer.name, transfer.quant?.let(::Verbatim)), " ")
                failures.trySend(phrase(R.string.failure, label, e.reason))
            } finally {
                part.delete()
                transfers -= transfer
            }
        }
    }
}
