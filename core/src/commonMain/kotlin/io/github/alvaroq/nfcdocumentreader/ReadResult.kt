package io.github.alvaroq.nfcdocumentreader

import io.github.alvaroq.nfcdocumentreader.mrz.MrzData

/** The state of one check. A check that could not run is never reported as passed. */
public enum class CheckStatus { PASSED, FAILED, NOT_AVAILABLE }

/** Why a check has its status. Never contains document data. */
public enum class CheckReason {
    /** The check ran and its status says how it ended. */
    NONE,

    /** No trust anchors were supplied. */
    NO_TRUST_ANCHORS,

    /**
     * No supplied trust anchor carries the name of the issuer of the document
     * signer certificate. Reported as not available: the anchors say nothing
     * about this document, which is neither a pass nor a failure.
     */
    NO_MATCHING_TRUST_ANCHOR,

    /** The document does not offer the mechanism. */
    NOT_SUPPORTED_BY_DOCUMENT,

    /** The engine in use does not implement the check. */
    NOT_SUPPORTED_BY_ENGINE,

    /** The data needed by the check could not be read or parsed. */
    DATA_UNREADABLE,

    /** A hash, signature or protocol answer did not verify. */
    MISMATCH,

    /**
     * A certificate was outside its validity period. For the trust chain it is
     * said only after the issuer signature held: the dates are all that fails.
     */
    CERTIFICATE_NOT_VALID,
}

public class CheckResult(public val status: CheckStatus, public val reason: CheckReason = CheckReason.NONE) {
    override fun equals(other: Any?): Boolean = other is CheckResult && status == other.status && reason == other.reason
    override fun hashCode(): Int = status.hashCode() * 31 + reason.hashCode()
    override fun toString(): String = "CheckResult($status, $reason)"

    public companion object {
        public val Passed: CheckResult = CheckResult(CheckStatus.PASSED)
        public fun failed(reason: CheckReason = CheckReason.MISMATCH): CheckResult = CheckResult(CheckStatus.FAILED, reason)
        public fun notAvailable(reason: CheckReason): CheckResult = CheckResult(CheckStatus.NOT_AVAILABLE, reason)
    }
}

/**
 * How the chip proved it is not a copy or, when the check failed, the
 * mechanism that failed. With a check that is not available, [PACE_CAM] says
 * that PACE-CAM ran and the engine did not verify its key.
 */
public enum class ChipAuthenticationMethod { NONE, CHIP_AUTHENTICATION, PACE_CAM, ACTIVE_AUTHENTICATION }

/**
 * What [VerificationReport.isAuthentic] requires. The default, [Strict],
 * requires the four checks to have passed. Every relaxation is a named
 * option of [Builder].
 */
public class AuthenticityPolicy private constructor(builder: Builder) {
    public val acceptDocumentsWithoutChipAuthentication: Boolean = builder.acceptDocumentsWithoutChipAuthentication

    override fun toString(): String =
        "AuthenticityPolicy(acceptDocumentsWithoutChipAuthentication=$acceptDocumentsWithoutChipAuthentication)"

    public class Builder {
        /**
         * Also accepts a document that offers no way to prove its chip is not
         * a copy: `chipAuthenticity` not available with
         * [CheckReason.NOT_SUPPORTED_BY_DOCUMENT]. Such documents are genuine,
         * and a copy of one cannot be told from the original. A chip that
         * could not be checked for any other reason is still refused.
         * Default false.
         */
        public var acceptDocumentsWithoutChipAuthentication: Boolean = false

        public fun build(): AuthenticityPolicy = AuthenticityPolicy(this)
    }

    public companion object {
        /** The four checks passed. */
        public val Strict: AuthenticityPolicy = Builder().build()
    }
}

/** `AuthenticityPolicy { acceptDocumentsWithoutChipAuthentication = true }`. */
public fun AuthenticityPolicy(configure: AuthenticityPolicy.Builder.() -> Unit): AuthenticityPolicy =
    AuthenticityPolicy.Builder().apply(configure).build()

/**
 * What was verified, one item per check. No verdict is stored: read each
 * check, or ask [isAuthentic], which applies a policy that is strict unless
 * the application relaxes it by name.
 */
public class VerificationReport(
    /** Every data group read has the hash stored in EF.SOD. */
    public val dataGroupHashes: CheckResult,
    /** EF.SOD is signed by the document signer certificate it carries. */
    public val sodSignature: CheckResult,
    /**
     * The document signer certificate is issued by a supplied trust anchor.
     * Not available without anchors and when no anchor carries the issuer's
     * name; failed when one does and the certificate is not signed by it.
     */
    public val trustChain: CheckResult,
    /**
     * The chip holds the private key of the document (it is not a clone).
     * Failed when any mechanism that ran failed, even if another one passed.
     * When not available, the reason is [CheckReason.NOT_SUPPORTED_BY_DOCUMENT]
     * for a document without Chip Authentication, PACE-CAM or Active
     * Authentication, [CheckReason.DATA_UNREADABLE] when it could not be
     * checked, and [CheckReason.NOT_SUPPORTED_BY_ENGINE] when the only
     * mechanism that ran is one whose key the engine does not verify
     * (PACE-CAM with the gmrtd engine): the chip was not checked.
     */
    public val chipAuthenticity: CheckResult,
    public val chipAuthenticationMethod: ChipAuthenticationMethod = ChipAuthenticationMethod.NONE,
) {
    /** [isAuthentic] with [AuthenticityPolicy.Strict]: the four checks passed. */
    public fun isAuthentic(): Boolean = isAuthentic(AuthenticityPolicy.Strict)

    /**
     * Whether the checks say this is a genuine document read from its own
     * chip, under [policy]. A check that failed or is not available never
     * counts as passed unless [policy] names that case.
     *
     * It needs trust anchors: without them `trustChain` is not available and
     * the answer is `false`, because a forged document signed with a
     * self-made certificate passes every other check. It says nothing the
     * checks do not say: the issuer is not compared with the country the
     * document names, and the holder is not compared with anyone.
     */
    public fun isAuthentic(policy: AuthenticityPolicy): Boolean {
        val chipAccepted = chipAuthenticity.status == CheckStatus.PASSED ||
            (policy.acceptDocumentsWithoutChipAuthentication && chipAuthenticity == CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT))
        return dataGroupHashes.status == CheckStatus.PASSED &&
            sodSignature.status == CheckStatus.PASSED &&
            trustChain.status == CheckStatus.PASSED &&
            chipAccepted
    }

    override fun toString(): String =
        "VerificationReport(dataGroupHashes=$dataGroupHashes, sodSignature=$sodSignature, " +
            "trustChain=$trustChain, chipAuthenticity=$chipAuthenticity, method=$chipAuthenticationMethod)"
}

/** How the chip was opened. Not personal data. */
public enum class AccessProtocol { PACE, BAC }

/** Encoding of the face image found in DG2. */
public enum class FaceImageFormat(public val mimeType: String) {
    JPEG("image/jpeg"),
    JPEG2000("image/jp2"),
    UNKNOWN("application/octet-stream"),
}

/** Biometric container of DG2: ISO/IEC 19794-5 (tag 5F2E) or ISO/IEC 39794-5 (tag 7F2E). */
public enum class BiometricEncoding { ISO_19794_5, ISO_39794_5, UNKNOWN }

/** The face image exactly as stored in the chip. Personal data. */
public class FaceImage(
    public val bytes: ByteArray,
    public val format: FaceImageFormat,
    public val encoding: BiometricEncoding,
) {
    override fun toString(): String = "FaceImage(format=$format, encoding=$encoding)"
}

/** Elementary files a result can carry as raw bytes. */
public enum class DocumentFile { CARD_ACCESS, COM, SOD, DG1, DG2, DG11, DG12, DG14, DG15 }

/**
 * What one attempt read. Everything here is personal data held in memory
 * only; [toString] prints none of it.
 */
public class DocumentReadResult(
    /** DG1, or `null` when it was not requested. */
    public val mrz: MrzData?,
    /** The first face image of DG2, or `null` when not requested or not found. */
    public val faceImage: FaceImage?,
    public val verification: VerificationReport,
    /** Raw file contents as read, so a server can repeat the verification. */
    rawFiles: Map<DocumentFile, ByteArray>,
    public val accessProtocol: AccessProtocol,
    /** The answer to Active Authentication, when it ran, for a server that supplied the challenge. */
    public val activeAuthenticationSignature: ByteArray? = null,
) {
    public val rawFiles: Map<DocumentFile, ByteArray> = rawFiles.toMap()

    override fun toString(): String = "DocumentReadResult(accessProtocol=$accessProtocol, verification=$verification)"
}

/** Why an attempt produced no document. Verification outcomes are not errors: see [VerificationReport]. */
public sealed class ReadError {
    /** The device has no NFC, or the platform cannot read documents. */
    public data object NfcUnsupported : ReadError()
    public data object NfcDisabled : ReadError()

    /** [ReadAttempt.cancel] was called, or the user dismissed the system sheet. */
    public data object Cancelled : ReadError()

    /** No document arrived before [ReadOptions.documentTimeout] or the system session ended. */
    public data object DocumentNotDetected : ReadError()

    /** The document moved away mid-read. */
    public data object ConnectionLost : ReadError()

    /** The chip rejected the MRZ key or the CAN. */
    public data object CredentialRejected : ReadError()

    /** The credential cannot work with this chip: a CAN on a chip without PACE. */
    public data object CredentialNotUsable : ReadError()

    /** The chip answered but is not a readable ICAO 9303 document, or uses something not implemented. */
    public data object DocumentUnsupported : ReadError()

    /** Anything else. [kind] is an exception class name or a status word, never a message. */
    public class Unexpected(public val kind: String) : ReadError() {
        override fun equals(other: Any?): Boolean = other is Unexpected && kind == other.kind
        override fun hashCode(): Int = kind.hashCode()
        override fun toString(): String = "Unexpected($kind)"
    }
}

public sealed class ReadOutcome {
    public class Success(public val result: DocumentReadResult) : ReadOutcome() {
        override fun toString(): String = "Success($result)"
    }

    public class Failure(public val error: ReadError) : ReadOutcome() {
        override fun equals(other: Any?): Boolean = other is Failure && error == other.error
        override fun hashCode(): Int = error.hashCode()
        override fun toString(): String = "Failure($error)"
    }
}

/** Where an attempt is. */
public enum class ReadProgress {
    WAITING_FOR_DOCUMENT,
    OPENING,
    READING_DATA,
    READING_PHOTO,
    VERIFYING,
}

/** Whether this device can read documents right now. */
public enum class NfcAvailability { AVAILABLE, DISABLED, UNSUPPORTED }
