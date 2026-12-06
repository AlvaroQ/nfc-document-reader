package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.AccessProtocol
import io.github.alvaroq.nfcdocumentreader.BiometricEncoding
import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import io.github.alvaroq.nfcdocumentreader.ChipAuthenticationMethod
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.FaceImageFormat
import io.github.alvaroq.nfcdocumentreader.NfcAvailability
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import io.github.alvaroq.nfcdocumentreader.mrz.MrzData
import io.github.alvaroq.nfcdocumentreader.mrz.MrzFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun MrzData.copyDates(birth: String, expiry: String) = MrzData(
    format, documentCode, issuingState, documentNumber, surname, givenNames, nationality, birth, expiry, sex, optionalData, checkDigitsValid,
)

/** Synthetic data only: nothing here belongs to a person. */
class PresentationTest {
    private val passed = CheckResult.Passed

    private fun report(
        trust: CheckResult = passed,
        chip: CheckResult = passed,
        method: ChipAuthenticationMethod = ChipAuthenticationMethod.CHIP_AUTHENTICATION,
    ) = VerificationReport(passed, passed, trust, chip, method)

    private fun mrz(code: String = "P<", state: String = "UTO") = MrzData(
        format = MrzFormat.TD3,
        documentCode = code,
        issuingState = state,
        documentNumber = "L898902C3",
        surname = "ERIKSSON",
        givenNames = "ANNA MARIA",
        nationality = "UTO",
        dateOfBirth = "740812",
        dateOfExpiry = "120415",
        sex = "F",
        optionalData = "ZE184226B",
        checkDigitsValid = true,
    )

    private fun result(
        mrz: MrzData? = mrz(),
        report: VerificationReport = report(),
        face: FaceImage? = FaceImage(ByteArray(2048), FaceImageFormat.JPEG2000, BiometricEncoding.ISO_19794_5),
    ) = DocumentReadResult(mrz, face, report, emptyMap(), AccessProtocol.PACE)

    @Test
    fun theFourChecksAreShownInOrderWithTheirReasons() {
        val lines = report(
            trust = CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS),
            chip = CheckResult.failed(CheckReason.MISMATCH),
        ).checkLines()

        assertEquals(
            listOf(
                "Data matches the signed hashes" to "PASSED",
                "Signature of the security object" to "PASSED",
                "Signed by a trusted issuer" to "NOT_AVAILABLE (NO_TRUST_ANCHORS)",
                "Chip is not a copy" to "FAILED (MISMATCH), method CHIP_AUTHENTICATION",
            ),
            lines.map { it.label to it.text },
        )
        assertEquals(
            listOf(CheckStatus.PASSED, CheckStatus.PASSED, CheckStatus.NOT_AVAILABLE, CheckStatus.FAILED),
            lines.map { it.status },
        )
    }

    @Test
    fun aPassedCheckShowsNoReason() {
        assertEquals("PASSED, method CHIP_AUTHENTICATION", report().checkLines().last().text)
    }

    @Test
    fun strictAuthenticityNeedsAllFourChecks() {
        assertEquals(
            listOf(
                "Authentic under the strict policy: yes",
                "Authentic when a document without chip authentication is accepted: yes",
            ),
            report().authenticityLines(),
        )
        assertEquals(
            "Authentic under the strict policy: no",
            report(trust = CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS)).authenticityLines().first(),
        )
    }

    @Test
    fun theNamedRelaxationAcceptsOnlyADocumentWithoutChipAuthentication() {
        val noCopyProtection = report(
            chip = CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT),
            method = ChipAuthenticationMethod.NONE,
        )
        assertEquals(
            listOf(
                "Authentic under the strict policy: no",
                "Authentic when a document without chip authentication is accepted: yes",
            ),
            noCopyProtection.authenticityLines(),
        )

        val unreadable = report(chip = CheckResult.notAvailable(CheckReason.DATA_UNREADABLE), method = ChipAuthenticationMethod.NONE)
        assertTrue(unreadable.authenticityLines().all { it.endsWith(": no") })
    }

    @Test
    fun holderLinesShowTheMrzOrSayItWasNotRead() {
        assertEquals(
            listOf(
                "ERIKSSON, ANNA MARIA",
                "Document P< L898902C3, issued by UTO",
                "Nationality UTO, sex F",
                "Born 12/08/1974, expires 15/04/2012",
            ),
            holderLines(mrz(), currentYear = 2026),
        )
        assertEquals(listOf("The holder data was not read."), holderLines(null))
        // A date the chip gives in another shape is shown as it is, never guessed.
        assertEquals("Born 74O812, expires 1204", holderLines(mrz().copyDates("74O812", "1204"), currentYear = 2026).last())
    }

    @Test
    fun accessLineNamesTheProtocol() {
        assertEquals("Access protocol: PACE", accessLine(result()))
    }

    @Test
    fun theTestedDocumentsLineHasTheTableFields() {
        val line = testedDocumentsLine("gmrtd", result(), photoDecoded = true, millis = 5400)

        assertEquals(
            "gmrtd | P< UTO TD3 | PACE | hashes PASSED | signature PASSED | chain PASSED | " +
                "chip PASSED CHIP_AUTHENTICATION | JPEG2000/ISO_19794_5 2 kB decoded | 5400 ms",
            line,
        )
    }

    @Test
    fun theTestedDocumentsLineNamesNoHolderDataEvenWhenTheMrzHoldsIt() {
        val holder = mrz()
        val line = testedDocumentsLine("JMRTD", result(mrz = holder), photoDecoded = false, millis = 1)

        val personal = listOf(
            holder.documentNumber, holder.surname, holder.givenNames, "ANNA", holder.dateOfBirth,
            holder.dateOfExpiry, holder.optionalData, holder.nationality + " " + holder.sex,
        )
        personal.forEach { assertFalse(line.contains(it), "the line contains '$it'") }
        assertTrue(line.contains("NOT decoded"))
    }

    @Test
    fun aDocumentCodeOrStateThatDoesNotLookLikeOneIsNotCopiedIntoTheLine() {
        // A chip decides what its MRZ says: only the shapes of a code and a state are accepted.
        val hostile = mrz(code = "ERIKSSON", state = "L898902C3")
        val line = testedDocumentsLine("gmrtd", result(mrz = hostile), photoDecoded = true, millis = 1)

        assertFalse(line.contains("ERIKSSON"))
        assertFalse(line.contains("L898902C3"))
        assertTrue(line.contains("| unknown document |"))
    }

    @Test
    fun theLineSaysWhenThereIsNoHolderDataOrNoPhoto() {
        val line = testedDocumentsLine("gmrtd", result(mrz = null, face = null), photoDecoded = false, millis = 0)

        assertTrue(line.contains("| no holder data |"))
        assertTrue(line.contains("| no photo |"))
    }

    @Test
    fun everyErrorHasItsOwnMessage() {
        val errors = listOf(
            ReadError.CredentialRejected, ReadError.CredentialNotUsable, ReadError.ConnectionLost,
            ReadError.DocumentNotDetected, ReadError.DocumentUnsupported, ReadError.NfcDisabled,
            ReadError.NfcUnsupported, ReadError.Cancelled, ReadError.Unexpected("IllegalStateException"),
        )
        val messages = errors.map(::failureMessage)

        assertEquals(errors.size, messages.toSet().size)
        assertEquals(
            "The document rejected the key. Check it before trying again: wrong keys can lock a chip.",
            failureMessage(ReadError.CredentialRejected),
        )
        assertEquals("Cancelled.", failureMessage(ReadError.Cancelled))
        assertEquals("Unexpected failure: IllegalStateException", failureMessage(ReadError.Unexpected("IllegalStateException")))
    }

    @Test
    fun anUnexpectedKindIsShownOnlyWhenItLooksLikeAClassName() {
        assertEquals("Unexpected failure.", failureMessage(ReadError.Unexpected("ERIKSSON, ANNA MARIA 740812")))
    }

    @Test
    fun everyProgressStepHasAText() {
        assertEquals(ReadProgress.entries.size, ReadProgress.entries.map(::progressText).toSet().size)
        assertEquals("Waiting for the document", progressText(ReadProgress.WAITING_FOR_DOCUMENT))
    }

    @Test
    fun theAvailabilityLineNamesTheEngineNfcAndTheAnchors() {
        assertEquals("gmrtd: NFC AVAILABLE. 3 trust anchors.", availabilityText("gmrtd", NfcAvailability.AVAILABLE, 3))
        assertEquals("JMRTD: NFC UNSUPPORTED. 0 trust anchors.", availabilityText("JMRTD", NfcAvailability.UNSUPPORTED, 0))
    }
}
