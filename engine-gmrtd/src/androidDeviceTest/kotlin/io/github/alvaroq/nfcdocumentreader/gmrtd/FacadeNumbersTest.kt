package io.github.alvaroq.nfcdocumentreader.gmrtd

import kotlin.test.Test
import kotlin.test.assertEquals
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.facade.Facade as Binding

/** The numbers the shared engine code uses are the ones of the Go facade. */
class FacadeNumbersTest {
    @Test
    fun theSharedNumbersAreTheOnesOfTheBinding() {
        assertEquals(
            listOf(
                Binding.FailureNone, Binding.FailureOther, Binding.FailureAccessControl, Binding.FailureNoSecureMessaging,
                Binding.FailureConnectionLost, Binding.FailureBadCredential,
                Binding.CheckNotAvailable, Binding.CheckPassed, Binding.CheckFailed,
                Binding.ChainReasonNone, Binding.ChainReasonNoAnchors, Binding.ChainReasonNoMatchingAnchor, Binding.ChainReasonNotValid,
                Binding.ChipReasonNone, Binding.ChipReasonNotOffered, Binding.ChipReasonUnreadable, Binding.ChipReasonNotVerified,
                Binding.ChipMethodNone, Binding.ChipMethodChipAuthentication, Binding.ChipMethodPaceCam, Binding.ChipMethodActiveAuthentication,
                Binding.FileCardAccess, Binding.FileCom, Binding.FileSod,
            ),
            listOf(
                Facade.FailureNone, Facade.FailureOther, Facade.FailureAccessControl, Facade.FailureNoSecureMessaging,
                Facade.FailureConnectionLost, Facade.FailureBadCredential,
                Facade.CheckNotAvailable, Facade.CheckPassed, Facade.CheckFailed,
                Facade.ChainReasonNone, Facade.ChainReasonNoAnchors, Facade.ChainReasonNoMatchingAnchor, Facade.ChainReasonNotValid,
                Facade.ChipReasonNone, Facade.ChipReasonNotOffered, Facade.ChipReasonUnreadable, Facade.ChipReasonNotVerified,
                Facade.ChipMethodNone, Facade.ChipMethodChipAuthentication, Facade.ChipMethodPaceCam, Facade.ChipMethodActiveAuthentication,
                Facade.FileCardAccess, Facade.FileCom, Facade.FileSod,
            ),
        )
    }
}
