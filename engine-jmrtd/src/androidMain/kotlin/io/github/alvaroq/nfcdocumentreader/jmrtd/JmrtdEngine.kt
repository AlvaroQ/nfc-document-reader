package io.github.alvaroq.nfcdocumentreader.jmrtd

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
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import io.github.alvaroq.nfcdocumentreader.engine.ReaderEngine
import io.github.alvaroq.nfcdocumentreader.engine.faceImageFromDg2
import io.github.alvaroq.nfcdocumentreader.engine.mrzFromDg1
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sf.scuba.smartcards.CardService
import net.sf.scuba.smartcards.CardServiceException
import net.sf.scuba.smartcards.CommandAPDU
import net.sf.scuba.smartcards.ResponseAPDU
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.jmrtd.AccessKeySpec
import org.jmrtd.BACKey
import org.jmrtd.PACEKeySpec
import org.jmrtd.PassportService
import org.jmrtd.lds.CardAccessFile
import org.jmrtd.lds.PACEInfo
import org.jmrtd.lds.SODFile
import org.jmrtd.lds.icao.DG14File
import org.jmrtd.lds.icao.DG15File
import org.jmrtd.protocol.ReadBinaryAPDUSender
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.Provider
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey

/**
 * The ICAO 9303 protocols with JMRTD: PACE (MRZ key or CAN) when
 * EF.CardAccess announces it, BAC as the options allow; then EF.SOD and the
 * data groups; then Active Authentication, Chip Authentication and passive
 * authentication.
 *
 * Document data stays in memory and is never logged: the trace carries
 * status words, file names and class names only. JMRTD and scuba log
 * through `java.util.logging`, which reaches logcat: their loggers are
 * switched off, because their messages can carry bytes of the exchange. The
 * BouncyCastle provider is a private instance, never installed globally.
 */
@OptIn(EngineApi::class)
public class JmrtdEngine : ReaderEngine {
    override val name: String = "jmrtd"

    private val provider: Provider = BouncyCastleProvider()

    override suspend fun read(request: EngineRequest): ReadOutcome {
        // Before every read: the application may have reset its logging since the last one.
        SILENCED.forEach { it.level = java.util.logging.Level.OFF }
        return withContext(Dispatchers.IO) { Session(request, provider).run() }
    }

    private companion object {
        /**
         * Held here because the logging framework keeps loggers by weak
         * reference: a collected logger would come back with its level reset.
         */
        val SILENCED = listOf("org.jmrtd", "net.sf.scuba").map { name ->
            java.util.logging.Logger.getLogger(name).apply { level = java.util.logging.Level.OFF }
        }
    }
}

/** One read of one chip. */
@OptIn(EngineApi::class)
private class Session(private val request: EngineRequest, private val provider: Provider) {
    private val options = request.options
    private val extended = options.extendedLengthApdus && request.transport.supportsExtendedLength
    private val rawFiles = LinkedHashMap<DocumentFile, ByteArray>()

    fun run(): ReadOutcome {
        request.onProgress(ReadProgress.OPENING)
        val card = TransportCardService(request.transport, extended, ::extendedLengthRefused).also { it.open() }
        // MACs of protected responses are checked: Chip Authentication is only
        // proven by a correctly protected answer under the new keys.
        val service = PassportService(
            card,
            if (extended) PassportService.EXTENDED_MAX_TRANSCEIVE_LENGTH else PassportService.NORMAL_MAX_TRANSCEIVE_LENGTH,
            PassportService.DEFAULT_MAX_BLOCKSIZE,
            false,
            true,
        )
        try {
            service.open()
            val protocol = when (val opened = openSecureChannel(service)) {
                is Opened.With -> opened.protocol
                is Opened.Not -> return ReadOutcome.Failure(opened.error)
            }
            return readAndVerify(service, protocol)
        } catch (e: Exception) {
            if (e.isConnectionLost()) throw ConnectionLostException()
            if (e is CardServiceException || e is IOException) {
                request.trace(DiagnosticStep.FILE_READ, "failed ${e.statusWord()}")
                return ReadOutcome.Failure(ReadError.DocumentUnsupported)
            }
            throw e
        } finally {
            runCatching { service.close() }
        }
    }

    private sealed class Opened {
        class With(val protocol: AccessProtocol) : Opened()
        class Not(val error: ReadError) : Opened()
    }

    /**
     * PACE when announced, else BAC (MRZ key only). One wrong key is spent
     * at most, unless [BacFallback.ALWAYS] was chosen: a key the chip
     * rejected in PACE is not presented again with BAC.
     */
    private fun openSecureChannel(service: PassportService): Opened {
        val credential = request.credential
        val paceInfo = try {
            val bytes = service.getInputStream(PassportService.EF_CARD_ACCESS, PassportService.DEFAULT_MAX_BLOCKSIZE).use { it.readBytes() }
            rawFiles[DocumentFile.CARD_ACCESS] = bytes
            CardAccessFile(ByteArrayInputStream(bytes)).securityInfos.filterIsInstance<PACEInfo>().firstOrNull()
        } catch (e: Exception) {
            if (e.isConnectionLost()) throw e
            if (e !is CardServiceException && e !is IOException) throw e
            null // No EF.CardAccess: a BAC-only chip.
        }

        val bacKey = (credential as? AccessCredential.MrzKey)
            ?.let { BACKey(it.documentNumber, it.dateOfBirth, it.dateOfExpiry) }
        val bacAllowedAtAll = bacKey != null && options.bacFallback != BacFallback.NEVER

        if (paceInfo == null) {
            if (bacKey == null) return Opened.Not(ReadError.CredentialNotUsable)
            // A chip without PACE is opened with BAC whatever the fallback rule says: there was no PACE to fall back from.
            return bac(service, bacKey)
        }

        val paceKey: AccessKeySpec = when (credential) {
            is AccessCredential.MrzKey -> PACEKeySpec.createMRZKey(bacKey)
            is AccessCredential.Can -> PACEKeySpec.createCANKey(credential.number)
        }
        request.trace(DiagnosticStep.PACE_STARTED, paceInfo.objectIdentifier)
        try {
            service.doPACE(paceKey, paceInfo.objectIdentifier, PACEInfo.toParameterSpec(paceInfo.parameterId), paceInfo.parameterId)
            service.sendSelectApplet(true)
            request.trace(DiagnosticStep.PACE_SUCCEEDED, null)
            return Opened.With(AccessProtocol.PACE)
        } catch (e: CardServiceException) {
            if (e.isConnectionLost()) throw e
            request.trace(DiagnosticStep.PACE_FAILED, e.statusWord())
            // Without a later BAC step this was the last word on the key, so an unexplained failure counts as a rejection.
            val rejected = e.isKeyRejection(unknownCounts = !bacAllowedAtAll)
            return when {
                bacKey == null || options.bacFallback == BacFallback.NEVER ->
                    Opened.Not(if (rejected) ReadError.CredentialRejected else ReadError.DocumentUnsupported)
                rejected && options.bacFallback != BacFallback.ALWAYS -> Opened.Not(ReadError.CredentialRejected)
                else -> bac(service, bacKey)
            }
        }
    }

    private fun bac(service: PassportService, key: BACKey): Opened {
        request.trace(DiagnosticStep.BAC_STARTED, null)
        try {
            service.sendSelectApplet(false)
        } catch (e: CardServiceException) {
            if (e.isConnectionLost()) throw e
            request.trace(DiagnosticStep.BAC_FAILED, e.statusWord())
            return Opened.Not(ReadError.DocumentUnsupported)
        }
        try {
            service.doBAC(key)
            request.trace(DiagnosticStep.BAC_SUCCEEDED, null)
            return Opened.With(AccessProtocol.BAC)
        } catch (e: CardServiceException) {
            if (e.isConnectionLost()) throw e
            request.trace(DiagnosticStep.BAC_FAILED, e.statusWord())
            // The key is the only input of BAC, so the chip refusing it is a
            // rejected key unless it does not know the commands at all. JMRTD
            // repeats a refused EXTERNAL AUTHENTICATE once with another length
            // (same challenge, so not a second key attempt) and reports the
            // status word of that repeat, which varies by chip.
            val unsupported = e.sw == SW_INSTRUCTION_NOT_SUPPORTED || e.sw == SW_CLASS_NOT_SUPPORTED
            return Opened.Not(if (unsupported) ReadError.DocumentUnsupported else ReadError.CredentialRejected)
        }
    }

    private fun readAndVerify(service: PassportService, protocol: AccessProtocol): ReadOutcome {
        request.onProgress(ReadProgress.READING_DATA)
        val sodBytes = readFile(service, PassportService.EF_SOD, DocumentFile.SOD)
        // Which optional files exist is taken from EF.SOD; an unreadable one is settled by the checks below.
        val present = runCatching { SODFile(ByteArrayInputStream(sodBytes)).dataGroupHashes.keys }.getOrDefault(emptySet())
        val hashed = LinkedHashMap<Int, ByteArray>()

        fun read(number: Int, fid: Short, file: DocumentFile): ByteArray =
            readFile(service, fid, file).also { hashed[number] = it }

        val dg14 = if (14 in present) read(14, PassportService.EF_DG14, DocumentFile.DG14) else null
        val dg15 = if (15 in present) read(15, PassportService.EF_DG15, DocumentFile.DG15) else null
        val dg1 = if (DataGroup.DG1 in options.dataGroups) read(1, PassportService.EF_DG1, DocumentFile.DG1) else null
        if (DataGroup.DG11 in options.dataGroups && 11 in present) read(11, PassportService.EF_DG11, DocumentFile.DG11)
        if (DataGroup.DG12 in options.dataGroups && 12 in present) read(12, PassportService.EF_DG12, DocumentFile.DG12)
        val dg2 = if (DataGroup.DG2 in options.dataGroups) {
            request.onProgress(ReadProgress.READING_PHOTO)
            read(2, PassportService.EF_DG2, DocumentFile.DG2)
        } else {
            null
        }

        request.onProgress(ReadProgress.VERIFYING)
        val passive = PassiveAuthentication.verify(sodBytes, hashed, options.trustAnchors, provider)
        request.trace(DiagnosticStep.PASSIVE_AUTHENTICATION, "${passive.dataGroupHashes.status}/${passive.sodSignature.status}/${passive.trustChain.status}")

        val securityFile = dg14?.let { runCatching { DG14File(ByteArrayInputStream(it)) }.getOrNull() }
        // Active Authentication first: a failed Chip Authentication can leave the channel unusable.
        val active = dg15?.let { activeAuthentication(service, it, securityFile) }
        val chip = securityFile?.let { chipAuthentication(service, it) }

        val failed = io.github.alvaroq.nfcdocumentreader.CheckStatus.FAILED
        val passed = io.github.alvaroq.nfcdocumentreader.CheckStatus.PASSED
        // A failure of any mechanism that ran is never hidden by another one that passed.
        val (authenticity, method) = when {
            chip?.status == failed -> chip to ChipAuthenticationMethod.CHIP_AUTHENTICATION
            active?.result?.status == failed -> active.result to ChipAuthenticationMethod.ACTIVE_AUTHENTICATION
            chip?.status == passed -> chip to ChipAuthenticationMethod.CHIP_AUTHENTICATION
            active?.result?.status == passed -> active.result to ChipAuthenticationMethod.ACTIVE_AUTHENTICATION
            // The Active Authentication key could not be used, or EF.DG14 is there and
            // could not be parsed: the chip was not checked.
            active?.result?.reason == CheckReason.DATA_UNREADABLE || (dg14 != null && securityFile == null) -> CheckResult.notAvailable(CheckReason.DATA_UNREADABLE) to ChipAuthenticationMethod.NONE
            else -> CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT) to ChipAuthenticationMethod.NONE
        }

        return ReadOutcome.Success(
            DocumentReadResult(
                mrz = dg1?.let(::mrzFromDg1),
                faceImage = dg2?.let(::faceImageFromDg2),
                verification = VerificationReport(
                    dataGroupHashes = passive.dataGroupHashes,
                    sodSignature = passive.sodSignature,
                    trustChain = passive.trustChain,
                    chipAuthenticity = authenticity,
                    chipAuthenticationMethod = method,
                ),
                rawFiles = rawFiles,
                accessProtocol = protocol,
                activeAuthenticationSignature = active?.signature,
            ),
        )
    }

    private class ActiveResult(val result: CheckResult, val signature: ByteArray?)

    /**
     * Proves the chip holds the private key of DG15. The key itself is
     * trusted through the DG15 hash in EF.SOD, reported by the passive checks.
     */
    private fun activeAuthentication(service: PassportService, dg15: ByteArray, securityFile: DG14File?): ActiveResult {
        val publicKey = runCatching { DG15File(ByteArrayInputStream(dg15)).publicKey }.getOrNull()
            // A key that cannot be used is not an answer from the chip: not checked, never failed.
            ?: return ActiveResult(CheckResult.notAvailable(CheckReason.DATA_UNREADABLE), null)
        val ecdsaOid = securityFile?.activeAuthenticationInfos?.firstOrNull()?.signatureAlgorithmOID
        if (publicKey is ECPublicKey && ecdsaOid == null) {
            return ActiveResult(CheckResult.notAvailable(CheckReason.DATA_UNREADABLE), null)
        }
        val challenge = options.activeAuthenticationChallenge ?: ByteArray(CHALLENGE_LENGTH).also { SecureRandom().nextBytes(it) }
        val response = try {
            service.doAA(publicKey, "SHA1", "SHA1WithRSA/ISO9796-2", challenge).response
        } catch (e: CardServiceException) {
            if (e.isConnectionLost()) throw e
            request.trace(DiagnosticStep.ACTIVE_AUTHENTICATION, "failed ${e.statusWord()}")
            return ActiveResult(CheckResult.failed(CheckReason.MISMATCH), null)
        }
        val verified = response != null && ActiveAuthentication.verify(publicKey, ecdsaOid, challenge, response, provider)
        request.trace(DiagnosticStep.ACTIVE_AUTHENTICATION, if (verified) "verified" else "not verified")
        return ActiveResult(if (verified) CheckResult.Passed else CheckResult.failed(CheckReason.MISMATCH), response)
    }

    /**
     * Chip Authentication: a key agreement with the public key of DG14. It is
     * proven by the chip answering correctly under the new session keys, so a
     * protected command follows it. JMRTD keeps every file it has read and
     * answers a second read from that copy without a command, so the proof
     * is a SELECT sent past its file cache: it always reaches the chip, and
     * its answer only verifies under the new keys.
     */
    private fun chipAuthentication(service: PassportService, securityFile: DG14File): CheckResult {
        val keyInfo = securityFile.chipAuthenticationPublicKeyInfos.firstOrNull()
            ?: return CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT)
        val info = securityFile.chipAuthenticationInfos.let { infos ->
            infos.firstOrNull { it.keyId == keyInfo.keyId } ?: infos.firstOrNull()
        }
        val protocolOid = info?.objectIdentifier
            ?: if (keyInfo.subjectPublicKey is ECPublicKey) ID_CA_ECDH_3DES_CBC_CBC else ID_CA_DH_3DES_CBC_CBC
        return try {
            service.doEACCA(keyInfo.keyId, protocolOid, keyInfo.objectIdentifier, keyInfo.subjectPublicKey)
            selectUnderNewKeys(service)
            request.trace(DiagnosticStep.CHIP_AUTHENTICATION, protocolOid)
            CheckResult.Passed
        } catch (e: Exception) {
            if (e.isConnectionLost()) throw e
            if (e !is CardServiceException && e !is IOException) throw e
            request.trace(DiagnosticStep.CHIP_AUTHENTICATION, "failed ${e.statusWord()}")
            CheckResult.failed(CheckReason.MISMATCH)
        }
    }

    /**
     * Sends one SELECT of EF.DG14 under the keys Chip Authentication agreed. JMRTD throws a
     * CardServiceException unless the answer is protected and its MAC verifies under them.
     */
    private fun selectUnderNewKeys(service: PassportService) {
        // Without a wrapper the SELECT would go out unprotected and prove nothing.
        val newKeys = service.wrapper ?: throw CardServiceException("No secure messaging after Chip Authentication")
        // Nothing is read after this: JMRTD's file cache no longer knows which file is selected.
        ReadBinaryAPDUSender(service.secureMessagingAPDUSender).sendSelectFile(newKeys, PassportService.EF_DG14)
    }

    /** The whole file as stored. Extended length is tried first when allowed, normal length after a refusal. */
    private fun readFile(service: PassportService, fid: Short, file: DocumentFile): ByteArray {
        val bytes = if (extended && !extendedRefused) {
            try {
                service.getInputStream(fid, EXTENDED_BLOCK_SIZE).use { it.readBytes() }
            } catch (e: Exception) {
                if (e.isConnectionLost()) throw e
                if (e !is CardServiceException && e !is IOException) throw e
                extendedLengthRefused(e.statusWord())
                service.getInputStream(fid, PassportService.DEFAULT_MAX_BLOCKSIZE).use { it.readBytes() }
            }
        } else {
            service.getInputStream(fid, PassportService.DEFAULT_MAX_BLOCKSIZE).use { it.readBytes() }
        }
        rawFiles[file] = bytes
        request.trace(DiagnosticStep.FILE_READ, file.name)
        return bytes
    }

    private var extendedRefused = false

    /** Traced once per read, whether JMRTD or this session falls back to short blocks. */
    private fun extendedLengthRefused(detail: String) {
        if (extendedRefused) return
        extendedRefused = true
        request.trace(DiagnosticStep.EXTENDED_LENGTH_FALLBACK, detail)
    }

    private companion object {
        const val CHALLENGE_LENGTH = 8
        const val SW_INSTRUCTION_NOT_SUPPORTED = 0x6D00
        const val SW_CLASS_NOT_SUPPORTED = 0x6E00
        const val EXTENDED_BLOCK_SIZE = 4096
        const val ID_CA_DH_3DES_CBC_CBC = "0.4.0.127.0.7.2.2.3.1.1"
        const val ID_CA_ECDH_3DES_CBC_CBC = "0.4.0.127.0.7.2.2.3.2.1"
    }
}

/** JMRTD's view of a chip, over the transport the core supplies. */
@OptIn(EngineApi::class)
private class TransportCardService(
    private val transport: ChipTransport,
    private val extended: Boolean,
    private val onExtendedLengthRefused: (String) -> Unit,
) : CardService() {
    private var open = false

    override fun open() {
        open = true
    }

    override fun isOpen(): Boolean = open

    override fun transmit(command: CommandAPDU): ResponseAPDU {
        val response = transport.transceive(command.bytes)
        if (response.size < 2) throw CardServiceException("Response without status word")
        // JMRTD goes on with short blocks by itself after this answer; it is only noted here.
        val refused = response.size == 2 && response[0] == 0x67.toByte() && response[1] == 0.toByte()
        if (refused && (command.nc > SHORT_MAX_DATA || command.ne > SHORT_MAX_ANSWER)) onExtendedLengthRefused("6700")
        return ResponseAPDU(response)
    }

    override fun getATR(): ByteArray = ByteArray(0)
    override fun isExtendedAPDULengthSupported(): Boolean = extended

    override fun close() {
        open = false
    }

    override fun isConnectionLost(e: Exception): Boolean = e.isConnectionLost()
}

private const val MAX_CAUSE_DEPTH = 8
private const val SHORT_MAX_DATA = 255
private const val SHORT_MAX_ANSWER = 256

@OptIn(EngineApi::class)
private fun Throwable.isConnectionLost(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is ConnectionLostException }

/** The status word as four hex digits, or the class name when there is none: never a message. */
private fun Throwable.statusWord(): String {
    val sw = (this as? CardServiceException)?.sw ?: -1
    return if (sw == -1) this::class.java.simpleName else sw.toString(16).uppercase().padStart(4, '0')
}

/**
 * Status words a chip answers to a wrong key during PACE/BAC (ISO 7816-4):
 * 63xx (verification failed / tries left), 6982 (security status not
 * satisfied), 6988 (incorrect secure messaging data). JMRTD reports some
 * failures without a status word (-1): [unknownCounts] decides.
 */
private fun CardServiceException.isKeyRejection(unknownCounts: Boolean): Boolean {
    val sw = sw
    if (sw == -1) return unknownCounts
    return (sw and 0xFF00) == 0x6300 || sw == 0x6982 || sw == 0x6988
}
