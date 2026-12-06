package io.github.alvaroq.nfcdocumentreader.trustlistcli

import io.github.alvaroq.nfcdocumentreader.trustlistcli.Fixtures.Authority
import io.github.alvaroq.nfcdocumentreader.trustlistcli.Fixtures.Signer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandLineTest {
    private val folder: File = Files.createTempDirectory("trust-anchors-test").toFile().apply { deleteOnExit() }
    private val publisher = Authority("Publisher CSCA")
    private val listed = listOf(Authority("CSCA One").certificate, publisher.certificate)
    private val list = Fixtures.masterList(Signer(publisher), listed)
    private val issuerFile = File(folder, "issuer.cer").apply { writeBytes(publisher.certificate.encoded) }
    private val listFile = File(folder, "list.ml").apply { writeBytes(list) }
    private val output = File(folder, "anchors")
    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun tool(vararg args: String): Int = run(arrayOf(*args), PrintStream(out), PrintStream(err))

    @Test
    fun writesOneDerFilePerCertificateNamedByItsFingerprint() {
        val code = tool("--input", listFile.path, "--issuer", issuerFile.path, "--output", output.path)

        assertEquals("", err.toString())
        assertEquals(0, code)
        assertEquals(listed.map { sha256(it.encoded) + ".cer" }.sorted(), output.list()!!.sorted())
        for (certificate in listed) {
            assertContentEquals(certificate.encoded, File(output, sha256(certificate.encoded) + ".cer").readBytes())
        }
        assertContains(out.toString(), "2 certificates written")
        assertContains(out.toString(), "issuer verified")
    }

    @Test
    fun readsTheListFromAZipWithOneMasterList() {
        val zip = File(folder, "list.zip")
        ZipOutputStream(zip.outputStream()).use {
            it.putNextEntry(ZipEntry("readme.txt")); it.write(1); it.closeEntry()
            it.putNextEntry(ZipEntry("20260101_Masterlist.ml")); it.write(list); it.closeEntry()
        }

        assertEquals(0, tool("--input", zip.path, "--issuer", issuerFile.path, "--output", output.path))
        assertEquals(2, output.list()!!.size)
    }

    @Test
    fun aZipWithMoreThanOneMasterListOrNoneIsRefused() {
        val two = File(folder, "two.zip")
        ZipOutputStream(two.outputStream()).use {
            it.putNextEntry(ZipEntry("a.ml")); it.write(list); it.closeEntry()
            it.putNextEntry(ZipEntry("b.ML")); it.write(list); it.closeEntry()
        }
        val none = File(folder, "none.zip")
        ZipOutputStream(none.outputStream()).use { it.putNextEntry(ZipEntry("readme.txt")); it.write(1); it.closeEntry() }

        assertEquals(1, tool("--input", two.path, "--issuer", issuerFile.path, "--output", output.path))
        assertContains(err.toString(), "exactly one .ml file, it holds more")
        assertEquals(1, tool("--input", none.path, "--issuer", issuerFile.path, "--output", output.path))
        assertContains(err.toString(), "it holds none")
        assertFalse(output.exists())
    }

    @Test
    fun aRefusedListWritesNothingAndExitsWithOne() {
        val stranger = File(folder, "stranger.cer").apply { writeBytes(Authority("Publisher CSCA").certificate.encoded) }

        val code = tool("--input", listFile.path, "--issuer", stranger.path, "--output", output.path)

        assertEquals(1, code)
        assertContains(err.toString(), "issuer")
        assertEquals("", out.toString())
        assertFalse(output.exists())
    }

    @Test
    fun aWrongExpectedDigestRefusesTheInput() {
        val wrong = "00".repeat(32)

        assertEquals(1, tool("--input", listFile.path, "--issuer", issuerFile.path, "--output", output.path, "--sha256", wrong))
        assertContains(err.toString(), "SHA-256")
        assertFalse(output.exists())

        assertEquals(0, tool("--input", listFile.path, "--issuer", issuerFile.path, "--output", output.path, "--sha256", sha256(list)))
    }

    @Test
    fun skippingTheIssuerCheckIsNamedAndSaidInTheOutput() {
        assertEquals(2, tool("--input", listFile.path, "--output", output.path))
        assertContains(err.toString(), "--skip-issuer-check")
        assertFalse(output.exists())

        assertEquals(0, tool("--input", listFile.path, "--output", output.path, "--skip-issuer-check"))
        assertContains(out.toString(), "ISSUER NOT VERIFIED")
    }

    @Test
    fun anOutputFolderWithFilesIsNotTouched() {
        output.mkdirs()
        File(output, "kept.txt").writeText("kept")

        assertEquals(1, tool("--input", listFile.path, "--issuer", issuerFile.path, "--output", output.path))
        assertContains(err.toString(), "not empty")
        assertEquals(listOf("kept.txt"), output.list()!!.toList())
    }

    @Test
    fun wrongUsageExitsWithTwoAndShowsTheHelp() {
        assertEquals(2, tool("--input", listFile.path))
        assertContains(err.toString(), "Usage: trust-list-cli")
        assertEquals(2, tool("--input", listFile.path, "--output", output.path, "--issuer", issuerFile.path, "--nonsense"))
        assertEquals(2, tool("--input", "http://example.invalid/list.ml", "--issuer", issuerFile.path, "--output", output.path))
        assertEquals(2, tool("--input", listFile.path, "--issuer", issuerFile.path, "--skip-issuer-check", "--output", output.path))
        assertFalse(output.exists())

        out.reset()
        assertEquals(0, tool("--help"))
        assertTrue(out.toString().startsWith("Usage: trust-list-cli"))
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
