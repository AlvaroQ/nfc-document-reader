package io.github.alvaroq.nfcdocumentreader.engine

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.DiagnosticStep
import io.github.alvaroq.nfcdocumentreader.NfcAvailability
import io.github.alvaroq.nfcdocumentreader.ReadOptions
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.SystemPromptMessages
import kotlin.time.Duration

/**
 * The contract between the core and the engines. It is public only because
 * engines live in other artifacts: it can change in any release and is not
 * covered by the compatibility promise of the reading API.
 */
@RequiresOptIn(
    message = "Engine contract of nfc-document-reader: for engine implementations only, it can change in any release.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR, AnnotationTarget.PROPERTY)
public annotation class EngineApi

/** The link to one chip: sends a command APDU and returns the response APDU, status word included. */
@EngineApi
public interface ChipTransport {
    /** Whether commands and responses longer than 255/256 bytes can be exchanged. */
    public val supportsExtendedLength: Boolean

    /**
     * Blocks until the chip answers.
     * @throws ConnectionLostException when the document left the field.
     */
    public fun transceive(command: ByteArray): ByteArray
}

/** The document left the field. */
@EngineApi
public class ConnectionLostException : Exception()

/** No document arrived in time, or the system session ended without one. */
@EngineApi
public class DocumentNotDetectedException : Exception()

/** The user dismissed the system NFC sheet. */
@EngineApi
public class UserCancelledException : Exception()

/** One detected document. */
@EngineApi
public interface DocumentConnection {
    public val transport: ChipTransport

    /** Lets a platform with system UI (iOS) show where the read is. */
    public fun showProgress(progress: ReadProgress) {}
}

@EngineApi
public class ConnectRequest(
    public val timeout: Duration?,
    public val messages: SystemPromptMessages,
)

/** The platform NFC side: waits for a document and gives a transport to it. */
@EngineApi
public interface DocumentConnector {
    public fun availability(): NfcAvailability

    /**
     * Waits for one document, runs [block] with it and releases it. Exactly
     * one document per call.
     * @throws DocumentNotDetectedException
     * @throws UserCancelledException
     * @throws ConnectionLostException
     */
    public suspend fun connect(
        request: ConnectRequest,
        block: suspend (DocumentConnection) -> ReadOutcome,
    ): ReadOutcome

    /** See [io.github.alvaroq.nfcdocumentreader.DocumentReader.keepListening]. */
    public fun keepListening(): ListeningHandle = ListeningHandle {}
}

/** Releases what [DocumentConnector.keepListening] holds. Closing twice is harmless. */
public fun interface ListeningHandle {
    public fun close()
}

/** What an engine needs for one read of one document. */
@EngineApi
public class EngineRequest(
    public val transport: ChipTransport,
    public val credential: AccessCredential,
    public val options: ReadOptions,
    public val onProgress: (ReadProgress) -> Unit,
    /** Reports a step without personal data; a no-op when no sink is set. */
    public val trace: (step: DiagnosticStep, detail: String?) -> Unit,
)

/**
 * The ICAO 9303 protocol side: opens the chip behind a transport, reads and
 * verifies. One call is one try with the credential: an engine never
 * presents a credential again after the chip rejected it, except for the BAC
 * step that [ReadOptions.bacFallback] allows.
 */
@EngineApi
public interface ReaderEngine {
    public val name: String

    /** @throws ConnectionLostException when the transport reports it. */
    public suspend fun read(request: EngineRequest): ReadOutcome
}
