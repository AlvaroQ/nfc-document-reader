package io.github.alvaroq.nfcdocumentreader.trustlistcli

import java.io.ByteArrayInputStream
import java.io.File
import java.io.PrintStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Duration
import java.util.zip.ZipInputStream
import kotlin.system.exitProcess

private const val USAGE = """Usage: trust-list-cli --input <file | https URL> --output <folder>
                     (--issuer <certificate file>... | --skip-issuer-check) [--sha256 <hex>]
       trust-list-cli --help

Verifies a CSCA master list and writes its certificates as DER files
(<SHA-256 of the certificate>.cer), ready to be given to the library as trust anchors.

  --input     The master list (.ml), or a zip that holds exactly one. A URL must be https.
  --issuer    Certificate (DER or PEM) of the authority that issued the master list signer:
              the CSCA of the publishing state. Get it through another channel than the
              list, and compare its fingerprint with the one the state publishes.
              Repeat the option to give several.
  --output    Folder to create. It must not exist yet, or be empty.
  --sha256    Expected SHA-256 of the input as downloaded; the input is refused when it differs.
  --skip-issuer-check
              Accept a list whose signer is not tied to a given issuer. The signature
              then proves nothing about who made the list: for inspection only.
              The files are still written and the exit status is still 0; the
              output says ISSUER NOT VERIFIED.

Exit status: 0 written, 1 refused (nothing is written), 2 wrong usage.
The listed certificates are written as published: expired ones are not removed.
"""

private const val MAX_INPUT = 64 * 1024 * 1024
private const val MAX_ZIP_ENTRIES = 1000

fun main(args: Array<String>) {
    exitProcess(run(args, System.out, System.err))
}

private class Usage(message: String) : Exception(message)

private class Arguments(
    val input: String,
    val issuers: List<String>,
    val output: File,
    val sha256: String?,
    val skipIssuerCheck: Boolean,
)

fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
    if (args.any { it == "--help" || it == "-h" }) {
        out.print(USAGE)
        return 0
    }
    val arguments = try {
        parse(args)
    } catch (usage: Usage) {
        err.println("trust-list-cli: ${usage.message}")
        err.print(USAGE)
        return 2
    }
    return try {
        val content = convert(arguments)
        val issuer = if (content.signerIssuerVerified) "issuer verified" else "ISSUER NOT VERIFIED: do not use these as trust anchors"
        out.println("${content.certificates.size} certificates written to ${arguments.output.path} (signature verified, $issuer)")
        out.println("Master list signer: ${content.signer.subjectX500Principal.name}, SHA-256 ${hex(sha256(content.signer.encoded))}")
        0
    } catch (refusal: MasterListException) {
        err.println("trust-list-cli: refused: ${refusal.message}")
        1
    }
}

private fun parse(args: Array<String>): Arguments {
    var input: String? = null
    var output: String? = null
    var sha256: String? = null
    var skip = false
    val issuers = mutableListOf<String>()
    var index = 0
    fun value(option: String): String =
        args.getOrNull(++index) ?: throw Usage("$option needs a value")
    while (index < args.size) {
        when (val option = args[index]) {
            "--input" -> input = value(option)
            "--output" -> output = value(option)
            "--issuer" -> issuers += value(option)
            "--sha256" -> sha256 = value(option).lowercase()
            "--skip-issuer-check" -> skip = true
            else -> throw Usage("unknown option $option")
        }
        index++
    }
    if (input == null) throw Usage("--input is required")
    if (output == null) throw Usage("--output is required")
    if (issuers.isEmpty() && !skip) throw Usage("give --issuer, or --skip-issuer-check to inspect a list without one")
    if (issuers.isNotEmpty() && skip) throw Usage("--issuer and --skip-issuer-check exclude each other")
    if (sha256 != null && !Regex("[0-9a-f]{64}").matches(sha256)) throw Usage("--sha256 needs 64 hexadecimal digits")
    if (input.contains("://") && !isHttps(input)) throw Usage("only https URLs are downloaded")
    return Arguments(input, issuers, File(output), sha256, skip)
}

private fun convert(arguments: Arguments): MasterListContent {
    val issuers = arguments.issuers.map { path ->
        try {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(File(path).readBytes())) as X509Certificate
        } catch (_: Exception) {
            throw MasterListException("issuer: $path is not a readable certificate")
        }
    }
    if (arguments.output.exists() && (!arguments.output.isDirectory || !arguments.output.list().isNullOrEmpty())) {
        throw MasterListException("the output folder is not empty")
    }

    val input = load(arguments.input)
    if (arguments.sha256 != null && hex(sha256(input)) != arguments.sha256) {
        throw MasterListException("the SHA-256 of the input is not the expected one")
    }
    val content = MasterList.read(unzipped(input), issuers, skipIssuerCheck = arguments.skipIssuerCheck)

    // Everything is verified before the first file exists.
    if (!arguments.output.isDirectory && !arguments.output.mkdirs()) {
        throw MasterListException("the output folder cannot be created")
    }
    for (certificate in content.certificates) {
        File(arguments.output, hex(sha256(certificate.encoded)) + ".cer").writeBytes(certificate.encoded)
    }
    return content
}

private fun load(input: String): ByteArray {
    if (!isHttps(input)) {
        val file = File(input)
        if (!file.isFile) throw MasterListException("the input file does not exist")
        if (file.length() > MAX_INPUT) throw MasterListException("the input is too large")
        return file.readBytes()
    }
    try {
        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build()
        val request = HttpRequest.newBuilder(URI(input)).timeout(Duration.ofMinutes(2)).GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() != 200) throw MasterListException("the download answered ${response.statusCode()}")
        val bytes = response.body().use { it.readNBytes(MAX_INPUT + 1) }
        if (bytes.size > MAX_INPUT) throw MasterListException("the input is too large")
        return bytes
    } catch (refusal: MasterListException) {
        throw refusal
    } catch (failure: Exception) {
        throw MasterListException("the download failed (${failure.javaClass.simpleName})")
    }
}

/** The single `.ml` entry when [input] is a zip; [input] itself otherwise. */
private fun unzipped(input: ByteArray): ByteArray {
    if (input.size < 4 || input[0] != 'P'.code.toByte() || input[1] != 'K'.code.toByte()) return input
    var list: ByteArray? = null
    try {
        ZipInputStream(ByteArrayInputStream(input)).use { zip ->
            var entries = 0
            var skipped = 0L
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > MAX_ZIP_ENTRIES) throw MasterListException("the zip holds too many entries")
                if (entry.isDirectory) continue
                if (entry.name.endsWith(".ml", ignoreCase = true)) {
                    // Refused at the second list, before it is unpacked.
                    if (list != null) throw MasterListException("the zip must hold exactly one .ml file, it holds more")
                    val bytes = zip.readNBytes(MAX_INPUT + 1)
                    if (bytes.size > MAX_INPUT) throw MasterListException("the input is too large")
                    list = bytes
                } else {
                    // Moving to the next entry unpacks this one: bound that work too.
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        skipped += read
                        if (skipped > MAX_INPUT) throw MasterListException("the input is too large")
                    }
                }
            }
        }
    } catch (refusal: MasterListException) {
        throw refusal
    } catch (_: Exception) {
        throw MasterListException("the zip cannot be read")
    }
    return list ?: throw MasterListException("the zip must hold exactly one .ml file, it holds none")
}

private fun isHttps(input: String): Boolean = input.startsWith("https://", ignoreCase = true)

private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
