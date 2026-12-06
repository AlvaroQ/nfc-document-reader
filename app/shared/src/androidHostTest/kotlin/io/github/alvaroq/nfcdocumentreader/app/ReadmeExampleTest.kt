package io.github.alvaroq.nfcdocumentreader.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ReadmeExample.kt must hold the Kotlin example of the repository README, so
 * that the example is compiled against the library. This test fails when the
 * README changes and the file does not follow (the compiler fails when the
 * library changes under both).
 */
class ReadmeExampleTest {
    private fun normalised(lines: List<String>) = lines.map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }

    private fun readmeExample(): List<String> {
        val readme = File("../../README.md").readLines()
        val heading = readme.indexOfFirst { it.trim() == "## Use (Android)" }
        assertTrue(heading >= 0, "README.md has no '## Use (Android)' section")
        val start = (heading until readme.size).first { readme[it].trim() == "```kotlin" }
        val end = (start + 1 until readme.size).first { readme[it].trim() == "```" }
        return normalised(readme.subList(start + 1, end))
    }

    @Test
    fun theFileHoldsEveryLineOfTheReadmeExampleInOrder() {
        val source = normalised(
            File("src/androidMain/kotlin/io/github/alvaroq/nfcdocumentreader/app/ReadmeExample.kt").readLines(),
        )
        var next = 0
        val missing = readmeExample().filter { line ->
            val found = (next until source.size).firstOrNull { source[it] == line }
            if (found != null) next = found + 1
            found == null
        }

        assertEquals(emptyList(), missing, "lines of the README example missing from ReadmeExample.kt")
    }
}
