package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.AccessProtocol
import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.ChipAuthenticationMethod
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import io.github.alvaroq.nfcdocumentreader.mrz.MrzData
import io.github.alvaroq.nfcdocumentreader.mrz.MrzFormat

/*
 * Demo mode, for promotional captures only: a scripted read with the
 * fictional ICAO specimen, so no real document is ever shown. Offered only by
 * debuggable builds (the platform decides); nothing here touches NFC.
 */

/** How a demo read ends. */
enum class DemoEnding(val label: String) {
    AUTHENTIC("Authentic"),
    PARTIAL("Partial (issuer not checked)"),
    VERIFICATION_FAILED("Verification failed"),
    CONNECTION_LOST("Read failed"),
    KEY_REJECTED("Key rejected"),
}

/** One moment of the script: wait [delayMillis], then show [station] and, if any, the step [label]. */
class DemoBeat(val delayMillis: Long, val station: Station, val label: String? = null)

/** The beats of a demo read, at the pace of the real reads on the test phones (about 5 s after detection). */
fun demoScript(ending: DemoEnding): List<DemoBeat> {
    val opening = listOf(
        DemoBeat(0, Station.DOCUMENT),
        DemoBeat(1_800, Station.DOCUMENT, "Document detected"),
        DemoBeat(300, Station.OPEN, "PACE started"),
    )
    if (ending == DemoEnding.KEY_REJECTED) return opening + DemoBeat(900, Station.OPEN, "PACE refused")
    val reading = listOf(
        DemoBeat(1_000, Station.OPEN, "Opened with PACE"),
        DemoBeat(300, Station.DATA, "Read SOD"),
        DemoBeat(600, Station.DATA, "Read DG14"),
        DemoBeat(500, Station.DATA, "Read DG1"),
    )
    if (ending == DemoEnding.CONNECTION_LOST) return opening + reading + DemoBeat(700, Station.PHOTO)
    return opening + reading + listOf(
        DemoBeat(300, Station.PHOTO),
        DemoBeat(1_100, Station.PHOTO, "Read DG2"),
        DemoBeat(300, Station.VERIFY, "Chip authentication"),
        DemoBeat(500, Station.VERIFY, "Signature checked"),
        DemoBeat(300, Station.VERIFY),
    )
}

/** What a demo read gives: a result with the specimen, or an error. */
class DemoOutcome(val result: DocumentReadResult?, val error: ReadError?, val millis: Long)

fun demoOutcome(ending: DemoEnding): DemoOutcome {
    val passed = CheckResult.Passed
    fun report(trust: CheckResult, chip: CheckResult) =
        VerificationReport(passed, passed, trust, chip, ChipAuthenticationMethod.CHIP_AUTHENTICATION)
    fun read(report: VerificationReport) = DemoOutcome(DocumentReadResult(SPECIMEN, null, report, emptyMap(), AccessProtocol.PACE), null, 5_120)
    return when (ending) {
        DemoEnding.AUTHENTIC -> read(report(passed, passed))
        DemoEnding.PARTIAL -> read(report(CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS), passed))
        DemoEnding.VERIFICATION_FAILED ->
            read(report(CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS), CheckResult.failed(CheckReason.MISMATCH)))
        DemoEnding.CONNECTION_LOST -> DemoOutcome(null, ReadError.ConnectionLost, 0)
        DemoEnding.KEY_REJECTED -> DemoOutcome(null, ReadError.CredentialRejected, 0)
    }
}

/** The specimen of ICAO Doc 9303: a fictional person of the fictional state Utopia. */
private val SPECIMEN = MrzData(
    format = MrzFormat.TD3,
    documentCode = "P<",
    issuingState = "UTO",
    documentNumber = "L898902C3",
    surname = "ERIKSSON",
    givenNames = "ANNA MARIA",
    nationality = "UTO",
    dateOfBirth = "740812",
    dateOfExpiry = "320415",
    sex = "F",
    optionalData = "",
    checkDigitsValid = true,
)

/** The specimen key, typed into the form by an automatic demo. */
val DEMO_KEY_FORM: KeyForm = KeyForm("L898902C3", "12/08/1974", "15/04/2032")

/** The ending named by a launch argument (`partial`, `AUTHENTIC`...), or null for anything else. */
fun demoEndingFromArgument(value: String?): DemoEnding? =
    value?.trim()?.let { name -> DemoEnding.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
