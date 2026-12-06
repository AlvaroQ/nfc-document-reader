package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.ReadError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The demo mode: a scripted read with the fictional specimen, for promotional captures. */
class DemoTest {
    @Test
    fun aDemoReadVisitsEveryStationInOrderAtRealSpeed() {
        val beats = demoScript(DemoEnding.PARTIAL)
        val stations = beats.map { it.station }.distinct()
        assertEquals(listOf(Station.DOCUMENT, Station.OPEN, Station.DATA, Station.PHOTO, Station.VERIFY), stations)
        val afterDetection = beats.dropWhile { it.station == Station.DOCUMENT }.sumOf { it.delayMillis }
        assertTrue(afterDetection in 4_000L..6_500L, "a real read takes 4 to 6 s after detection, was $afterDetection")
    }

    @Test
    fun aRejectedKeyStopsWhileOpening() {
        val beats = demoScript(DemoEnding.KEY_REJECTED)
        assertEquals(Station.OPEN, beats.last().station)
        assertEquals(ReadError.CredentialRejected, demoOutcome(DemoEnding.KEY_REJECTED).error)
        assertNull(demoOutcome(DemoEnding.KEY_REJECTED).result)
    }

    @Test
    fun eachEndingGivesItsVerdict() {
        assertEquals(Verdict.AUTHENTIC, demoOutcome(DemoEnding.AUTHENTIC).result!!.verification.verdict())
        assertEquals(Verdict.PARTIAL, demoOutcome(DemoEnding.PARTIAL).result!!.verification.verdict())
        assertEquals(Verdict.VERIFICATION_FAILED, demoOutcome(DemoEnding.VERIFICATION_FAILED).result!!.verification.verdict())
        assertEquals(ReadError.ConnectionLost, demoOutcome(DemoEnding.CONNECTION_LOST).error)
    }

    @Test
    fun anAutomaticDemoIsChosenByTheEndingNameOnly() {
        assertEquals(DemoEnding.PARTIAL, demoEndingFromArgument("partial"))
        assertEquals(DemoEnding.KEY_REJECTED, demoEndingFromArgument("KEY_REJECTED"))
        assertNull(demoEndingFromArgument("something else"))
        assertNull(demoEndingFromArgument(null))
        assertEquals(KeyForm("L898902C3", "12/08/1974", "15/04/2032"), DEMO_KEY_FORM)
    }

    @Test
    fun theDemoHolderIsTheFictionalSpecimenAndHasNoPhoto() {
        val result = demoOutcome(DemoEnding.AUTHENTIC).result!!
        assertEquals("ERIKSSON", result.mrz!!.surname)
        assertEquals("UTO", result.mrz!!.issuingState)
        assertNull(result.faceImage)
    }
}
