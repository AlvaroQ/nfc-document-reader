package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.AccessProtocol
import io.github.alvaroq.nfcdocumentreader.BacFallback
import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.ChipAuthenticationMethod
import io.github.alvaroq.nfcdocumentreader.DataGroup
import io.github.alvaroq.nfcdocumentreader.DiagnosticStep
import io.github.alvaroq.nfcdocumentreader.DocumentFile
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import io.github.alvaroq.nfcdocumentreader.engine.ReaderEngine
import io.github.alvaroq.nfcdocumentreader.engine.faceImageFromDg2
import io.github.alvaroq.nfcdocumentreader.engine.mrzFromDg1
import kotlinx.coroutines.withContext

/**
 * The ICAO 9303 protocols with gmrtd (Go, bound with gomobile): PACE when
 * the chip announces it, else BAC; the files; Active or Chip
 * Authentication and passive authentication.
 *
 * Only the caller's trust anchors are used. Document data stays in memory
 * and is never logged: no gmrtd error text crosses into Kotlin, and the
 * trace carries status words and protocol names only.
 *
 * What gmrtd decides by itself, whatever the options say: every data group
 * listed in EF.SOD is read (only the images can be left out), and a PACE
 * run that fails is not followed by BAC unless [BacFallback.ALWAYS] is set.
 */
@OptIn(EngineApi::class)
public class GmrtdEngine : ReaderEngine {
    override val name: String = "gmrtd"

    override suspend fun read(request: EngineRequest): ReadOutcome =
        withContext(readDispatcher) { Session(request).run() }
}

@OptIn(EngineApi::class)
private class Session(private val request: EngineRequest) {
    private val options = request.options
    private val extended = options.extendedLengthApdus && request.transport.supportsExtendedLength

    /** What the transport threw: Go only sees that the document is gone. */
    private var transportFailure: Exception? = null
    private var extendedRefusalTraced = false
    private var progress: ReadProgress? = null

    fun run(): ReadOutcome {
        show(ReadProgress.OPENING)
        var result = attempt(skipPace = false) ?: return ReadOutcome.Failure(ReadError.Unexpected("TrustAnchorNotACertificate"))
        // gmrtd itself goes from PACE to BAC either never or after any failure.
        // The default rule sits in between, so it is a second pass without PACE:
        // the key was not refused, and BAC presents it once.
        if (paceFailedWithoutRejection(result)) {
            result = attempt(skipPace = true) ?: return ReadOutcome.Failure(ReadError.Unexpected("TrustAnchorNotACertificate"))
        }
        return when (result.failure()) {
            Facade.FailureNone -> ReadOutcome.Success(documentOf(result))
            Facade.FailureConnectionLost -> throw ConnectionLostException()
            Facade.FailureBadCredential, Facade.FailureNoSecureMessaging -> ReadOutcome.Failure(ReadError.CredentialNotUsable)
            Facade.FailureAccessControl -> ReadOutcome.Failure(accessError(result))
            else -> {
                val statusWord = result.lastStatusWord().toInt()
                request.trace(DiagnosticStep.FILE_READ, "failed ${statusWord.hex()}")
                ReadOutcome.Failure(if (statusWord == 0 || statusWord == SW_OK) ReadError.Unexpected("gmrtd") else ReadError.DocumentUnsupported)
            }
        }
    }

    /** One read by gmrtd, or null when a trust anchor is not a certificate. */
    private fun attempt(skipPace: Boolean): FacadeResult? {
        val reader = newFacadeReader(::transceive, ::phase)
        (options.trustAnchors as? TrustAnchors.Certificates)?.derCertificates?.forEach { anchor ->
            if (!reader.addTrustAnchor(anchor)) return null
        }
        if (extended) reader.setMaxLe(EXTENDED_LE)
        // The chip is asked for these and for its key files, nothing else.
        options.dataGroups.forEach { reader.readDataGroup(it.number.toLong()) }
        if (skipPace) reader.skipPace()
        if (options.bacFallback == BacFallback.ALWAYS) reader.allowBacAfterAnyPaceError()
        options.activeAuthenticationChallenge?.let(reader::setActiveAuthenticationChallenge)

        val result = when (val credential = request.credential) {
            is AccessCredential.MrzKey -> reader.readMrz(credential.documentNumber, credential.dateOfBirth, credential.dateOfExpiry)
            is AccessCredential.Can -> reader.readCan(credential.number)
        }

        transportFailure?.let { throw if (it is ConnectionLostException) ConnectionLostException() else it }
        traceAccess(result)
        return result
    }

    private fun paceFailedWithoutRejection(result: FacadeResult): Boolean =
        options.bacFallback == BacFallback.WHEN_PACE_FAILS_WITHOUT_REJECTION &&
            request.credential is AccessCredential.MrzKey &&
            result.failure() == Facade.FailureAccessControl &&
            result.paceAttempted() && !result.paceSucceeded() && !result.bacAttempted() &&
            accessError(result) != ReadError.CredentialRejected

    private fun transceive(command: ByteArray): ByteArray {
        if (transportFailure != null) return NO_ANSWER
        val response = try {
            request.transport.transceive(command)
        } catch (e: Exception) {
            transportFailure = e
            return NO_ANSWER
        }
        val isExtended = command.size >= 7 && command[4] == 0.toByte()
        if (isExtended && !extendedRefusalTraced && response.size == 2 && response.statusWord() == SW_WRONG_LENGTH) {
            extendedRefusalTraced = true
            request.trace(DiagnosticStep.EXTENDED_LENGTH_FALLBACK, null)
        }
        return response
    }

    private fun phase(phase: Long, dataGroup: Long) {
        show(
            when {
                phase < PHASE_READING_DATA_GROUP -> ReadProgress.OPENING
                phase == PHASE_READING_DATA_GROUP -> if (dataGroup == 2L) ReadProgress.READING_PHOTO else ReadProgress.READING_DATA
                else -> ReadProgress.VERIFYING
            },
        )
    }

    private fun show(next: ReadProgress) {
        if (next != progress) {
            progress = next
            request.onProgress(next)
        }
    }

    private fun traceAccess(result: FacadeResult) {
        val statusWord = result.lastStatusWord().toInt().hex()
        if (result.paceAttempted()) {
            request.trace(DiagnosticStep.PACE_STARTED, null)
            if (result.paceSucceeded()) request.trace(DiagnosticStep.PACE_SUCCEEDED, null) else request.trace(DiagnosticStep.PACE_FAILED, statusWord)
        }
        if (result.bacAttempted()) {
            request.trace(DiagnosticStep.BAC_STARTED, null)
            if (result.bacSucceeded()) request.trace(DiagnosticStep.BAC_SUCCEEDED, null) else request.trace(DiagnosticStep.BAC_FAILED, statusWord)
        }
    }

    /**
     * BAC: the chip refuses a wrong key with several status words, so only
     * "command unknown" is something else. PACE: a wrong password shows as
     * 63xx, 6982 or 6988, or as an answer that does not verify (9000).
     */
    private fun accessError(result: FacadeResult): ReadError {
        val statusWord = result.lastStatusWord().toInt()
        val rejected = if (result.bacAttempted()) {
            statusWord != SW_INSTRUCTION_NOT_SUPPORTED && statusWord != SW_CLASS_NOT_SUPPORTED
        } else {
            statusWord == SW_OK || statusWord shr 8 == 0x63 || statusWord == 0x6982 || statusWord == 0x6988
        }
        return if (rejected) ReadError.CredentialRejected else ReadError.DocumentUnsupported
    }

    private fun documentOf(result: FacadeResult): DocumentReadResult {
        val wanted = options.dataGroups.map { it.number }.toSet()
        val rawFiles = LinkedHashMap<DocumentFile, ByteArray>()
        for ((file, id) in FILES) {
            if (id in OPTIONAL_DATA_GROUPS && id.toInt() !in wanted) continue
            result.file(id)?.let { rawFiles[file] = it }
        }
        val chip = chipCheck(result.chipAuthenticity(), result.chipReason())
        result.chipDiagnostics().takeIf { it.isNotEmpty() }?.let { request.trace(DiagnosticStep.CHIP_AUTHENTICATION, "failed $it") }
        val method = when (result.chipMethod()) {
            Facade.ChipMethodChipAuthentication -> ChipAuthenticationMethod.CHIP_AUTHENTICATION
            Facade.ChipMethodPaceCam -> ChipAuthenticationMethod.PACE_CAM
            Facade.ChipMethodActiveAuthentication -> ChipAuthenticationMethod.ACTIVE_AUTHENTICATION
            else -> ChipAuthenticationMethod.NONE
        }
        val verification = VerificationReport(
            dataGroupHashes = check(result.dataGroupHashes(), CheckReason.MISMATCH),
            sodSignature = check(result.sodSignature(), CheckReason.MISMATCH),
            trustChain = check(
                result.trustChain(),
                when (result.trustChainReason()) {
                    Facade.ChainReasonNoAnchors -> CheckReason.NO_TRUST_ANCHORS
                    Facade.ChainReasonNoMatchingAnchor -> CheckReason.NO_MATCHING_TRUST_ANCHOR
                    Facade.ChainReasonNotValid -> CheckReason.CERTIFICATE_NOT_VALID
                    else -> CheckReason.MISMATCH
                },
            ),
            chipAuthenticity = chip,
            chipAuthenticationMethod = method,
        )
        request.trace(
            DiagnosticStep.PASSIVE_AUTHENTICATION,
            "${verification.dataGroupHashes.status}/${verification.sodSignature.status}/${verification.trustChain.status}",
        )
        return DocumentReadResult(
            mrz = rawFiles[DocumentFile.DG1]?.let(::mrzFromDg1),
            faceImage = rawFiles[DocumentFile.DG2]?.let(::faceImageFromDg2),
            verification = verification,
            rawFiles = rawFiles,
            accessProtocol = if (result.paceSucceeded()) AccessProtocol.PACE else AccessProtocol.BAC,
            activeAuthenticationSignature = result.activeAuthSignature(),
        )
    }

    private fun check(status: Long, reason: CheckReason): CheckResult = when (status) {
        Facade.CheckPassed -> CheckResult.Passed
        Facade.CheckFailed -> CheckResult.failed(reason)
        else -> CheckResult.notAvailable(
            if (reason == CheckReason.NO_TRUST_ANCHORS || reason == CheckReason.NO_MATCHING_TRUST_ANCHOR) reason else CheckReason.DATA_UNREADABLE,
        )
    }

    private companion object {
        val NO_ANSWER = ByteArray(0)
        const val EXTENDED_LE = 4096L
        const val PHASE_READING_DATA_GROUP = 8L
        const val SW_OK = 0x9000
        const val SW_WRONG_LENGTH = 0x6700
        const val SW_INSTRUCTION_NOT_SUPPORTED = 0x6D00
        const val SW_CLASS_NOT_SUPPORTED = 0x6E00

        val FILES: List<Pair<DocumentFile, Long>> = listOf(
            DocumentFile.CARD_ACCESS to Facade.FileCardAccess,
            DocumentFile.COM to Facade.FileCom,
            DocumentFile.SOD to Facade.FileSod,
            DocumentFile.DG1 to 1L,
            DocumentFile.DG2 to 2L,
            DocumentFile.DG11 to 11L,
            DocumentFile.DG12 to 12L,
            DocumentFile.DG14 to 14L,
            DocumentFile.DG15 to 15L,
        )
        val OPTIONAL_DATA_GROUPS = setOf(1L, 2L, 11L, 12L)

        fun ByteArray.statusWord(): Int = (this[size - 2].toInt() and 0xFF shl 8) or (this[size - 1].toInt() and 0xFF)

        fun Int.hex(): String = toString(16).uppercase().padStart(4, '0')
    }
}

/** The chip answer of the facade as a [CheckResult]. */
internal fun chipCheck(status: Long, reason: Long): CheckResult = when (status) {
    Facade.CheckPassed -> CheckResult.Passed
    Facade.CheckFailed -> CheckResult.failed(CheckReason.MISMATCH)
    else -> CheckResult.notAvailable(
        when (reason) {
            // EF.DG14 does not parse, or a mechanism is announced and no attempt was recorded.
            Facade.ChipReasonUnreadable -> CheckReason.DATA_UNREADABLE
            // PACE-CAM passed, with a key this engine does not verify: the chip was not checked.
            Facade.ChipReasonNotVerified -> CheckReason.NOT_SUPPORTED_BY_ENGINE
            else -> CheckReason.NOT_SUPPORTED_BY_DOCUMENT
        },
    )
}
