package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.ChipAuthenticationMethod
import io.github.alvaroq.nfcdocumentreader.DiagnosticEvent
import io.github.alvaroq.nfcdocumentreader.DiagnosticStep
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The route, the verdict and the failure kinds of the redesigned screen. Synthetic data only. */
class JourneyTest {
    private val passed = CheckResult.Passed
    private val noAnchors = CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS)

    private fun report(
        hashes: CheckResult = passed,
        signature: CheckResult = passed,
        trust: CheckResult = passed,
        chip: CheckResult = passed,
    ) = VerificationReport(hashes, signature, trust, chip, ChipAuthenticationMethod.CHIP_AUTHENTICATION)

    @Test
    fun everyProgressHasItsStationInRouteOrder() {
        assertEquals(
            listOf(Station.DOCUMENT, Station.OPEN, Station.DATA, Station.PHOTO, Station.VERIFY),
            ReadProgress.entries.map(::stationOf),
        )
        assertEquals(listOf("Key", "Document", "Open", "Data", "Photo", "Verify"), Station.entries.map { it.label })
    }

    @Test
    fun fourPassedChecksAreAuthentic() {
        val r = report()
        assertEquals(Verdict.AUTHENTIC, r.verdict())
        assertEquals("Authentic", verdictHeadline(r))
    }

    @Test
    fun aCheckNotAvailableIsPartialAndSaysWhatIsMissing() {
        val r = report(trust = noAnchors)
        assertEquals(Verdict.PARTIAL, r.verdict())
        assertEquals("3 of 4 passed", verdictHeadline(r))
        assertEquals("Nothing failed. Issuer not checked.", verdictSummary(r))
    }

    @Test
    fun anyFailedCheckIsVerificationFailedEvenWithOthersNotAvailable() {
        val r = report(trust = noAnchors, chip = CheckResult.failed(CheckReason.MISMATCH))
        assertEquals(Verdict.VERIFICATION_FAILED, r.verdict())
        assertEquals("Verification failed", verdictHeadline(r))
        assertEquals("Chip failed. Do not trust this document.", verdictSummary(r))
    }

    @Test
    fun stampsCarryAShortNameAndTheStatusInWords() {
        val stamps = report(trust = noAnchors).stamps()
        assertEquals(listOf("Data", "Signature", "Issuer", "Chip"), stamps.map { it.name })
        assertEquals(listOf("Passed", "Passed", "Not checked", "Passed"), stamps.map { it.word })
    }

    @Test
    fun errorsAreGroupedByWhatThePersonShouldDo() {
        assertEquals(FailureKind.CHECK_KEY, ReadError.CredentialRejected.kind())
        assertEquals(FailureKind.CHECK_KEY, ReadError.CredentialNotUsable.kind())
        assertEquals(FailureKind.TRY_AGAIN, ReadError.ConnectionLost.kind())
        assertEquals(FailureKind.TRY_AGAIN, ReadError.DocumentNotDetected.kind())
        assertEquals(FailureKind.DEVICE, ReadError.NfcDisabled.kind())
        assertEquals(FailureKind.DEVICE, ReadError.NfcUnsupported.kind())
        assertEquals(FailureKind.DOCUMENT, ReadError.DocumentUnsupported.kind())
        assertEquals(FailureKind.DOCUMENT, ReadError.Unexpected("IOException").kind())
        assertEquals(FailureKind.CANCELLED, ReadError.Cancelled.kind())
    }

    @Test
    fun theVisibleKeyTabDecidesWhichKeyIsUsed() {
        val both = KeyForm("L898902C3", "12/08/1974", "15/04/2032", can = "123456")
        assertEquals(KeyForm("L898902C3", "12/08/1974", "15/04/2032", ""), both.forTab(KeyTab.NUMBER_AND_DATES))
        assertEquals(KeyForm(can = "123456"), both.forTab(KeyTab.CAN))
    }

    @Test
    fun stepsGetShortLabelsAndOnlyAFileNameIsRepeated() {
        assertEquals("PACE started", stepLabel(DiagnosticEvent.Step(DiagnosticStep.PACE_STARTED)))
        assertEquals("Opened with PACE", stepLabel(DiagnosticEvent.Step(DiagnosticStep.PACE_SUCCEEDED, "0.4.0")))
        assertEquals("Read DG1", stepLabel(DiagnosticEvent.Step(DiagnosticStep.FILE_READ, "DG1")))
        assertEquals("Read a file", stepLabel(DiagnosticEvent.Step(DiagnosticStep.FILE_READ, "not a file name!")))
        assertNull(stepLabel(DiagnosticEvent.Step(DiagnosticStep.ATTEMPT_STARTED)))
        assertTrue(DiagnosticStep.entries.all { it == DiagnosticStep.ATTEMPT_STARTED || it == DiagnosticStep.ATTEMPT_FINISHED || stepLabel(DiagnosticEvent.Step(it)) != null })
    }
}
