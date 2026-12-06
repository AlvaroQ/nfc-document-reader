package io.github.alvaroq.nfcdocumentreader.testchip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the Go engine (the `chipclient` program, see the build script) against a [SimulatedChip] served by a
 * [ChipServer] and asserts the results it prints. Values: 0 not available, 1 passed, 2 failed.
 */
class ChipClientTest {
    private val key = listOf("-mrz", "L898902C3,740812,120415")

    private class Run(val chip: SimulatedChip, private val lines: Map<String, String>) {
        operator fun get(name: String): String? = lines[name]
        fun int(name: String): Int = checkNotNull(lines[name]) { "no $name in the output" }.toInt()
        val files: Set<Int> get() = lines.keys.filter { it.startsWith("file") }.map { it.removePrefix("file").toInt() }.toSet()
    }

    private fun read(
        document: TestDocument,
        behaviour: ChipBehaviour = ChipBehaviour(),
        vararg arguments: String,
    ): Run {
        val chip = SimulatedChip(document, behaviour)
        ChipServer(chip).use { server ->
            val command = listOf(System.getProperty("chipclient"), "-chip", "127.0.0.1:${server.port}") + arguments
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readLines()
            val exitCode = process.waitFor()
            assertEquals(0, exitCode, "chipclient exited with $exitCode: ${output.joinToString(" | ")}")
            val lines = output.filter { "=" in it }.associate { it.substringBefore("=") to it.substringAfter("=") }
            return Run(chip, lines)
        }
    }

    private fun anchor(document: TestDocument): List<String> =
        listOf("-anchors", document.authorityCertificate.joinToString("") { "%02x".format(it) })

    @Test
    fun aDocumentWithItsOwnAuthorityAsAnchorPassesHashesSignatureAndChain() {
        val document = TestDocument.Builder().build()

        val run = read(document, ChipBehaviour(), *(key + anchor(document)).toTypedArray())

        assertEquals(0, run.int("failure"))
        assertEquals(1, run.int("hashes"))
        assertEquals(1, run.int("signature"))
        assertEquals(1, run.int("chain"))
        assertEquals(0, run.int("chainReason"))
    }

    @Test
    fun theAnchorOfAnotherAuthorityDoesNotPassTheChain() {
        val document = TestDocument.Builder().build()
        val other = TestDocument.Builder().build()

        val run = read(document, ChipBehaviour(), *(key + anchor(other)).toTypedArray())

        assertEquals(1, run.int("hashes"))
        assertEquals(1, run.int("signature"))
        assertEquals(2, run.int("chain"), "failed, not passed")
        assertEquals(0, run.int("chainReason"), "a plain failure: the authority is not the one that signed")
    }

    @Test
    fun aDataGroupChangedAfterSigningFailsTheHashesButNotTheSignature() {
        val document = TestDocument.Builder().build()
        document.replaceFile(FileId.DG1, document.file(FileId.DG1)!!.also { it[10] = 'X'.code.toByte() })

        val run = read(document, ChipBehaviour(), *key.toTypedArray())

        assertEquals(2, run.int("hashes"))
        assertEquals(1, run.int("signature"))
    }

    @Test
    fun paceAndChipAuthenticationOnAGenuineDocumentGiveChipPassed() {
        for (tripleDes in listOf(false, true)) {
            val document = TestDocument.Builder().apply {
                pace = Curve.BRAINPOOL_P256R1
                chipAuthentication = Curve.BRAINPOOL_P256R1
                chipAuthenticationTripleDes = tripleDes
            }.build()

            val run = read(document, ChipBehaviour(), *key.toTypedArray())

            assertEquals(0, run.int("failure"), "tripleDes=$tripleDes")
            assertEquals("true", run["paceSucceeded"], "tripleDes=$tripleDes")
            assertEquals(1, run.int("chip"), "tripleDes=$tripleDes")
            assertEquals(0, run.int("chipReason"), "tripleDes=$tripleDes")
            assertEquals(1, run.int("chipMethod"), "tripleDes=$tripleDes")
            assertEquals(1, run.int("hashes"), "tripleDes=$tripleDes")
        }
    }

    @Test
    fun activeAuthenticationOnAGenuineDocumentGivesChipPassed() {
        val document = TestDocument.Builder().apply { activeAuthentication = true }.build()

        val run = read(document, ChipBehaviour(), *key.toTypedArray())

        assertEquals(1, run.int("chip"))
        assertEquals(3, run.int("chipMethod"))
        assertEquals(0, run.int("chipReason"))
        assertTrue(checkNotNull(run["aaSignature"]).isNotEmpty(), "the signature is returned")
    }

    @Test
    fun aCloneThatLacksTheChipAuthenticationKeyGivesChipFailed() {
        val document = TestDocument.Builder().apply {
            pace = Curve.BRAINPOOL_P256R1
            chipAuthentication = Curve.BRAINPOOL_P256R1
        }.build()

        val run = read(document, ChipBehaviour().apply { cloneChipAuthentication = true }, *key.toTypedArray())

        assertEquals(2, run.int("chip"))
    }

    @Test
    fun hidingTheChipAuthenticationFilesFailsTheHashesAndIsUnreadableNotUnoffered() {
        val document = TestDocument.Builder().apply {
            pace = Curve.BRAINPOOL_P256R1
            chipAuthentication = Curve.BRAINPOOL_P256R1
            activeAuthentication = true
        }.build()
        val behaviour = ChipBehaviour().apply { hiddenFiles = setOf(FileId.DG14, FileId.DG15) }

        val run = read(document, behaviour, *(key + listOf("-datagroups", "1,14,15")).toTypedArray())

        assertEquals(2, run.int("hashes"))
        assertEquals(0, run.int("chip"))
        assertEquals(2, run.int("chipReason"), "unreadable (2), never not offered (1)")
    }

    @Test
    fun hidingDataGroup1FailsTheHashes() {
        val document = TestDocument.Builder().build()
        val behaviour = ChipBehaviour().apply { hiddenFiles = setOf(FileId.DG1) }

        val run = read(document, behaviour, *key.toTypedArray())

        assertEquals(2, run.int("hashes"))
        assertNull(run["file1"], "the hidden file is not returned")
    }

    @Test
    fun askingOnlyForDataGroup1NeverSelectsDataGroup2AndStillPassesTheHashes() {
        val document = TestDocument.Builder().build()

        val run = read(document, ChipBehaviour(), *(key + listOf("-datagroups", "1")).toTypedArray())

        assertEquals(1, run.int("hashes"))
        assertTrue(FileId.DG1 in run.chip.selectedFiles, "DG1 is selected")
        assertTrue(FileId.DG2 !in run.chip.selectedFiles, "DG2 is never selected: ${run.chip.selectedFiles}")
        assertNotNull(run["file1"], "DG1 is returned")
        assertNull(run["file2"], "DG2 is not returned")
    }

    @Test
    fun aWrongKeyIsRefusedAndNoFileIsReturned() {
        val document = TestDocument.Builder().build()

        val run = read(document, ChipBehaviour(), "-mrz", "L898902C3,740812,120416")

        assertNotEquals(0, run.int("failure"))
        assertEquals(emptySet(), run.files)
    }
}
