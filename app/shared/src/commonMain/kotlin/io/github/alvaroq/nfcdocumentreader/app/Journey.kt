package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import io.github.alvaroq.nfcdocumentreader.DiagnosticEvent
import io.github.alvaroq.nfcdocumentreader.DiagnosticStep
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.VerificationReport

/*
 * The route of a read and the reading of its result, as the screen draws
 * them. Plain Kotlin, tested without a screen; it only renames what the
 * library reports and never invents a state.
 */

/** The stations of the route, in order. The key is the first; the read starts at the document. */
enum class Station(val label: String) {
    KEY("Key"),
    DOCUMENT("Document"),
    OPEN("Open"),
    DATA("Data"),
    PHOTO("Photo"),
    VERIFY("Verify"),
}

fun stationOf(progress: ReadProgress): Station = when (progress) {
    ReadProgress.WAITING_FOR_DOCUMENT -> Station.DOCUMENT
    ReadProgress.OPENING -> Station.OPEN
    ReadProgress.READING_DATA -> Station.DATA
    ReadProgress.READING_PHOTO -> Station.PHOTO
    ReadProgress.VERIFYING -> Station.VERIFY
}

/** The big title of a station while the read is there. */
fun stationTitle(station: Station): String = when (station) {
    Station.KEY -> "Enter the key"
    Station.DOCUMENT -> "Bring it close"
    Station.OPEN -> "Opening"
    Station.DATA -> "Reading data"
    Station.PHOTO -> "Reading photo"
    Station.VERIFY -> "Checking"
}

fun stationHint(station: Station): String = when (station) {
    Station.KEY -> "Type it or scan the data page."
    Station.DOCUMENT -> "Hold the document against the back of the phone."
    Station.OPEN -> "Unlocking the chip with the key. Keep it still."
    Station.DATA -> "Files from the chip. Keep it still."
    Station.PHOTO -> "Almost there. Keep it still."
    Station.VERIFY -> "Four checks, one by one."
}

/** What a result means at a glance. A check not available is never counted as passed. */
enum class Verdict { AUTHENTIC, PARTIAL, VERIFICATION_FAILED }

private fun VerificationReport.all(): List<CheckResult> = listOf(dataGroupHashes, sodSignature, trustChain, chipAuthenticity)

fun VerificationReport.verdict(): Verdict {
    val checks = all()
    return when {
        checks.any { it.status == CheckStatus.FAILED } -> Verdict.VERIFICATION_FAILED
        checks.all { it.status == CheckStatus.PASSED } -> Verdict.AUTHENTIC
        else -> Verdict.PARTIAL
    }
}

fun verdictHeadline(report: VerificationReport): String = when (report.verdict()) {
    Verdict.AUTHENTIC -> "Authentic"
    Verdict.PARTIAL -> "${report.all().count { it.status == CheckStatus.PASSED }} of 4 passed"
    Verdict.VERIFICATION_FAILED -> "Verification failed"
}

/** One short sentence, two lines at most: what is missing or what failed. The why is on each stamp. */
fun verdictSummary(report: VerificationReport): String {
    val named = report.stamps()
    fun names(status: CheckStatus) = named.filter { it.status == status }.joinToString(", ") { it.name }.lowercase()
        .replaceFirstChar { it.uppercase() }
    return when (report.verdict()) {
        Verdict.AUTHENTIC -> "Original chip, trusted issuer, intact data."
        Verdict.PARTIAL -> "Nothing failed. ${names(CheckStatus.NOT_AVAILABLE)} not checked."
        Verdict.VERIFICATION_FAILED -> "${names(CheckStatus.FAILED)} failed. Do not trust this document."
    }
}

/** One check as a stamp: a short name, the status in a word, and why in plain words. */
class Stamp(val name: String, val title: String, val status: CheckStatus, val word: String, val why: String)

fun VerificationReport.stamps(): List<Stamp> = listOf(
    stamp("Data", "Data matches the signed hashes", dataGroupHashes, "the files do not match their signed hashes"),
    stamp("Signature", "Signature of the security object", sodSignature, "the security object signature is not valid"),
    stamp("Issuer", "Signed by a trusted issuer", trustChain, "the issuer is not trusted"),
    stamp("Chip", "Chip is not a copy", chipAuthenticity, "it did not prove it is the original"),
)

private fun stamp(name: String, title: String, check: CheckResult, failedWhy: String): Stamp {
    val word = when (check.status) {
        CheckStatus.PASSED -> "Passed"
        CheckStatus.FAILED -> "Failed"
        CheckStatus.NOT_AVAILABLE -> "Not checked"
    }
    val why = when (check.status) {
        CheckStatus.PASSED -> "verified"
        CheckStatus.FAILED -> if (check.reason == CheckReason.MISMATCH || check.reason == CheckReason.NONE) failedWhy else reasonWords(check.reason)
        CheckStatus.NOT_AVAILABLE -> reasonWords(check.reason)
    }
    return Stamp(name, title, check.status, word, why)
}

private fun reasonWords(reason: CheckReason): String = when (reason) {
    CheckReason.NONE -> "no reason given"
    CheckReason.NO_TRUST_ANCHORS -> "no issuer certificates are installed"
    CheckReason.NO_MATCHING_TRUST_ANCHOR -> "no installed certificate is from this issuer"
    CheckReason.NOT_SUPPORTED_BY_DOCUMENT -> "the document does not offer it"
    CheckReason.NOT_SUPPORTED_BY_ENGINE -> "this engine does not check it"
    CheckReason.DATA_UNREADABLE -> "the data needed could not be read"
    CheckReason.MISMATCH -> "it did not verify"
    CheckReason.CERTIFICATE_NOT_VALID -> "a certificate is outside its dates"
}

/** What the person should do after an error. */
enum class FailureKind { CHECK_KEY, TRY_AGAIN, DEVICE, DOCUMENT, CANCELLED }

fun ReadError.kind(): FailureKind = when (this) {
    ReadError.CredentialRejected, ReadError.CredentialNotUsable -> FailureKind.CHECK_KEY
    ReadError.ConnectionLost, ReadError.DocumentNotDetected -> FailureKind.TRY_AGAIN
    ReadError.NfcDisabled, ReadError.NfcUnsupported -> FailureKind.DEVICE
    ReadError.DocumentUnsupported, is ReadError.Unexpected -> FailureKind.DOCUMENT
    ReadError.Cancelled -> FailureKind.CANCELLED
}

fun failureTitle(error: ReadError): String = when (error) {
    ReadError.CredentialRejected -> "Key rejected"
    ReadError.CredentialNotUsable -> "Use the number and dates"
    ReadError.ConnectionLost -> "The document moved away"
    ReadError.DocumentNotDetected -> "No document found"
    ReadError.NfcDisabled -> "NFC is off"
    ReadError.NfcUnsupported -> "No NFC on this device"
    ReadError.DocumentUnsupported -> "Cannot read this document"
    is ReadError.Unexpected -> "Something went wrong"
    ReadError.Cancelled -> "Cancelled"
}

private val fileNameShape = Regex("[A-Za-z0-9.]{1,12}")

/** A short label for a live step, or null for the steps the route does not show. */
fun stepLabel(step: DiagnosticEvent.Step): String? = when (step.step) {
    DiagnosticStep.ATTEMPT_STARTED, DiagnosticStep.ATTEMPT_FINISHED -> null
    DiagnosticStep.DOCUMENT_DETECTED -> "Document detected"
    DiagnosticStep.PACE_STARTED -> "PACE started"
    DiagnosticStep.PACE_SUCCEEDED -> "Opened with PACE"
    DiagnosticStep.PACE_FAILED -> "PACE refused"
    DiagnosticStep.BAC_STARTED -> "BAC started"
    DiagnosticStep.BAC_SUCCEEDED -> "Opened with BAC"
    DiagnosticStep.BAC_FAILED -> "BAC refused"
    DiagnosticStep.FILE_READ -> step.detail?.takeIf(fileNameShape::matches)?.let { "Read $it" } ?: "Read a file"
    DiagnosticStep.CHIP_AUTHENTICATION -> "Chip authentication"
    DiagnosticStep.ACTIVE_AUTHENTICATION -> "Active authentication"
    DiagnosticStep.PASSIVE_AUTHENTICATION -> "Signature checked"
    DiagnosticStep.EXTENDED_LENGTH_FALLBACK -> "Shorter commands"
    DiagnosticStep.RETRY -> "Retrying"
}

/** The two ways to give the key; only the visible one is used. */
enum class KeyTab(val label: String) { NUMBER_AND_DATES("Number and dates"), CAN("Card access number") }

/** The form reduced to the key of [tab]: a card access number left in the other tab is not used, and the reverse. */
fun KeyForm.forTab(tab: KeyTab): KeyForm = when (tab) {
    KeyTab.NUMBER_AND_DATES -> copy(can = "")
    KeyTab.CAN -> KeyForm(can = can)
}
