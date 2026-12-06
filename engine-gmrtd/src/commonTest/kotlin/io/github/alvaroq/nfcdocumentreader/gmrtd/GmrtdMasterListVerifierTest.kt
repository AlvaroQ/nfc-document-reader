package io.github.alvaroq.nfcdocumentreader.gmrtd

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The master list rules run in Go (go/facade/masterlist_test.go covers them one by one): here, that they are reached. */
class GmrtdMasterListVerifierTest {
    private val verifier = GmrtdMasterListVerifier()
    private val fixture = MasterListFixture
    private val day = 24L * 3600

    @Test
    fun aListSignedUnderAGivenIssuerYieldsItsCertificates() {
        val certificates = assertNotNull(verifier.verify(fixture.list, listOf(fixture.stranger, fixture.publisher), fixture.AT))

        assertEquals(fixture.LISTED, certificates.size)
        assertTrue(certificates.any { it.contentEquals(fixture.publisher) })
        assertEquals(fixture.LISTED, certificates.map { it.toList() }.toSet().size)
    }

    @Test
    fun aListUnderAnotherIssuerOfTheSameNameIsRefused() {
        assertNull(verifier.verify(fixture.list, listOf(fixture.stranger), fixture.AT))
    }

    @Test
    fun aChangedListIsRefused() {
        val changed = fixture.list
        // Inside the first listed certificate.
        changed[120] = (changed[120].toInt() xor 1).toByte()

        assertNull(verifier.verify(changed, listOf(fixture.publisher), fixture.AT))
    }

    @Test
    fun aListIsRefusedOutsideTheValidityOfItsSigner() {
        assertNull(verifier.verify(fixture.list, listOf(fixture.publisher), fixture.AT + 400 * day))
        assertNull(verifier.verify(fixture.list, listOf(fixture.publisher), fixture.AT - 60 * day))
    }

    @Test
    fun withoutAUsableIssuerTheListIsRefused() {
        assertNull(verifier.verify(fixture.list, emptyList(), fixture.AT))
        assertNull(verifier.verify(fixture.list, listOf(byteArrayOf(1, 2, 3)), fixture.AT))
        // One unusable issuer is not skipped over.
        assertNull(verifier.verify(fixture.list, listOf(fixture.publisher, byteArrayOf(1, 2, 3)), fixture.AT))
    }

    @Test
    fun whatIsNoListIsRefused() {
        assertNull(verifier.verify(ByteArray(0), listOf(fixture.publisher), fixture.AT))
        assertNull(verifier.verify(fixture.publisher, listOf(fixture.publisher), fixture.AT))
    }

    @Test
    fun anIssuerEntryMustBeExactlyOneCertificate() {
        val good = listOf(fixture.publisher)
        assertNotNull(verifier.verify(fixture.list, good, fixture.AT))

        // Two certificates in one entry: the wanted one must not be found behind another.
        assertNull(verifier.verify(fixture.list, listOf(fixture.stranger + fixture.publisher), fixture.AT))
        assertNull(verifier.verify(fixture.list, good + byteArrayOf(1, 2, 3), fixture.AT))
        assertNull(verifier.verify(fixture.list, good + ByteArray(0), fixture.AT))
        assertNull(verifier.verify(fixture.list, listOf(fixture.publisher + byteArrayOf(0)), fixture.AT))
        assertNull(verifier.verify(fixture.list, emptyList(), fixture.AT))
    }
}
