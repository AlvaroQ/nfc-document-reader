import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider

/**
 * Fails when a module ships a dependency that was not reviewed, or one under
 * a licence its policy does not accept.
 *
 * The allowlist has one `group:name licence` entry per line (`group:*` covers
 * a whole group; `#` starts a comment). Every external dependency of the
 * production classpaths must be listed, and its licence must be one of
 * [acceptedLicenses]: adding a dependency therefore needs a deliberate edit
 * of the allowlist, where an LGPL or GPL entry cannot pass for the core.
 */
@CacheableTask
abstract class CheckDependencyLicenses : DefaultTask() {
    /** `group:name` of every external module on the production classpaths. */
    @get:Input
    abstract val dependencies: SetProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val allowlist: RegularFileProperty

    /** SPDX identifiers this module may ship. */
    @get:Input
    abstract val acceptedLicenses: SetProperty<String>

    @TaskAction
    fun check() {
        val entries = allowlist.get().asFile.readLines()
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size != 2) throw GradleException("Malformed allowlist entry: '$line'")
                parts[0] to parts[1]
            }
        val accepted = acceptedLicenses.get()
        val problems = dependencies.get().sorted().mapNotNull { dependency ->
            val license = entries.firstOrNull { (pattern, _) -> matches(pattern, dependency) }?.second
            when {
                license == null -> "$dependency is not in the allowlist"
                license !in accepted -> "$dependency is under $license, which this module must not ship"
                else -> null
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Dependency licence check failed for ${path}:\n" + problems.joinToString("\n") { "  - $it" },
            )
        }
    }

    private fun matches(pattern: String, dependency: String): Boolean =
        if (pattern.endsWith(":*")) dependency.startsWith(pattern.removeSuffix("*")) else pattern == dependency

    companion object {
        val PERMISSIVE = setOf("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC")
        val PERMISSIVE_AND_LGPL = PERMISSIVE + setOf("LGPL-3.0-or-later", "LGPL-2.1-or-later", "LGPL-2.1-only")

        /**
         * Google's terms for ML Kit and the Google Play services client libraries
         * it brings: not open-source licences. Only the consumer app's check
         * accepts them ([APP]); no published module may.
         */
        val GOOGLE_PROPRIETARY = setOf("ML-Kit-Terms-of-Service", "Android-SDK-License")

        /** The consumer app (app/shared): never published, built and distributed by whoever uses it. */
        val APP = PERMISSIVE_AND_LGPL + GOOGLE_PROPRIETARY
    }
}

private val PRODUCTION_CLASSPATH = Regex("(?i).*(runtimeClasspath|compileClasspath|compileKlibraries)$")

/**
 * Registers `checkDependencyLicenses` over every production classpath of the
 * project (test classpaths excluded) and makes `check` depend on it.
 */
fun Project.registerDependencyLicenseCheck(accepted: Set<String>): TaskProvider<CheckDependencyLicenses> {
    val task = tasks.register("checkDependencyLicenses", CheckDependencyLicenses::class.java) {
        group = "verification"
        description = "Checks that every shipped dependency is reviewed and under an accepted licence."
        allowlist.set(rootProject.layout.projectDirectory.file("gradle/license-allowlist.txt"))
        acceptedLicenses.set(accepted)
        val roots = configurations
            .matching { it.isCanBeResolved && PRODUCTION_CLASSPATH.matches(it.name) && !it.name.contains("test", ignoreCase = true) }
            .map { it.incoming.resolutionResult.rootComponent }
        dependencies.set(
            provider {
                roots.flatMap { externalModules(it.get()) }.toSet()
            },
        )
    }
    tasks.matching { it.name == "check" }.configureEach { dependsOn(task) }
    return task
}

private fun externalModules(root: ResolvedComponentResult): Set<String> {
    val seen = mutableSetOf<ResolvedComponentResult>()
    val modules = mutableSetOf<String>()
    val pending = ArrayDeque(listOf(root))
    while (pending.isNotEmpty()) {
        val component = pending.removeFirst()
        if (!seen.add(component)) continue
        (component.id as? ModuleComponentIdentifier)?.let { modules += "${it.group}:${it.module}" }
        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { pending += it.selected }
    }
    return modules
}
