import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element

/**
 * Checks a local publication directory against what a Maven repository
 * expects: every file in [expectedFiles] exists, and every POM among them
 * carries the metadata a Maven repository expects (name, description, url,
 * licence, developer, scm). When signed, every file also needs its signature. Nothing is uploaded: the
 * directory is a file repository inside `build/`.
 */
abstract class VerifyPublication : DefaultTask() {
    /** The publication directory (output of the publish tasks, not an input). */
    @get:Internal
    abstract val repository: DirectoryProperty

    /** Repository-relative paths, such as `io/github/x/a/1.0/a-1.0.pom`. */
    @get:Input
    abstract val expectedFiles: ListProperty<String>

    /** Whether a signing key was given: then every file needs its `.asc` signature. */
    @get:Input
    abstract val signedExpected: Property<Boolean>

    @TaskAction
    fun verify() {
        val root = repository.get().asFile
        val problems = mutableListOf<String>()
        val files = expectedFiles.get()
        val expected = if (signedExpected.get()) files + files.map { "$it.asc" } else files
        expected.sorted().forEach { path ->
            val file = root.resolve(path)
            when {
                !file.isFile -> problems += "missing file: $path"
                file.length() == 0L -> problems += "empty file: $path"
                path.endsWith(".pom") -> problems += pomProblems(path, file)
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Publication check failed for $path:\n" + problems.joinToString("\n") { "  - $it" },
            )
        }
    }

    private fun pomProblems(path: String, pom: java.io.File): List<String> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val project = factory.newDocumentBuilder().parse(pom).documentElement
        fun text(vararg names: String): String? {
            var element: Element = project
            for (name in names) {
                element = (0 until element.childNodes.length)
                    .map { element.childNodes.item(it) }
                    .filterIsInstance<Element>()
                    .firstOrNull { it.tagName == name } ?: return null
            }
            return element.textContent.trim().takeIf { it.isNotEmpty() }
        }
        fun firstChild(parent: String, child: String, vararg names: String): String? {
            val container = (0 until project.childNodes.length).map { project.childNodes.item(it) }
                .filterIsInstance<Element>().firstOrNull { it.tagName == parent } ?: return null
            val entry = (0 until container.childNodes.length).map { container.childNodes.item(it) }
                .filterIsInstance<Element>().firstOrNull { it.tagName == child } ?: return null
            var element: Element = entry
            for (name in names) {
                element = (0 until element.childNodes.length).map { element.childNodes.item(it) }
                    .filterIsInstance<Element>().firstOrNull { it.tagName == name } ?: return null
            }
            return element.textContent.trim().takeIf { it.isNotEmpty() }
        }
        val values = mapOf(
            "name" to text("name"),
            "description" to text("description"),
            "url" to text("url"),
            "licenses/license/name" to firstChild("licenses", "license", "name"),
            "licenses/license/url" to firstChild("licenses", "license", "url"),
            "developers/developer/id" to firstChild("developers", "developer", "id"),
            "developers/developer/name" to firstChild("developers", "developer", "name"),
            "developers/developer/url" to firstChild("developers", "developer", "url"),
            "scm/connection" to text("scm", "connection"),
            "scm/developerConnection" to text("scm", "developerConnection"),
            "scm/url" to text("scm", "url"),
        )
        return values.filterValues { it == null }.keys.map { "$path: POM lacks <$it>" }
    }
}
