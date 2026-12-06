package io.github.alvaroq.nfcdocumentreader

import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectRequest
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.DocumentConnector
import io.github.alvaroq.nfcdocumentreader.engine.DocumentNotDetectedException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import io.github.alvaroq.nfcdocumentreader.engine.ListeningHandle
import io.github.alvaroq.nfcdocumentreader.engine.ReaderEngine
import io.github.alvaroq.nfcdocumentreader.engine.UserCancelledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Reads ICAO 9303 documents. Create one per screen with the platform factory
 * of the engine artifact in use, then one [ReadAttempt] per tap.
 */
@OptIn(EngineApi::class)
public class DocumentReader @EngineApi constructor(
    private val connector: DocumentConnector,
    private val engine: ReaderEngine,
) {
    /** Whether this device can read documents right now. */
    public val availability: NfcAvailability get() = connector.availability()

    /** The engine in use, for diagnostics and test matrices. */
    public val engineName: String get() = engine.name

    /** A single-use attempt to read one document with [credential]. Nothing touches NFC until [ReadAttempt.run]. */
    public fun newAttempt(credential: AccessCredential, options: ReadOptions = ReadOptions.Default): ReadAttempt =
        ReadAttempt(connector, engine, credential, options)

    /**
     * Keeps the NFC reader listening while the reading screen is visible, so
     * a document placed before an attempt starts (while its key is typed or
     * scanned) is used by that attempt. Reads nothing by itself. Close the
     * handle when the screen goes away. A no-op on platforms where the
     * system owns the NFC session (iOS).
     */
    public fun keepListening(): ListeningHandle = connector.keepListening()
}

/**
 * One attempt to read one document. Single use: [run] works once, and a new
 * tap needs a new attempt from [DocumentReader.newAttempt].
 */
@OptIn(EngineApi::class)
public class ReadAttempt internal constructor(
    private val connector: DocumentConnector,
    private val engine: ReaderEngine,
    private val credential: AccessCredential,
    private val options: ReadOptions,
) {
    private val started = Mutex()
    private val cancelRequested = Job()

    /**
     * Waits for a document, reads it and returns what happened. Never throws
     * for a failed read: see [ReadOutcome.Failure]. Cancelling the calling
     * coroutine stops the read and rethrows the cancellation as usual.
     *
     * @param onProgress called from the reading thread.
     * @throws IllegalStateException when called a second time.
     */
    public suspend fun run(onProgress: (ReadProgress) -> Unit = {}): ReadOutcome {
        check(started.tryLock()) { "A ReadAttempt runs once: create a new attempt for a new try" }
        if (cancelRequested.isCompleted) return ReadOutcome.Failure(ReadError.Cancelled)
        return try {
            coroutineScope {
                val work = async { execute(onProgress) }
                val watcher = launch {
                    cancelRequested.join()
                    work.cancel()
                }
                try {
                    work.await()
                } finally {
                    watcher.cancel()
                }
            }
        } catch (e: CancellationException) {
            // The caller's own cancellation wins; otherwise it was cancel().
            currentCoroutineContext().ensureActive()
            trace(DiagnosticStep.ATTEMPT_FINISHED, "Cancelled")
            ReadOutcome.Failure(ReadError.Cancelled)
        }
    }

    /**
     * Stops the attempt: [run] returns [ReadError.Cancelled]. Safe from any
     * thread, before or during [run], and more than once.
     */
    public fun cancel() {
        cancelRequested.complete()
    }

    private suspend fun execute(onProgress: (ReadProgress) -> Unit): ReadOutcome {
        trace(DiagnosticStep.ATTEMPT_STARTED, engine.name)
        when (connector.availability()) {
            NfcAvailability.UNSUPPORTED -> return finished(ReadOutcome.Failure(ReadError.NfcUnsupported))
            NfcAvailability.DISABLED -> return finished(ReadOutcome.Failure(ReadError.NfcDisabled))
            NfcAvailability.AVAILABLE -> Unit
        }
        var connectionRetries = options.retriesAfterConnectionLoss
        var rejectionRetries = options.retriesAfterRejectedCredential
        val progress: (ReadProgress) -> Unit = { runCatching { onProgress(it) } }
        while (true) {
            progress(ReadProgress.WAITING_FOR_DOCUMENT)
            val outcome = readOnce(progress)
            val error = (outcome as? ReadOutcome.Failure)?.error
            val retry = when (error) {
                ReadError.ConnectionLost -> connectionRetries-- > 0
                ReadError.CredentialRejected -> rejectionRetries-- > 0
                else -> false
            }
            if (!retry) return finished(outcome)
            trace(DiagnosticStep.RETRY, error.toString())
        }
    }

    private suspend fun readOnce(progress: (ReadProgress) -> Unit): ReadOutcome =
        try {
            connector.connect(ConnectRequest(options.documentTimeout, options.promptMessages)) { connection ->
                trace(DiagnosticStep.DOCUMENT_DETECTED, null)
                engine.read(
                    EngineRequest(
                        transport = if (options.traceApdus) TracingTransport(connection.transport) else connection.transport,
                        credential = credential,
                        options = options,
                        onProgress = {
                            runCatching { connection.showProgress(it) }
                            progress(it)
                        },
                        trace = ::trace,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: ConnectionLostException) {
            ReadOutcome.Failure(ReadError.ConnectionLost)
        } catch (_: DocumentNotDetectedException) {
            ReadOutcome.Failure(ReadError.DocumentNotDetected)
        } catch (_: UserCancelledException) {
            ReadOutcome.Failure(ReadError.Cancelled)
        } catch (e: Throwable) {
            // The class name only: a message could carry document data.
            ReadOutcome.Failure(ReadError.Unexpected(e::class.simpleName ?: "Throwable"))
        }

    private fun finished(outcome: ReadOutcome): ReadOutcome {
        val detail = when (outcome) {
            is ReadOutcome.Success -> "Success"
            is ReadOutcome.Failure -> outcome.error.toString()
        }
        trace(DiagnosticStep.ATTEMPT_FINISHED, detail)
        return outcome
    }

    /** A sink that throws must not break a read. */
    private fun trace(step: DiagnosticStep, detail: String?) {
        val sink = options.diagnostics ?: return
        runCatching { sink.onEvent(DiagnosticEvent.Step(step, detail)) }
    }

    private inner class TracingTransport(private val delegate: ChipTransport) : ChipTransport {
        override val supportsExtendedLength: Boolean get() = delegate.supportsExtendedLength

        override fun transceive(command: ByteArray): ByteArray {
            val response = delegate.transceive(command)
            val sink = options.diagnostics
            if (sink != null) runCatching { sink.onEvent(DiagnosticEvent.Apdu(command.copyOf(), response.copyOf())) }
            return response
        }
    }
}

/** What [asFlow] emits: progress, then exactly one [Finished]. */
public sealed class ReadEvent {
    public class Progress(public val progress: ReadProgress) : ReadEvent() {
        override fun toString(): String = "Progress($progress)"
    }

    public class Finished(public val outcome: ReadOutcome) : ReadEvent() {
        override fun toString(): String = "Finished($outcome)"
    }
}

/**
 * The attempt as a cold flow, for Compose and other flow consumers:
 * collecting runs it, and cancelling the collection stops the read. Like
 * [ReadAttempt.run] it works once: a second collection fails with
 * [IllegalStateException].
 */
public fun ReadAttempt.asFlow(): Flow<ReadEvent> {
    val attempt = this
    return channelFlow {
        val outcome = attempt.run(onProgress = { progress -> trySend(ReadEvent.Progress(progress)) })
        send(ReadEvent.Finished(outcome))
    }
}
