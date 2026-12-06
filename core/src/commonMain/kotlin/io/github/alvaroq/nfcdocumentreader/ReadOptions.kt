package io.github.alvaroq.nfcdocumentreader

import kotlin.time.Duration

/** When an MRZ key may be tried with BAC after PACE did not open the chip. */
public enum class BacFallback {
    /**
     * After a failed PACE, BAC is never tried. A chip that offers no PACE is
     * still opened with BAC: there was no PACE to fall back from.
     */
    NEVER,

    /**
     * The default: BAC is tried only when PACE failed for a reason other than
     * the chip rejecting the key, so one attempt spends at most one wrong key.
     */
    WHEN_PACE_FAILS_WITHOUT_REJECTION,

    /**
     * BAC is tried after any PACE failure, including a rejected key. A wrong
     * key is then presented twice in one attempt; some chips slow down or
     * lock after repeated wrong keys.
     */
    ALWAYS,
}

/** Files read after the chip is open. EF.SOD and what the checks need are always read. */
public enum class DataGroup(public val number: Int) {
    /** The MRZ as stored in the chip. */
    DG1(1),

    /** The face image. */
    DG2(2),

    /** Additional personal details. */
    DG11(11),

    /** Additional document details. */
    DG12(12),
}

/**
 * Texts for the system NFC sheet on iOS. Android shows no system UI, so they
 * are unused there.
 */
public class SystemPromptMessages(
    public val waitingForDocument: String = "Hold the document against the top of the phone.",
    public val reading: String = "Reading the document. Keep it still.",
    public val success: String = "Document read.",
    public val failure: String = "The document could not be read.",
)

/**
 * How one [ReadAttempt] behaves. The defaults are the safe ones: one tap is
 * one attempt, a rejected credential is never retried, BAC is tried only
 * when PACE fails without rejecting the key, and nothing is traced. Every
 * relaxation is a named option of [Builder].
 */
public class ReadOptions private constructor(builder: Builder) {
    public val dataGroups: Set<DataGroup> = builder.dataGroups.toSet()
    public val trustAnchors: TrustAnchors = builder.trustAnchors
    public val bacFallback: BacFallback = builder.bacFallback
    public val retriesAfterConnectionLoss: Int = builder.retriesAfterConnectionLoss
    public val retriesAfterRejectedCredential: Int = builder.retriesAfterRejectedCredential
    public val extendedLengthApdus: Boolean = builder.extendedLengthApdus
    public val activeAuthenticationChallenge: ByteArray? = builder.activeAuthenticationChallenge?.copyOf()
    public val documentTimeout: Duration? = builder.documentTimeout
    public val diagnostics: DiagnosticsSink? = builder.diagnostics
    public val traceApdus: Boolean = builder.traceApdus
    public val promptMessages: SystemPromptMessages = builder.promptMessages

    init {
        require(retriesAfterConnectionLoss >= 0) { "retriesAfterConnectionLoss must not be negative" }
        require(retriesAfterRejectedCredential >= 0) { "retriesAfterRejectedCredential must not be negative" }
        require(activeAuthenticationChallenge.let { it == null || it.size == AA_CHALLENGE_LENGTH }) {
            "activeAuthenticationChallenge must be 8 bytes"
        }
        require(!traceApdus || diagnostics != null) { "traceApdus needs a diagnostics sink" }
        require(documentTimeout.let { it == null || it.isPositive() }) { "documentTimeout must be positive" }
    }

    public class Builder {
        /** Default: DG1 and DG2. */
        public var dataGroups: Set<DataGroup> = setOf(DataGroup.DG1, DataGroup.DG2)

        /** CSCA certificates for the trust-chain check. Default: none, so that check is not available. */
        public var trustAnchors: TrustAnchors = TrustAnchors.None

        public var bacFallback: BacFallback = BacFallback.WHEN_PACE_FAILS_WITHOUT_REJECTION

        /**
         * Opt-in automatic retry: how many times the attempt waits for the
         * document again after the connection is lost. Default 0.
         */
        public var retriesAfterConnectionLoss: Int = 0

        /**
         * Opt-in automatic retry with the SAME credential after the chip
         * rejected it. Default 0, and it should stay 0: a rejected credential
         * is wrong, and repeated wrong keys make some chips slow down or lock.
         */
        public var retriesAfterRejectedCredential: Int = 0

        /** Extended-length APDUs when the chip and the phone support them, with fallback to normal length. */
        public var extendedLengthApdus: Boolean = true

        /**
         * The 8-byte challenge for Active Authentication, for a server that
         * wants to verify the chip's answer itself. Default: a random one.
         */
        public var activeAuthenticationChallenge: ByteArray? = null

        /** How long to wait for a document before [ReadError.DocumentNotDetected]. Default: no limit. */
        public var documentTimeout: Duration? = null

        /**
         * Receives the diagnostic trace. Default: none. The library never
         * writes logs itself; whatever the sink does with the events is the
         * integrator's decision.
         */
        public var diagnostics: DiagnosticsSink? = null

        /**
         * Opt-in: also deliver every command and response exchanged with the
         * chip to [diagnostics]. THIS TRACE CONTAINS PERSONAL DATA (it is the
         * document content, partly in clear text). Default false.
         */
        public var traceApdus: Boolean = false

        public var promptMessages: SystemPromptMessages = SystemPromptMessages()

        public fun build(): ReadOptions = ReadOptions(this)
    }

    public companion object {
        internal const val AA_CHALLENGE_LENGTH = 8

        /** The safe defaults. */
        public val Default: ReadOptions = Builder().build()
    }
}

/** `ReadOptions { bacFallback = BacFallback.NEVER }`. */
public fun ReadOptions(configure: ReadOptions.Builder.() -> Unit): ReadOptions =
    ReadOptions.Builder().apply(configure).build()

/**
 * CSCA certificates the integrator trusts. The library ships none: without
 * anchors the trust-chain check reports [CheckStatus.NOT_AVAILABLE].
 */
public sealed class TrustAnchors {
    public data object None : TrustAnchors()

    /** DER-encoded X.509 CSCA certificates. */
    public class Certificates(derCertificates: List<ByteArray>) : TrustAnchors() {
        public val derCertificates: List<ByteArray> = derCertificates.map { it.copyOf() }

        init {
            require(this.derCertificates.isNotEmpty()) { "Use TrustAnchors.None when there are no certificates" }
        }

        override fun toString(): String = "TrustAnchors.Certificates(count=${derCertificates.size})"
    }
}
