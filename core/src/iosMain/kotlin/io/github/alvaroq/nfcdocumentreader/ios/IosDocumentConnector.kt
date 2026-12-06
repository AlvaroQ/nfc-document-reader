@file:OptIn(ExperimentalForeignApi::class)

package io.github.alvaroq.nfcdocumentreader.ios

import io.github.alvaroq.nfcdocumentreader.NfcAvailability
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.SystemPromptMessages
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectRequest
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.DocumentConnection
import io.github.alvaroq.nfcdocumentreader.engine.DocumentConnector
import io.github.alvaroq.nfcdocumentreader.engine.DocumentNotDetectedException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.UserCancelledException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_t
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How the phone looks for a document. */
public enum class IosPolling {
    /** ISO 14443 polling: passports and most identity cards. */
    ISO14443,

    /**
     * PACE polling (iOS 16): only documents that support PACE are detected.
     * Needed by identity cards that answer no other polling. The application
     * needs `PACE` in its `com.apple.developer.nfc.readersession.formats`
     * entitlement.
     */
    PACE,
}

/**
 * A CoreNFC tag reader session as a [DocumentConnector]: one call to
 * [connect] is one system NFC sheet and one document.
 *
 * The application needs the NFC tag reading capability, the
 * `NFCReaderUsageDescription` text and the application identifier
 * `A0000002471001` under
 * `com.apple.developer.nfc.readersession.iso7816.select-identifiers` in its
 * `Info.plist`.
 *
 * A cancelled read closes the sheet and sends nothing more to the document.
 * It keeps platform handles only: nothing read from a document is stored or
 * logged here.
 */
@EngineApi
public class IosDocumentConnector internal constructor(
    private val polling: IosPolling,
    private val nfcAvailable: () -> Boolean,
    private val newSession: (IosPolling) -> NfcSession,
    private val commandTimeout: Duration,
) : DocumentConnector {
    public constructor(polling: IosPolling = IosPolling.ISO14443) :
        this(polling, ::coreNfcAvailable, ::CoreNfcSession, COMMAND_TIMEOUT)

    override fun availability(): NfcAvailability =
        if (nfcAvailable()) NfcAvailability.AVAILABLE else NfcAvailability.UNSUPPORTED

    override suspend fun connect(
        request: ConnectRequest,
        block: suspend (DocumentConnection) -> ReadOutcome,
    ): ReadOutcome {
        val events = Events()
        val session = newSession(polling)
        val open = AtomicInt(1)
        fun close(errorMessage: String? = null) {
            if (open.compareAndSet(1, 0)) session.invalidate(errorMessage)
        }
        session.alertMessage = request.messages.waitingForDocument
        session.begin(events)
        try {
            val timeout = request.timeout
            val document = if (timeout == null) {
                events.document.await()
            } else {
                withTimeoutOrNull(timeout) { events.document.await() } ?: throw DocumentNotDetectedException()
            }
            val transport = Transport(document, commandTimeout)
            val outcome = try {
                coroutineScope {
                    var finished = false
                    // The engine blocks its thread inside a command: a cancel
                    // closes the sheet and wakes it, so nothing more is sent.
                    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            if (!finished) {
                                transport.close()
                                close()
                            }
                        }
                    }
                    try {
                        block(Connection(session, request.messages, transport))
                    } finally {
                        finished = true
                        closer.cancel()
                    }
                }
            } catch (e: ConnectionLostException) {
                // Closing the sheet ends the session under the read, and the
                // failed command can be reported before the reason is.
                val reason = withTimeoutOrNull(INVALIDATION_WAIT) { events.invalidation.await() }
                if (reason == USER_CANCELLED) throw UserCancelledException()
                close(request.messages.failure)
                throw e
            }
            if (outcome is ReadOutcome.Success) {
                session.alertMessage = request.messages.success
                close()
            } else {
                close(request.messages.failure)
            }
            return outcome
        } finally {
            // Cancelled, timed out or failed before a document answered.
            close()
        }
    }

    private class Events : NfcSessionEvents {
        val document = CompletableDeferred<NfcDocument>()
        val invalidation = CompletableDeferred<Long>()

        override fun documentConnected(document: NfcDocument) {
            this.document.complete(document)
        }

        override fun connectionFailed() {
            document.completeExceptionally(ConnectionLostException())
        }

        override fun invalidated(code: Long) {
            invalidation.complete(code)
            document.completeExceptionally(if (code == USER_CANCELLED) UserCancelledException() else DocumentNotDetectedException())
        }
    }

    private class Connection(
        private val session: NfcSession,
        private val messages: SystemPromptMessages,
        override val transport: ChipTransport,
    ) : DocumentConnection {
        override fun showProgress(progress: ReadProgress) {
            if (progress != ReadProgress.WAITING_FOR_DOCUMENT) session.alertMessage = messages.reading
        }
    }

    /** The document answers on the session queue; the engine waits for it on its own thread, never for ever. */
    private class Transport(private val document: NfcDocument, private val timeout: Duration) : ChipTransport {
        private val closed = AtomicInt(0)
        private val waiting = AtomicReference<dispatch_semaphore_t?>(null)

        override val supportsExtendedLength: Boolean = true

        /** Nothing more is sent, and a command in flight stops waiting. */
        fun close() {
            closed.value = 1
            waiting.value?.let { dispatch_semaphore_signal(it) }
        }

        override fun transceive(command: ByteArray): ByteArray {
            if (command.size < APDU_HEADER) throw ConnectionLostException()
            val answered = dispatch_semaphore_create(0)
            val response = AtomicReference<ByteArray?>(null)
            waiting.value = answered
            if (closed.value != 0) throw ConnectionLostException()
            document.send(command) { answer ->
                response.value = answer
                dispatch_semaphore_signal(answered)
            }
            val timedOut = dispatch_semaphore_wait(answered, dispatch_time(DISPATCH_TIME_NOW, timeout.inWholeNanoseconds)) != 0L
            waiting.value = null
            // A late answer must not be taken for the answer to a later command.
            if (timedOut) closed.value = 1
            if (closed.value != 0) throw ConnectionLostException()
            return response.value ?: throw ConnectionLostException()
        }
    }

    private companion object {
        /** NFCReaderSessionInvalidationErrorUserCanceled. */
        const val USER_CANCELLED = 200L
        const val APDU_HEADER = 4
        val COMMAND_TIMEOUT = 10.seconds
        val INVALIDATION_WAIT = 300.milliseconds
    }
}
