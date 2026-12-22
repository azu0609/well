import groovy.json.JsonSlurper
import java.io.StringReader
import java.math.BigDecimal
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import org.xml.sax.InputSource

// Solar, from the Iconify package the flake pins: the icons solar.txt names as Kotlin for the UI,
// and every bold duotone one as a resource for hosts to pick from: an index of names to search,
// and each icon's paths on its own, read only once it's shown.
abstract class SolarIcons : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val iconify: DirectoryProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val names: RegularFileProperty

    @get:OutputDirectory abstract val code: DirectoryProperty

    @get:OutputDirectory abstract val resources: DirectoryProperty

    private data class Style(
        val fill: Boolean = true,
        val stroke: Boolean = false,
        val evenOdd: Boolean = false,
        val alpha: BigDecimal = BigDecimal.ONE,
        val width: String = "1",
        val cap: String = "butt",
        val join: String = "miter",
    )

    private class Shape(val path: String, val style: Style)

    @TaskAction
    fun generate() {
        val set = JsonSlurper().parse(iconify.file("icons.json").get().asFile) as Map<*, *>
        @Suppress("UNCHECKED_CAST") val icons = set["icons"] as Map<String, Map<String, Any>>
        val metadata = JsonSlurper().parse(iconify.file("metadata.json").get().asFile) as Map<*, *>
        @Suppress("UNCHECKED_CAST")
        val categories = metadata["categories"] as Map<String, List<String>>
        fun shapes(name: String): List<Shape> {
            val icon = icons[name] ?: error("Solar has no $name")
            val body = "<svg>${icon["body"]}</svg>"
            val svg =
                DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(InputSource(StringReader(body)))
                    .documentElement
            return buildList { draw(name, svg, Style()) }
        }

        val glyphs = names.get().asFile.readLines().map(String::trim).filter(String::isNotEmpty)
        code.get().file("computer/bake/well/design/Solar.kt").asFile.apply {
            parentFile.mkdirs()
            writeText(solarKt(glyphs.associateWith(::shapes)))
        }

        resources.get().asFile.deleteRecursively()
        val pictograms = resources.get().dir("pictograms").asFile
        val index = categories.flatMap { (category, names) ->
            names
                .filter { it.endsWith("-bold-duotone") && icons[it]?.get("hidden") != true }
                .map { name ->
                    val paths =
                        shapes(name).map { shape ->
                            val style = shape.style
                            check(!style.stroke) { "$name strokes, which pictograms don't" }
                            val rule = if (style.evenOdd) "evenodd" else "nonzero"
                            "${style.alpha.toPlainString()} $rule ${shape.path}"
                        }
                    pictograms.resolve("solar/$name").apply {
                        parentFile.mkdirs()
                        writeText(paths.joinToString("\n", postfix = "\n"))
                    }
                    "$category\tsolar:$name"
                }
        }
        pictograms.resolve("index.tsv").writeText(index.joinToString("\n", postfix = "\n"))
    }

    private fun MutableList<Shape>.draw(icon: String, element: Element, inherited: Style) {
        if (element.tagName == "defs") {
            // A clip to the whole 24×24 box changes nothing.
            val clips = element.children()
            check(
                clips.all { clip ->
                    val rect = clip.children().singleOrNull()
                    clip.tagName == "clipPath" &&
                        rect?.tagName == "rect" &&
                        rect.getAttribute("width") == "24" &&
                        rect.getAttribute("height") == "24" &&
                        !rect.hasAttribute("x") &&
                        !rect.hasAttribute("y")
                }
            ) {
                "$icon clips"
            }
            return
        }
        val style = style(icon, element, inherited)
        fun shape(path: String) {
            check(style.fill != style.stroke) {
                "$icon has a shape that isn't just filled or stroked"
            }
            add(Shape(path, style))
        }
        fun ellipse(rx: String, ry: String) {
            val cx = BigDecimal(element.getAttribute("cx"))
            val cy = BigDecimal(element.getAttribute("cy"))
            val x = BigDecimal(rx)
            val arc = "a$rx $ry 0 1 0"
            shape(
                "M${(cx - x).toPlainString()} ${cy.toPlainString()}$arc ${(x + x).toPlainString()} 0$arc ${(-x - x).toPlainString()} 0Z"
            )
        }
        when (element.tagName) {
            "svg",
            "g" -> element.children().forEach { draw(icon, it, style) }
            "path" -> shape(element.getAttribute("d"))
            "circle" -> element.getAttribute("r").let { ellipse(it, it) }
            "ellipse" -> ellipse(element.getAttribute("rx"), element.getAttribute("ry"))
            else -> error("$icon has a <${element.tagName}>")
        }
    }

    private fun style(icon: String, element: Element, inherited: Style): Style {
        fun paint(value: String) =
            when (value) {
                "currentColor" -> true
                "none" -> false
                else -> error("$icon paints $value")
            }
        var style = inherited
        for (i in 0 until element.attributes.length) {
            val attribute = element.attributes.item(i)
            val value = attribute.nodeValue
            style =
                when (attribute.nodeName) {
                    "fill" -> style.copy(fill = paint(value))
                    "stroke" -> style.copy(stroke = paint(value))
                    "fill-rule" -> style.copy(evenOdd = value == "evenodd")
                    "opacity" -> style.copy(alpha = style.alpha * BigDecimal(value))
                    "stroke-width" -> style.copy(width = value)
                    "stroke-linecap" -> style.copy(cap = value)
                    "stroke-linejoin" -> style.copy(join = value)
                    "d",
                    "cx",
                    "cy",
                    "r",
                    "rx",
                    "ry",
                    "clip-rule",
                    "clip-path" -> style
                    else -> error("$icon has a ${attribute.nodeName}")
                }
        }
        return style
    }

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun solarKt(glyphs: Map<String, List<Shape>>): String = buildString {
        appendLine("// Generated from solar.txt. Solar Icons by 480 Design")
        appendLine("// (https://www.figma.com/community/file/1166831539721848736), CC BY 4.0.")
        appendLine("package computer.bake.well.design")
        appendLine()
        appendLine("import androidx.compose.ui.graphics.StrokeCap")
        appendLine("import androidx.compose.ui.graphics.StrokeJoin")
        appendLine("import androidx.compose.ui.graphics.vector.ImageVector")
        appendLine()
        appendLine("object Solar {")
        for ((name, shapes) in glyphs) {
            val property = name.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }
            appendLine("    val $property: ImageVector by lazy {")
            appendLine("        icon(\"$property\") {")
            for (shape in shapes) {
                val style = shape.style
                val alpha = style.alpha.toPlainString()
                val arguments = buildList {
                    add("\"${shape.path}\"")
                    if (alpha != "1") add("alpha = ${alpha}f")
                    if (style.fill) {
                        if (style.evenOdd) add("evenOdd = true")
                    } else {
                        if (style.width != "1.5") add("width = ${style.width}f")
                        if (style.cap != "round")
                            add("cap = StrokeCap.${style.cap.replaceFirstChar(Char::uppercase)}")
                        if (style.join != "miter")
                            add("join = StrokeJoin.${style.join.replaceFirstChar(Char::uppercase)}")
                    }
                }
                appendLine(
                    "            ${if (style.fill) "fill" else "stroke"}(${arguments.joinToString()})"
                )
            }
            appendLine("        }")
            appendLine("    }")
            appendLine()
        }
        appendLine("}")
    }
}
