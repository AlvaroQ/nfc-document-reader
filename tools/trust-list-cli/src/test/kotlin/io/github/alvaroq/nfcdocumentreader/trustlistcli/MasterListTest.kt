package io.github.alvaroq.nfcdocumentreader.trustlistcli

import io.github.alvaroq.nfcdocumentreader.trustlistcli.Fixtures.Authority
import io.github.alvaroq.nfcdocumentreader.trustlistcli.Fixtures.DAY
import io.github.alvaroq.nfcdocumentreader.trustlistcli.Fixtures.Signer
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.bouncycastle.asn1.ASN1ObjectIdentifier

class MasterListTest {
    private val publisher = Authority("Publisher CSCA")
    private val others = listOf(Authority("CSCA One"), Authority("CSCA Two"))
    private val listed = others.map { it.certificate } + publisher.certificate
    private val signer = Signer(publisher)

    @Test
    fun aListSignedUnderAGivenIssuerYieldsItsCertificates() {
        val content = MasterList.read(Fixtures.masterList(signer, listed), listOf(publisher.certificate))

        assertEquals(listed.toSet(), content.certificates.toSet())
        assertEquals(listed.size, content.certificates.size)
        assertEquals(signer.certificate, content.signer)
        assertTrue(content.signerIssuerVerified)
    }

    @Test
    fun aCertificateListedTwiceIsReturnedOnce() {
        val content = MasterList.read(Fixtures.masterList(signer, listed + listed.first()), listOf(publisher.certificate))

        assertEquals(listed.toSet(), content.certificates.toSet())
        assertEquals(listed.size, content.certificates.size)
    }

    @Test
    fun aChangedListIsRefused() {
        val bytes = Fixtures.masterList(signer, listed)
        // Flip one bit inside the first listed certificate.
        val position = indexOf(bytes, others.first().certificate.encoded) + 40
        bytes[position] = (bytes[position].toInt() xor 1).toByte()

        refused("signature", bytes, listOf(publisher.certificate))
    }

    @Test
    fun aSignerOfAnotherAuthorityIsRefused() {
        val stranger = Authority("Publisher CSCA")

        refused("issuer", Fixtures.masterList(Signer(stranger), listed), listOf(publisher.certificate))
    }

    @Test
    fun aSignerThatVouchesForItselfIsRefused() {
        // A self-signed authority with the master list key usage, given as its own issuer.
        val keys = Fixtures.keys()
        val selfSigned = Fixtures.certificate("Rogue", keys, "Rogue", keys, authority = true, usage = Fixtures.MASTER_LIST_SIGNING)
        val bytes = Fixtures.masterList(Signer(selfSigned, keys), listed)

        refused("issuer", bytes, listOf(selfSigned))
        // An authority of the publisher signing the list directly is refused too.
        val direct = Fixtures.certificate("Sub", keys, publisher.name, publisher.keys, authority = true, usage = Fixtures.MASTER_LIST_SIGNING)
        refused("issuer", Fixtures.masterList(Signer(direct, keys), listed), listOf(publisher.certificate))
    }

    @Test
    fun withoutAnIssuerTheListIsRefusedUnlessTheCheckIsSkippedByName() {
        val bytes = Fixtures.masterList(signer, listed)

        refused("issuer", bytes, emptyList())

        val content = MasterList.read(bytes, emptyList(), skipIssuerCheck = true)
        assertEquals(listed.toSet(), content.certificates.toSet())
        assertEquals(listed.size, content.certificates.size)
        assertFalse(content.signerIssuerVerified)
    }

    @Test
    fun skippingTheIssuerCheckStillChecksTheSignature() {
        val bytes = Fixtures.masterList(signer, listed)
        val position = indexOf(bytes, others.first().certificate.encoded) + 40
        bytes[position] = (bytes[position].toInt() xor 1).toByte()

        assertContains(assertFailsWith<MasterListException> { MasterList.read(bytes, emptyList(), skipIssuerCheck = true) }.message!!, "signature")
    }

    @Test
    fun aSignerWithoutTheMasterListKeyUsageIsRefused() {
        refused("key usage", Fixtures.masterList(Signer(publisher, usage = null), listed), listOf(publisher.certificate))
    }

    @Test
    fun anExpiredSignerOrIssuerIsRefused() {
        val expired = Signer(publisher, notAfter = Date(System.currentTimeMillis() - 1000))
        refused("validity", Fixtures.masterList(expired, listed), listOf(publisher.certificate))

        val later = Date(System.currentTimeMillis() + 400 * DAY)
        assertContains(
            assertFailsWith<MasterListException> {
                MasterList.read(Fixtures.masterList(signer, listed), listOf(publisher.certificate), at = later)
            }.message!!,
            "validity",
        )
    }

    @Test
    fun signedContentThatIsNoMasterListIsRefused() {
        val otherType = Fixtures.masterList(signer, listed, contentType = ASN1ObjectIdentifier("1.2.840.113549.1.7.1"))
        refused("content type", otherType, listOf(publisher.certificate))
        refused("version", Fixtures.masterList(signer, listed, version = 1), listOf(publisher.certificate))
        refused("not a signed", ByteArray(64) { it.toByte() }, listOf(publisher.certificate))
    }

    private fun refused(reason: String, bytes: ByteArray, issuers: List<java.security.cert.X509Certificate>) {
        assertContains(assertFailsWith<MasterListException> { MasterList.read(bytes, issuers) }.message!!, reason)
    }

    private fun indexOf(bytes: ByteArray, part: ByteArray): Int =
        (0..bytes.size - part.size).first { start -> part.indices.all { bytes[start + it] == part[it] } }
}
