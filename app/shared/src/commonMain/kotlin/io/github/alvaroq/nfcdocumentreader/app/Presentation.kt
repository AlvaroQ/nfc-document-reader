package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.AuthenticityPolicy
import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.NfcAvailability
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import io.github.alvaroq.nfcdocumentreader.mrz.MrzData
import io.github.alvaroq.nfcdocumentreader.mrz.typedAccessKey

/*
 * The presentation logic of the app, in plain Kotlin so that it is tested
 * without a screen. Nothing here logs, stores or sends anything.
 */

/** What the person typed. Held in memory by the screen only. */
data class KeyForm(
    val number: String = "",
    val birthDate: String = "",
    val expiryDate: String = "",
    val can: String = "",
)

const val KEY_HINT: String = "Type the document number and both dates, or the six digits of the card access number."

/**
 * The key to open the chip, or null when the form does not hold a usable one.
 * A typed card access number is used and the other fields are ignored: a
 * number of the wrong shape gives no key, it does not fall back to the fields.
 */
fun KeyForm.credential(): AccessCredential? {
    val digits = can.trim()
    if (digits.isNotEmpty()) {
        return try {
            AccessCredential.Can(digits)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    return typedAccessKey(number.trim(), birthDate.trim(), expiryDate.trim())
}

/** One verification check as the screen shows it. */
class CheckLine(val label: String, val status: CheckStatus, val text: String)

internal fun checkText(check: CheckResult): String =
    if (check.reason == CheckReason.NONE) check.status.name else "${check.status.name} (${check.reason.name})"

/** The four checks, in the order of the report, each with its reason. */
fun VerificationReport.checkLines(): List<CheckLine> = listOf(
    CheckLine("Data matches the signed hashes", dataGroupHashes.status, checkText(dataGroupHashes)),
    CheckLine("Signature of the security object", sodSignature.status, checkText(sodSignature)),
    CheckLine("Signed by a trusted issuer", trustChain.status, checkText(trustChain)),
    CheckLine("Chip is not a copy", chipAuthenticity.status, "${checkText(chipAuthenticity)}, method $chipAuthenticationMethod"),
)

private val acceptingNoChipAuthentication = AuthenticityPolicy { acceptDocumentsWithoutChipAuthentication = true }

/** `isAuthentic()` under the strict policy and under the one named relaxation. */
fun VerificationReport.authenticityLines(): List<String> = listOf(
    "Authentic under the strict policy: ${yesNo(isAuthentic())}",
    "Authentic when a document without chip authentication is accepted: ${yesNo(isAuthentic(acceptingNoChipAuthentication))}",
)

private fun yesNo(value: Boolean) = if (value) "yes" else "no"

/** The holder data, for the screen only: it is never part of the line for the tested-documents table. */
fun holderLines(mrz: MrzData?, currentYear: Int = currentYear()): List<String> =
    if (mrz == null) {
        listOf("The holder data was not read.")
    } else {
        listOf(
            "${mrz.surname}, ${mrz.givenNames}",
            "Document ${mrz.documentCode} ${mrz.documentNumber}, issued by ${mrz.issuingState}",
            "Nationality ${mrz.nationality}, sex ${mrz.sex}",
            "Born ${mrzDateText(mrz.dateOfBirth, birth = true, currentYear)}, expires ${mrzDateText(mrz.dateOfExpiry, birth = false, currentYear)}",
        )
    }

fun accessLine(result: DocumentReadResult): String = "Access protocol: ${result.accessProtocol}"

// A chip decides what its MRZ says, so only the shape of each field is trusted.
private val documentCodeShape = Regex("[A-Z<]{1,2}")
private val issuingStateShape = Regex("[A-Z<]{3}")

/**
 * The line for docs/tested-documents.md. It carries the engine, the type and
 * issuing state of the document, the protocol, the four results, the photo
 * and the time. Never the document number, a name, a date, the optional data
 * or the picture.
 */
fun testedDocumentsLine(engine: String, result: DocumentReadResult, photoDecoded: Boolean, millis: Long): String {
    val checks = result.verification
    val face = result.faceImage
    val photo = if (face == null) {
        "no photo"
    } else {
        "${face.format}/${face.encoding} ${face.bytes.size / 1024} kB ${if (photoDecoded) "decoded" else "NOT decoded"}"
    }
    val mrz = result.mrz
    val document = when {
        mrz == null -> "no holder data"
        documentCodeShape.matches(mrz.documentCode) && issuingStateShape.matches(mrz.issuingState) ->
            "${mrz.documentCode} ${mrz.issuingState} ${mrz.format}"
        else -> "unknown document"
    }
    return listOf(
        engine, document, result.accessProtocol.name,
        "hashes ${checkResultInLine(checks.dataGroupHashes)}",
        "signature ${checkResultInLine(checks.sodSignature)}",
        "chain ${checkResultInLine(checks.trustChain)}",
        "chip ${checkResultInLine(checks.chipAuthenticity)} ${checks.chipAuthenticationMethod}",
        photo, "$millis ms",
    ).joinToString(" | ")
}

private fun checkResultInLine(check: CheckResult) = checkText(check)

private val classNameShape = Regex("[A-Za-z][A-Za-z0-9_.$]{0,79}")

fun failureMessage(error: ReadError): String = when (error) {
    ReadError.CredentialRejected -> "The document rejected the key. Check it before trying again: wrong keys can lock a chip."
    ReadError.CredentialNotUsable -> "This document cannot be opened with a card access number. Use the number and dates."
    ReadError.ConnectionLost -> "The document moved away. Hold it still and read again."
    ReadError.DocumentNotDetected -> "No document was detected."
    ReadError.DocumentUnsupported -> "This document cannot be read."
    ReadError.NfcDisabled -> "NFC is switched off."
    ReadError.NfcUnsupported -> "This device has no NFC."
    ReadError.Cancelled -> "Cancelled."
    // The library gives a class name only; anything else is not repeated.
    is ReadError.Unexpected ->
        if (classNameShape.matches(error.kind)) "Unexpected failure: ${error.kind}" else "Unexpected failure."
}

fun progressText(progress: ReadProgress): String = when (progress) {
    ReadProgress.WAITING_FOR_DOCUMENT -> "Waiting for the document"
    ReadProgress.OPENING -> "Opening the document"
    ReadProgress.READING_DATA -> "Reading the data"
    ReadProgress.READING_PHOTO -> "Reading the photo"
    ReadProgress.VERIFYING -> "Verifying the data"
}

fun availabilityText(engine: String, availability: NfcAvailability, anchors: Int): String =
    "$engine: NFC ${availability.name}. $anchors trust anchors."
