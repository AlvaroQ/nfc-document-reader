@file:OptIn(EngineApi::class)

package io.github.alvaroq.nfcdocumentreader.ios

import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.SystemPromptMessages
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectRequest
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.DocumentNotDetectedException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.UserCancelledException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.AtomicInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The rules of the iOS connector against a session that is not CoreNFC. */
class IosDocumentConnectorTest {
    private class FakeDocument(private val answers: Boolean = true) : NfcDocument {
        val commands = AtomicInt(0)

        override fun send(command: ByteArray, onAnswer: (ByteArray?) -> Unit) {
            commands.incrementAndGet()
            if (answers) onAnswer(byteArrayOf(0x90.toByte(), 0x00))
        }
    }

    private class FakeSession(private val onBegin: (NfcSessionEvents) -> Unit) : NfcSession {
        val invalidations = mutableListOf<String?>()
        var events: NfcSessionEvents? = null
        override var alertMessage: String = ""

        override fun begin(events: NfcSessionEvents) {
            this.events = events
            onBegin(events)
        }

        override fun invalidate(errorMessage: String?) {
            invalidations += errorMessage
        }
    }

    private val messages = SystemPromptMessages()
    private val command = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x0C)

    private fun connector(session: FakeSession, commandTimeout: Duration = 5.seconds) =
        IosDocumentConnector(IosPolling.ISO14443, { true }, { session }, commandTimeout)

    private fun request(timeout: Duration? = null) = ConnectRequest(timeout, messages)

    @Test
    fun aReadDocumentClosesTheSheetOnceWithTheSuccessText() = runBlocking {
        val document = FakeDocument()
        val session = FakeSession { it.documentConnected(document) }

        val outcome = connector(session).connect(request()) { connection ->
            assertEquals(2, connection.transport.transceive(command).size)
            ReadOutcome.Failure(ReadError.DocumentUnsupported)
        }

        assertIs<ReadOutcome.Failure>(outcome)
        assertEquals(1, document.commands.value)
        assertEquals(listOf<String?>(messages.failure), session.invalidations)
    }

    @Test
    fun aSheetClosedByTheUserIsACancel() = runBlocking<Unit> {
        val session = FakeSession { it.invalidated(200) }

        assertFailsWith<UserCancelledException> { connector(session).connect(request()) { error("no document") } }
        assertEquals(1, session.invalidations.size)
    }

    @Test
    fun aSessionThatEndsWithoutADocumentIsNoDocument() = runBlocking<Unit> {
        val session = FakeSession { it.invalidated(201) }

        assertFailsWith<DocumentNotDetectedException> { connector(session).connect(request()) { error("no document") } }
    }

    @Test
    fun noDocumentWithinTheTimeoutIsNoDocumentAndTheSheetIsClosed() = runBlocking<Unit> {
        val session = FakeSession { }

        assertFailsWith<DocumentNotDetectedException> { connector(session).connect(request(50.milliseconds)) { error("no document") } }
        assertEquals(listOf<String?>(null), session.invalidations)
    }

    @Test
    fun aDocumentThatDoesNotConnectIsALostConnection() = runBlocking<Unit> {
        val session = FakeSession { it.connectionFailed() }

        assertFailsWith<ConnectionLostException> { connector(session).connect(request()) { error("no document") } }
    }

    @Test
    fun aCommandThatIsNeverAnsweredIsALostConnectionAndNothingMoreIsSent() = runBlocking<Unit> {
        val document = FakeDocument(answers = false)
        val session = FakeSession { it.documentConnected(document) }
        var transport: ChipTransport? = null

        assertFailsWith<ConnectionLostException> {
            withTimeout(3.seconds) {
                connector(session, commandTimeout = 100.milliseconds).connect(request()) { connection ->
                    transport = connection.transport
                    withContext(Dispatchers.IO) { connection.transport.transceive(command) }
                    error("no answer")
                }
            }
        }
        assertFailsWith<ConnectionLostException> { transport!!.transceive(command) }
        assertEquals(1, document.commands.value)
        assertEquals(listOf<String?>(messages.failure), session.invalidations)
    }

    @Test
    fun theSheetClosedByTheUserUnderACommandIsACancel() = runBlocking<Unit> {
        val document = FakeDocument(answers = false)
        val session = FakeSession { it.documentConnected(document) }

        assertFailsWith<UserCancelledException> {
            connector(session, commandTimeout = 100.milliseconds).connect(request()) { connection ->
                // The failed command is reported first, the reason a little later.
                val reason = async(Dispatchers.IO) {
                    delay(150.milliseconds)
                    session.events!!.invalidated(200)
                }
                try {
                    withContext(Dispatchers.IO) { connection.transport.transceive(command) }
                } finally {
                    reason.start()
                }
                error("no answer")
            }
        }
    }

    @Test
    fun aCancelledReadClosesTheSheetAndSendsNothingMore() = runBlocking<Unit> {
        val document = FakeDocument(answers = false)
        val session = FakeSession { it.documentConnected(document) }
        val sending = CompletableDeferred<Unit>()
        val sentAfterwards = CompletableDeferred<Boolean>()

        val read = async(Dispatchers.Default) {
            connector(session, commandTimeout = 5.seconds).connect(request()) { connection ->
                // As an engine does: a blocking loop that a cancel cannot interrupt.
                withContext(Dispatchers.IO) {
                    sending.complete(Unit)
                    val first = runCatching { connection.transport.transceive(command) }
                    val second = runCatching { connection.transport.transceive(command) }
                    sentAfterwards.complete(first.isSuccess || second.isSuccess)
                }
                error("cancelled")
            }
        }
        sending.await()
        delay(50.milliseconds)

        withTimeout(1.seconds) { read.cancelAndJoin() }

        assertTrue(read.isCancelled)
        assertEquals(false, sentAfterwards.await())
        assertEquals(1, document.commands.value)
        assertEquals(listOf<String?>(null), session.invalidations)
    }
}
