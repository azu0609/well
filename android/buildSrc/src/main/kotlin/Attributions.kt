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
            mapOf("hash" to hash, "name" to name, "content" to unwrap(text.readText())),
        )

    private fun unwrap(text: String) =
        text.trim().replace(Regex("(?<=.{50})\n(?!Copyright)(?=\\S)"), " ")

    private fun write(path: String, json: Map<String, Any>) =
        config.file(path).get().asFile.run {
            parentFile.mkdirs()
            writeText(JsonOutput.toJson(json))
        }
}
