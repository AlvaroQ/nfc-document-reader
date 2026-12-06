package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import kotlin.test.Test
import kotlin.test.assertEquals

/** How the chip answer of the facade reads in the result of a read. */
class ChipCheckTest {
    @Test
    fun aMechanismWhoseKeyWasNotVerifiedIsNotCheckedByThisEngine() {
        // PACE-CAM passed and nothing verified its key: not a pass, and not a document without protection.
        assertEquals(
            CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_ENGINE),
            chipCheck(Facade.CheckNotAvailable, Facade.ChipReasonNotVerified),
        )
    }

    @Test
    fun theOtherAnswersKeepTheirMeaning() {
        assertEquals(CheckResult.Passed, chipCheck(Facade.CheckPassed, Facade.ChipReasonNone))
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), chipCheck(Facade.CheckFailed, Facade.ChipReasonNone))
        assertEquals(
            CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT),
            chipCheck(Facade.CheckNotAvailable, Facade.ChipReasonNotOffered),
        )
        assertEquals(
            CheckResult.notAvailable(CheckReason.DATA_UNREADABLE),
            chipCheck(Facade.CheckNotAvailable, Facade.ChipReasonUnreadable),
        )
    }
}
