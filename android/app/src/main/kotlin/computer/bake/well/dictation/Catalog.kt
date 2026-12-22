package computer.bake.well.dictation

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import computer.bake.well.R
import computer.bake.well.net.WellException
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val metadataJson = Json { ignoreUnknownKeys = true }

// Models to recommend by variant, each with the quant of it to recommend, if any.
internal val Recommended: Map<String, String?> = mapOf("cohere-transcribe-2.0-nano" to "Q8_0")

internal data class Download(
    val variant: String,
    val name: String,
    val repo: String,
    val filename: String,
    val quant: String,
    val size: Long,
    val languages: Int,
    val streaming: Boolean,
    val license: String,
) {
    fun <T> fetch(write: (InputStream, String) -> T): T {
        val metadata =
            request("https://huggingface.co/api/models/$repo?blobs=true") { it.smallText() }
        val model = metadataJson.decodeFromString<Repository>(metadata)
        val sha = model.siblings.firstOrNull { it.rfilename == filename }?.lfs?.sha256
        if (
            sha == null ||
                !sha.matches(Regex("[a-f0-9]{64}")) ||
                !model.sha.matches(Regex("[a-f0-9]{40}"))
        )
            throw WellException(R.string.no_checksum, filename)
        return request("https://huggingface.co/$repo/resolve/${model.sha}/$filename") {
            write(it, sha)
        }
    }
}

@Serializable private data class Repository(val sha: String, val siblings: List<Sibling>)

@Serializable private data class Sibling(val rfilename: String, val lfs: Lfs? = null)

@Serializable private data class Lfs(val sha256: String)

private const val CATALOG =
    "https://github.com/handy-computer/transcribe.cpp/releases/latest/download/catalog.db"
private const val LIMIT = 8 * 1024 * 1024

internal fun catalog(context: Context, refresh: Boolean): List<Download> {
    val file = File(context.filesDir, "catalog.db")
    if (!refresh && file.exists()) return readCatalog(file)
    val part = File(context.filesDir, "catalog.db.part")
    try {
        if (refresh) {
            val checksum = request("$CATALOG.sha256") { it.smallText().substringBefore(' ') }
            val bytes = request(CATALOG) { it.readNBytes(LIMIT + 1) }
            if (
                bytes.size > LIMIT ||
                    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString() != checksum
            )
                throw WellException(R.string.catalog_unverified)
            part.writeBytes(bytes)
        } else {
            context.assets.open("catalog.db").use { input ->
                part.outputStream().use { input.copyTo(it) }
            }
        }
        val downloads = readCatalog(part)
        if (downloads.isEmpty() || !part.renameTo(file))
            throw WellException(R.string.catalog_not_installed)
        return downloads
    } finally {
        part.delete()
    }
}

private fun readCatalog(file: File): List<Download> {
    val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
    val query =
        """
        SELECT m.variant, display_name, published_repo, filename, quant, size_bytes,
               (SELECT count(*) FROM model_languages l WHERE l.variant=m.variant),
               (SELECT supported FROM capabilities s WHERE s.variant=m.variant AND capability='streaming'),
               license_display
        FROM models m JOIN downloads USING (variant) JOIN capabilities USING (variant)
        WHERE capability='transcribe' AND supported=1
        ORDER BY display_name COLLATE NOCASE, size_bytes
    """
    return SQLiteDatabase.openDatabase(file.path, null, flags).use { db ->
        db.rawQuery(query, null).use { rows ->
            buildList {
                val repository = Regex("handy-computer/[A-Za-z0-9_.-]+")
                val filename = Regex("[A-Za-z0-9_.-]+\\.gguf")
                while (rows.moveToNext()) {
                    val repo = rows.getString(2) ?: continue
                    val name = rows.getString(3)
                    if (!repository.matches(repo) || !filename.matches(name)) continue
                    add(
                        Download(
                            rows.getString(0),
                            rows.getString(1),
                            repo,
                            name,
                            rows.getString(4),
                            rows.getLong(5),
                            rows.getInt(6),
                            rows.getInt(7) == 1,
                            rows.getString(8),
                        )
                    )
                }
            }
        }
    }
}

private fun InputStream.smallText() = readNBytes(LIMIT).decodeToString().trim()

private fun <T> request(url: String, read: (InputStream) -> T): T {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    try {
        if (connection.responseCode != 200)
            throw WellException(R.string.download_failed, connection.responseCode)
        return connection.inputStream.use(read)
    } finally {
        connection.disconnect()
    }
}
