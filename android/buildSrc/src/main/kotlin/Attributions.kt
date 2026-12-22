import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

// Config for AboutLibraries: what ships without being a Maven dependency, and the license texts.
abstract class Attributions : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val transcribe: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconify: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val spdx: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val notices: DirectoryProperty

    @get:Input abstract val licenses: SetProperty<String>

    @get:OutputDirectory abstract val config: DirectoryProperty

    @TaskAction
    fun generate() {
        config.get().asFile.deleteRecursively()
        for (id in licenses.get()) license(id, id, spdx.file("$id.txt").get().asFile)
        license("MIT", "MIT", notices.file("MaterialKolor").get().asFile)
        for (library in vendored) {
            license(library.name, "MIT", library.source(this).file(library.notice).get().asFile)
            library(library.name, library.website, library.name)
        }
        val solar = JsonSlurper().parse(iconify.file("info.json").get().asFile) as Map<*, *>
        val author = solar["author"] as Map<*, *>
        val license = solar["license"] as Map<*, *>
        library(
            "${solar["name"]} Icons by ${author["name"]}",
            "${author["url"]}",
            "${license["spdx"]}",
        )
    }

    private fun library(name: String, website: String, license: String) =
        write(
            "libraries/$name.json",
            mapOf(
                "uniqueId" to name,
                "name" to name,
                "website" to website,
                "licenses" to listOf(license),
            ),
        )

    private fun license(hash: String, name: String, text: File) =
        write(
            "licenses/$hash.json",
            mapOf("hash" to hash, "name" to name, "content" to unwrap(notice(text.readLines()))),
        )

    // A source file's notice is the comment it opens with.
    private fun notice(lines: List<String>): String {
        val comment = lines.takeWhile { it.startsWith("//") }.map { it.drop(2).trim() }
        return comment.ifEmpty { lines }.joinToString("\n")
    }

    private fun unwrap(text: String) =
        text.trim().replace(Regex("(?<=.{50})\n(?!Copyright)(?=\\S)"), " ")

    private fun write(path: String, json: Map<String, Any>) =
        config.file(path).get().asFile.run {
            parentFile.mkdirs()
            writeText(JsonOutput.toJson(json))
        }

    class Vendored(
        val name: String,
        val website: String,
        val notice: String,
        val source: (Attributions) -> DirectoryProperty = Attributions::transcribe,
    )

    companion object {
        val vendored =
            listOf(
                Vendored(
                    "transcribe.cpp",
                    "https://github.com/handy-computer/transcribe.cpp",
                    "LICENSE",
                ),
                Vendored("ggml", "https://github.com/ggml-org/ggml", "ggml/LICENSE"),
                Vendored(
                    "llamafile",
                    "https://github.com/mozilla-ai/llamafile",
                    "ggml/src/ggml-cpu/llamafile/sgemm.cpp",
                ),
                Vendored(
                    "YaRN",
                    "https://github.com/jquesnelle/yarn",
                    "YaRN",
                    Attributions::notices,
                ),
                Vendored(
                    "miniz",
                    "https://github.com/richgel999/miniz",
                    "src/third_party/miniz/LICENSE",
                ),
                Vendored(
                    "Silero VAD",
                    "https://github.com/snakers4/silero-vad",
                    "src/third_party/silero_vad/LICENSE",
                ),
            )
    }
}
