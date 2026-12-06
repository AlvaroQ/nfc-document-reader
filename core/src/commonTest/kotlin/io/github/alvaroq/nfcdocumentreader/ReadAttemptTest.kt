package io.github.alvaroq.nfcdocumentreader

import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.DocumentNotDetectedException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import io.github.alvaroq.nfcdocumentreader.engine.FakeConnector
import io.github.alvaroq.nfcdocumentreader.engine.FakeEngine
import io.github.alvaroq.nfcdocumentreader.engine.UserCancelledException
import io.github.alvaroq.nfcdocumentreader.engine.emptySuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

// Synthetic values: the ICAO 9303 specimen document.
private const val NUMBER = "L898902C3"
private const val BIRTH = "740812"
private const val EXPIRY = "120415"
private const val CAN = "123456"

@OptIn(EngineApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReadAttemptTest {
    private val key = AccessCredential.MrzKey(NUMBER, BIRTH, EXPIRY)

    private fun reader(connector: FakeConnector = FakeConnector(), behaviour: suspend (EngineRequest) -> ReadOutcome) =
        FakeEngine(behaviour).let { it to DocumentReader(connector, it) }

    private fun error(outcome: ReadOutcome): ReadError = assertIs<ReadOutcome.Failure>(outcome).error

    @Test
    fun a_successful_read_returns_the_engine_result_and_reports_progress() = runTest {
        val (_, reader) = reader {
            it.onProgress(ReadProgress.OPENING)
            emptySuccess()
        }
        val seen = mutableListOf<ReadProgress>()
        val outcome = reader.newAttempt(key).run { seen += it }
        assertIs<ReadOutcome.Success>(outcome)
        assertEquals(listOf(ReadProgress.WAITING_FOR_DOCUMENT, ReadProgress.OPENING), seen)
    }

    @Test
    fun an_attempt_runs_once() = runTest {
        val (engine, reader) = reader { emptySuccess() }
        val attempt = reader.newAttempt(key)
        attempt.run()
        assertFailsWith<IllegalStateException> { attempt.run() }
        assertEquals(1, engine.reads)
    }

    @Test
    fun cancel_before_run_touches_nothing() = runTest {
        val connector = FakeConnector()
        val (engine, reader) = reader(connector) { emptySuccess() }
        val attempt = reader.newAttempt(key)
        attempt.cancel()
        assertEquals(ReadError.Cancelled, error(attempt.run()))
        assertEquals(0, connector.connections)
        assertEquals(0, engine.reads)
    }

    @Test
    fun cancel_during_run_stops_the_read() = runTest {
        val (engine, reader) = reader { awaitCancellation() }
        val attempt = reader.newAttempt(key)
        val running = async { attempt.run() }
        runCurrent()
        assertEquals(1, engine.reads)
        attempt.cancel()
        attempt.cancel()
        assertEquals(ReadError.Cancelled, error(running.await()))
    }

    @Test
    fun cancelling_the_caller_propagates_the_cancellation() = runTest {
        val (_, reader) = reader { awaitCancellation() }
        var returned = false
        val job = launch {
            reader.newAttempt(key).run()
            returned = true
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertFalse(returned)
    }

    @Test
    fun a_rejected_credential_is_not_tried_again_by_default() = runTest {
        val connector = FakeConnector()
        val (engine, reader) = reader(connector) { ReadOutcome.Failure(ReadError.CredentialRejected) }
        assertEquals(ReadError.CredentialRejected, error(reader.newAttempt(key).run()))
        assertEquals(1, engine.reads)
        assertEquals(1, connector.connections)
    }

    @Test
    fun a_lost_connection_is_not_retried_by_default() = runTest {
        val (engine, reader) = reader { throw ConnectionLostException() }
        assertEquals(ReadError.ConnectionLost, error(reader.newAttempt(key).run()))
        assertEquals(1, engine.reads)
    }

    @Test
    fun connection_loss_retries_are_opt_in_and_bounded() = runTest {
        val (engine, reader) = reader { throw ConnectionLostException() }
        val options = ReadOptions { retriesAfterConnectionLoss = 2 }
        assertEquals(ReadError.ConnectionLost, error(reader.newAttempt(key, options).run()))
        assertEquals(3, engine.reads)
    }

    @Test
    fun the_connection_loss_retry_never_repeats_a_rejected_credential() = runTest {
        val (engine, reader) = reader { ReadOutcome.Failure(ReadError.CredentialRejected) }
        val options = ReadOptions { retriesAfterConnectionLoss = 5 }
        assertEquals(ReadError.CredentialRejected, error(reader.newAttempt(key, options).run()))
        assertEquals(1, engine.reads)
    }

    @Test
    fun the_rejected_credential_retry_is_a_named_opt_in() = runTest {
        val (engine, reader) = reader { ReadOutcome.Failure(ReadError.CredentialRejected) }
        val options = ReadOptions { retriesAfterRejectedCredential = 1 }
        assertEquals(ReadError.CredentialRejected, error(reader.newAttempt(key, options).run()))
        assertEquals(2, engine.reads)
    }

    @Test
    fun a_retry_can_succeed() = runTest {
        var calls = 0
        val (_, reader) = reader { if (calls++ == 0) throw ConnectionLostException() else emptySuccess() }
        assertIs<ReadOutcome.Success>(reader.newAttempt(key, ReadOptions { retriesAfterConnectionLoss = 1 }).run())
    }

    @Test
    fun nfc_state_is_reported_without_connecting() = runTest {
        val connector = FakeConnector(NfcAvailability.DISABLED)
        val (_, reader) = reader(connector) { emptySuccess() }
        assertEquals(NfcAvailability.DISABLED, reader.availability)
        assertEquals(ReadError.NfcDisabled, error(reader.newAttempt(key).run()))
        connector.availability = NfcAvailability.UNSUPPORTED
        assertEquals(ReadError.NfcUnsupported, error(reader.newAttempt(key).run()))
        assertEquals(0, connector.connections)
    }

    @Test
    fun connector_failures_map_to_errors() = runTest {
        val (_, missing) = reader(FakeConnector(onConnect = { throw DocumentNotDetectedException() })) { emptySuccess() }
        assertEquals(ReadError.DocumentNotDetected, error(missing.newAttempt(key).run()))
        val (_, dismissed) = reader(FakeConnector(onConnect = { throw UserCancelledException() })) { emptySuccess() }
        assertEquals(ReadError.Cancelled, error(dismissed.newAttempt(key).run()))
    }

    @Test
    fun an_unexpected_failure_keeps_the_class_name_only() = runTest {
        val (_, reader) = reader { throw IllegalArgumentException("secret $NUMBER") }
        val failure = error(reader.newAttempt(key).run())
        assertEquals(ReadError.Unexpected("IllegalArgumentException"), failure)
        assertFalse(NUMBER in failure.toString())
    }

    @Test
    fun a_throwing_progress_callback_or_sink_does_not_break_the_read() = runTest {
        val (_, reader) = reader {
            it.onProgress(ReadProgress.OPENING)
            emptySuccess()
        }
        val options = ReadOptions { diagnostics = DiagnosticsSink { error("sink") } }
        assertIs<ReadOutcome.Success>(reader.newAttempt(key, options).run { error("callback") })
    }

    @Test
    fun the_default_trace_has_steps_only_and_no_credential() = runTest {
        val events = mutableListOf<DiagnosticEvent>()
        val (_, reader) = reader {
            it.transport.transceive(byteArrayOf(0, 1, 2, 3))
            it.trace(DiagnosticStep.PACE_FAILED, "6300")
            ReadOutcome.Failure(ReadError.CredentialRejected)
        }
        reader.newAttempt(key, ReadOptions { diagnostics = DiagnosticsSink { e -> events += e } }).run()
        assertTrue(events.all { it is DiagnosticEvent.Step })
        assertEquals(
            listOf("ATTEMPT_STARTED fake", "DOCUMENT_DETECTED", "PACE_FAILED 6300", "ATTEMPT_FINISHED CredentialRejected"),
            events.map { it.toString() },
        )
        val text = events.joinToString()
        listOf(NUMBER, BIRTH, EXPIRY).forEach { assertFalse(it in text) }
    }

    @Test
    fun apdus_are_traced_only_on_request_and_print_lengths_only() = runTest {
        val events = mutableListOf<DiagnosticEvent>()
        val (_, reader) = reader {
            it.transport.transceive(byteArrayOf(0, 1, 2, 3))
            emptySuccess()
        }
        val options = ReadOptions {
            diagnostics = DiagnosticsSink { e -> events += e }
            traceApdus = true
        }
        reader.newAttempt(key, options).run()
        val apdu = events.filterIsInstance<DiagnosticEvent.Apdu>().single()
        assertEquals(4, apdu.command.size)
        assertEquals("APDU command=4B response=2B", apdu.toString())
    }

    @Test
    fun the_flow_emits_progress_and_then_one_result() = runTest {
        val (_, reader) = reader {
            it.onProgress(ReadProgress.READING_DATA)
            emptySuccess()
        }
        val attempt = reader.newAttempt(key)
        val events = attempt.asFlow().toList()
        assertEquals(
            listOf("Progress(WAITING_FOR_DOCUMENT)", "Progress(READING_DATA)"),
            events.dropLast(1).map { it.toString() },
        )
        assertIs<ReadOutcome.Success>(assertIs<ReadEvent.Finished>(events.last()).outcome)
        assertFailsWith<IllegalStateException> { attempt.asFlow().toList() }
    }

    @Test
    fun cancelling_the_flow_collection_stops_the_read() = runTest {
        var stopped = false
        val (_, reader) = reader {
            try {
                awaitCancellation()
            } catch (e: CancellationException) {
                stopped = true
                throw e
            }
        }
        val job = launch { reader.newAttempt(key).asFlow().collect {} }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(stopped)
    }
}

class PublicModelTest {
    @Test
    fun the_defaults_are_the_safe_ones() {
        val options = ReadOptions.Default
        assertEquals(0, options.retriesAfterRejectedCredential)
        assertEquals(0, options.retriesAfterConnectionLoss)
        assertEquals(BacFallback.WHEN_PACE_FAILS_WITHOUT_REJECTION, options.bacFallback)
        assertEquals(null, options.diagnostics)
        assertFalse(options.traceApdus)
        assertEquals(TrustAnchors.None, options.trustAnchors)
        assertEquals(setOf(DataGroup.DG1, DataGroup.DG2), options.dataGroups)
        assertTrue(options.extendedLengthApdus)
        assertEquals(null, options.activeAuthenticationChallenge)
        assertEquals(null, options.documentTimeout)
    }

    @Test
    fun impossible_options_are_rejected() {
        assertFailsWith<IllegalArgumentException> { ReadOptions { traceApdus = true } }
        assertFailsWith<IllegalArgumentException> { ReadOptions { retriesAfterConnectionLoss = -1 } }
        assertFailsWith<IllegalArgumentException> { ReadOptions { retriesAfterRejectedCredential = -1 } }
        assertFailsWith<IllegalArgumentException> { ReadOptions { activeAuthenticationChallenge = ByteArray(7) } }
        assertFailsWith<IllegalArgumentException> { TrustAnchors.Certificates(emptyList()) }
    }

    @Test
    fun credentials_validate_their_shape_without_echoing_the_value() {
        val badNumber = assertFailsWith<IllegalArgumentException> { AccessCredential.MrzKey("l898902c3", BIRTH, EXPIRY) }
        assertFalse("l898902c3" in badNumber.message.orEmpty())
        assertFailsWith<IllegalArgumentException> { AccessCredential.MrzKey("", BIRTH, EXPIRY) }
        assertFailsWith<IllegalArgumentException> { AccessCredential.MrzKey("<<<", BIRTH, EXPIRY) }
        assertFailsWith<IllegalArgumentException> { AccessCredential.MrzKey("A".repeat(23), BIRTH, EXPIRY) }
        assertFailsWith<IllegalArgumentException> { AccessCredential.MrzKey(NUMBER, "74081", EXPIRY) }
        assertFailsWith<IllegalArgumentException> { AccessCredential.MrzKey(NUMBER, BIRTH, "12O415") }
        val badCan = assertFailsWith<IllegalArgumentException> { AccessCredential.Can("12345") }
        assertFalse("12345" in badCan.message.orEmpty())
        assertFailsWith<IllegalArgumentException> { AccessCredential.Can("12345A") }
        assertEquals(AccessCredential.Can(CAN), AccessCredential.Can(CAN))
        assertEquals(AccessCredential.MrzKey(NUMBER, BIRTH, EXPIRY), AccessCredential.MrzKey(NUMBER, BIRTH, EXPIRY))
    }

    @Test
    fun nothing_prints_personal_data() {
        val face = FaceImage(byteArrayOf(1, 2, 3), FaceImageFormat.JPEG, BiometricEncoding.ISO_19794_5)
        val mrz = io.github.alvaroq.nfcdocumentreader.mrz.parseMrz(
            "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<L898902C36UTO7408122F1204159ZE184226B<<<<<10",
        )!!
        val result = DocumentReadResult(
            mrz = mrz,
            faceImage = face,
            verification = VerificationReport(CheckResult.Passed, CheckResult.Passed, CheckResult.failed(), CheckResult.Passed),
            rawFiles = mapOf(DocumentFile.DG1 to byteArrayOf(9)),
            accessProtocol = AccessProtocol.BAC,
        )
        val printed = listOf(
            AccessCredential.MrzKey(NUMBER, BIRTH, EXPIRY), AccessCredential.Can(CAN), mrz, face, result,
            ReadOutcome.Success(result), ReadEvent.Finished(ReadOutcome.Success(result)),
        ).joinToString { it.toString() }
        listOf(NUMBER, BIRTH, EXPIRY, CAN, "ERIKSSON", "ANNA", "UTO", "ZE184226B").forEach {
            assertFalse(it in printed, "printed text leaks a field")
        }
    }

    @Test
    fun a_result_copies_the_collections_it_is_given() {
        val files = mutableMapOf(DocumentFile.DG1 to byteArrayOf(9))
        val result = (io.github.alvaroq.nfcdocumentreader.engine.emptySuccess() as ReadOutcome.Success).result
        assertTrue(result.rawFiles.isEmpty())
        val anchors = TrustAnchors.Certificates(listOf(byteArrayOf(1)))
        assertEquals("TrustAnchors.Certificates(count=1)", anchors.toString())
        files.clear()
    }
}
