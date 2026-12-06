package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

// The ICAO 9303 specimen (state "UTO"): the only document data used here.
private const val SPECIMEN_LINE_1 = "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<"
private const val SPECIMEN_LINE_2 = "L898902C36UTO7408122F1204159ZE184226B<<<<<10"
private const val SPECIMEN = SPECIMEN_LINE_1 + "\n" + SPECIMEN_LINE_2
private val SPECIMEN_KEY = AccessCredential.MrzKey("L898902C3", "740812", "120415")

class MrzScanTest {
    @Test
    fun noisyTextGivesNoKey() {
        val session = MrzScanSession()

        session.onText("")
        session.onText("REGISTRATION CARD 12 34 56")
        session.onText(SPECIMEN_LINE_2.replace("740812", "74O8l2").dropLast(6))

        assertEquals(ScanState.Scanning, session.state.value)
    }

    @Test
    fun aKeyIsConfirmedOnlyWhenTwoFramesAgree() {
        val session = MrzScanSession()

        session.onText(SPECIMEN)
        assertEquals(ScanState.Scanning, session.state.value)

        session.onText(SPECIMEN)
        val state = assertIs<ScanState.Confirmed>(session.state.value)
        assertEquals(SPECIMEN_KEY, state.key)
    }

    @Test
    fun aNoisyFrameBetweenTwoGoodOnesBreaksTheConfirmation() {
        val session = MrzScanSession()

        session.onText(SPECIMEN)
        session.onText("noise")
        session.onText(SPECIMEN)

        assertEquals(ScanState.Scanning, session.state.value)
    }

    @Test
    fun aConfirmedKeyFillsTheFormAndClearsTheCardAccessNumber() {
        val form = KeyForm(number = "old", birthDate = "x", expiryDate = "y", can = "123456")

        val filled = form.withScannedKey(SPECIMEN_KEY, currentYear = 2026)

        assertEquals(KeyForm("L898902C3", "12/08/1974", "15/04/2012"), filled)
        assertEquals(SPECIMEN_KEY, filled.credential())
    }

    @Test
    fun theCenturyOfTheBirthDateIsTheLatestNotInTheFuture() {
        val key = AccessCredential.MrzKey("AB123456", "250101", "351231")

        assertEquals("01/01/2025", KeyForm().withScannedKey(key, currentYear = 2026).birthDate)
        assertEquals("01/01/1925", KeyForm().withScannedKey(key, currentYear = 2024).birthDate)
        assertEquals("31/12/2035", KeyForm().withScannedKey(key, currentYear = 2026).expiryDate)
    }

    @Test
    fun aDeniedPermissionShowsTheTypedFormFallback() {
        val session = MrzScanSession()

        session.onProblem(CameraProblem.PERMISSION_DENIED)

        val state = assertIs<ScanState.Problem>(session.state.value)
        assertEquals(CameraProblem.PERMISSION_DENIED, state.problem)
        assertTrue(scanProblemMessage(state.problem).contains("type"))
        assertNotEquals(scanProblemMessage(CameraProblem.PERMISSION_DENIED), scanProblemMessage(CameraProblem.UNAVAILABLE))
    }

    @Test
    fun textAfterAProblemIsIgnored() {
        val session = MrzScanSession()
        session.onProblem(CameraProblem.UNAVAILABLE)

        session.onText(SPECIMEN)
        session.onText(SPECIMEN)

        assertEquals(ScanState.Problem(CameraProblem.UNAVAILABLE), session.state.value)
    }

    @Test
    fun closingKeepsNothingAndIgnoresLateFrames() {
        val session = MrzScanSession()
        session.onText(SPECIMEN)
        session.onText(SPECIMEN)
        assertIs<ScanState.Confirmed>(session.state.value)

        session.close()
        session.onText(SPECIMEN)
        session.onText(SPECIMEN)

        assertEquals(ScanState.Closed, session.state.value)
    }

    @Test
    fun aRestartForgetsTheFrameSeenBefore() {
        val session = MrzScanSession()
        session.onText(SPECIMEN)

        session.restart()
        session.onText(SPECIMEN)

        assertEquals(ScanState.Scanning, session.state.value)
    }
}
