package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChainReasonNoAnchors
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChainReasonNoMatchingAnchor
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChainReasonNone
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChainReasonNotValid
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeCheckFailed
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeCheckNotAvailable
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeCheckPassed
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipMethodActiveAuthentication
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipMethodChipAuthentication
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipMethodNone
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipReasonNone
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipReasonNotOffered
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipReasonNotVerified
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipReasonUnreadable
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeChipMethodPaceCam
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFailureAccessControl
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFailureBadCredential
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFailureConnectionLost
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFailureNoSecureMessaging
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFailureNone
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFailureOther
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFileCardAccess
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFileCom
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeFileSod
import kotlinx.cinterop.ExperimentalForeignApi
import kotlin.test.Test
import kotlin.test.assertEquals

/** The numbers the shared engine code uses are the ones of the Go facade built for iOS. */
@OptIn(ExperimentalForeignApi::class)
class FacadeNumbersIosTest {
    @Test
    fun theSharedNumbersAreTheOnesOfTheBinding() {
        assertEquals(
            listOf<Long>(
                GmrtdFacadeFailureNone, GmrtdFacadeFailureOther, GmrtdFacadeFailureAccessControl, GmrtdFacadeFailureNoSecureMessaging,
                GmrtdFacadeFailureConnectionLost, GmrtdFacadeFailureBadCredential,
                GmrtdFacadeCheckNotAvailable, GmrtdFacadeCheckPassed, GmrtdFacadeCheckFailed,
                GmrtdFacadeChainReasonNone, GmrtdFacadeChainReasonNoAnchors, GmrtdFacadeChainReasonNoMatchingAnchor, GmrtdFacadeChainReasonNotValid,
                GmrtdFacadeChipReasonNone, GmrtdFacadeChipReasonNotOffered, GmrtdFacadeChipReasonUnreadable, GmrtdFacadeChipReasonNotVerified,
                GmrtdFacadeChipMethodNone, GmrtdFacadeChipMethodChipAuthentication, GmrtdFacadeChipMethodPaceCam, GmrtdFacadeChipMethodActiveAuthentication,
                GmrtdFacadeFileCardAccess, GmrtdFacadeFileCom, GmrtdFacadeFileSod,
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
