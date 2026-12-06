package io.github.alvaroq.nfcdocumentreader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VerificationReportTest {
    private val passed = CheckResult.Passed
    private val withoutChipProtection = AuthenticityPolicy { acceptDocumentsWithoutChipAuthentication = true }

    private fun report(
        hashes: CheckResult = passed,
        signature: CheckResult = passed,
        chain: CheckResult = passed,
        chip: CheckResult = passed,
    ) = VerificationReport(hashes, signature, chain, chip)

    @Test
    fun fourPassedChecksAreAnAuthenticDocument() {
        assertTrue(report().isAuthentic())
        assertTrue(report().isAuthentic(AuthenticityPolicy.Strict))
        assertTrue(report().isAuthentic(withoutChipProtection))
    }

    @Test
    fun anyCheckThatFailedOrCouldNotRunIsNotAuthenticUnderAnyPolicy() {
        val notPassed = listOf(
            CheckResult.failed(),
            CheckResult.failed(CheckReason.CERTIFICATE_NOT_VALID),
            CheckResult.notAvailable(CheckReason.DATA_UNREADABLE),
            CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_ENGINE),
            CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS),
            CheckResult.notAvailable(CheckReason.NO_MATCHING_TRUST_ANCHOR),
        )
        for (result in notPassed) {
            val reports = listOf(report(hashes = result), report(signature = result), report(chain = result), report(chip = result))
            for (report in reports) {
                assertFalse(report.isAuthentic(), report.toString())
                assertFalse(report.isAuthentic(withoutChipProtection), report.toString())
            }
        }
    }

    // A forged chip signed with a self-made certificate holds "its" key and matches "its" hashes.
    @Test
    fun aDocumentWhoseIssuerNoAnchorKnowsIsNotAuthentic() {
        val forged = report(chain = CheckResult.notAvailable(CheckReason.NO_MATCHING_TRUST_ANCHOR))

        assertFalse(forged.isAuthentic())
        assertFalse(forged.isAuthentic(withoutChipProtection))
    }

    @Test
    fun aDocumentWithoutChipAuthenticationIsAcceptedOnlyWhenThePolicySaysSo() {
        val unprotected = report(chip = CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT))

        assertFalse(unprotected.isAuthentic())
        assertTrue(unprotected.isAuthentic(withoutChipProtection))
        // The relaxation is about the chip only.
        for (other in listOf(CheckResult.failed(), CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT))) {
            val chip = CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT)
            assertFalse(report(hashes = other, chip = chip).isAuthentic(withoutChipProtection))
            assertFalse(report(signature = other, chip = chip).isAuthentic(withoutChipProtection))
            assertFalse(report(chain = other, chip = chip).isAuthentic(withoutChipProtection))
        }
    }

    @Test
    fun thePolicyIsStrictUnlessRelaxedByName() {
        assertFalse(AuthenticityPolicy.Strict.acceptDocumentsWithoutChipAuthentication)
        assertFalse(AuthenticityPolicy {}.acceptDocumentsWithoutChipAuthentication)
        assertEquals("AuthenticityPolicy(acceptDocumentsWithoutChipAuthentication=true)", withoutChipProtection.toString())
    }
}
