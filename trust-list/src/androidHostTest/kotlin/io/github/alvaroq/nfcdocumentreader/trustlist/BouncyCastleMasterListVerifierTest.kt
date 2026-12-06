package io.github.alvaroq.nfcdocumentreader.trustlist

import io.github.alvaroq.nfcdocumentreader.trustlist.Fixtures.Authority
import io.github.alvaroq.nfcdocumentreader.trustlist.Fixtures.DAY
import io.github.alvaroq.nfcdocumentreader.trustlist.Fixtures.Signer
import java.io.ByteArrayOutputStream
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.bouncycastle.asn1.ASN1ObjectIdentifier

class BouncyCastleMasterListVerifierTest {
    private val publisher = Authority("Publisher CSCA")
    private val others = listOf(Authority("CSCA One"), Authority("CSCA Two"))
    private val listed = others.map { it.certificate } + publisher.certificate
    private val signer = Signer(publisher)
    private val verifier = BouncyCastleMasterListVerifier()
    private val now = System.currentTimeMillis() / 1000

    @Test
    fun aListSignedUnderAGivenIssuerYieldsItsCertificates() {
        val certificates = verifier.verify(Fixtures.masterList(signer, listed), listOf(publisher.certificate.encoded), now)

        assertEquals(listed.map { it.encoded.toList() }.toSet(), certificates?.map { it.toList() }?.toSet())
        assertEquals(listed.size, certificates?.size)
    }

    @Test
    fun aCertificateListedTwiceIsReturnedOnce() {
        val certificates = verifier.verify(Fixtures.masterList(signer, listed + listed.first()), listOf(publisher.certificate.encoded), now)

        assertEquals(listed.size, certificates?.size)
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

        refused("issuer", Fixtures.masterList(Signer(selfSigned, keys), listed), listOf(selfSigned))
        // An authority of the publisher signing the list directly is refused too.
        val direct = Fixtures.certificate("Sub", keys, publisher.name, publisher.keys, authority = true, usage = Fixtures.MASTER_LIST_SIGNING)
        refused("issuer", Fixtures.masterList(Signer(direct, keys), listed), listOf(publisher.certificate))
    }

    @Test
    fun anIssuerThatIsNotAnAuthorityIsRefused() {
        // A plain certificate with the publisher's name issues the signer.
        val plainKeys = Fixtures.keys()
        val plain = Fixtures.certificate(publisher.name, plainKeys, publisher.name, plainKeys)
        val keys = Fixtures.keys()
        val under = Fixtures.certificate("Master List Signer", keys, publisher.name, plainKeys, usage = Fixtures.MASTER_LIST_SIGNING)

        refused("not an authority", Fixtures.masterList(Signer(under, keys), listed), listOf(plain))
    }

    @Test
    fun aSignerHoldingTheKeyOfItsIssuerIsRefused() {
        val sameKey = Fixtures.certificate("Master List Signer", publisher.keys, publisher.name, publisher.keys, usage = Fixtures.MASTER_LIST_SIGNING)

        refused("issuer", Fixtures.masterList(Signer(sameKey, publisher.keys), listed), listOf(publisher.certificate))
    }

    @Test
    fun everySignerIsChecked() {
        val issuers = listOf(publisher.certificate.encoded)
        assertEquals(listed.size, verifier.verify(Fixtures.masterList(signer, listed, secondSigner = Signer(publisher)), issuers, now)?.size)

        refused("key usage", Fixtures.masterList(signer, listed, secondSigner = Signer(publisher, usage = null)), listOf(publisher.certificate))
        refused("issuer", Fixtures.masterList(signer, listed, secondSigner = Signer(Authority("Another CSCA"))), listOf(publisher.certificate))
    }

    @Test
    fun anExpiredIssuerDoesNotHideItsRenewalUnderTheSameKey() {
        val expired = Fixtures.certificate(
            publisher.name, publisher.keys, publisher.name, publisher.keys, authority = true,
            notBefore = Date(System.currentTimeMillis() - 3 * DAY), notAfter = Date(System.currentTimeMillis() - 2 * DAY),
        )
        val list = Fixtures.masterList(signer, listed)

        refused("validity", list, listOf(expired))
        assertEquals(listed.size, verifier.verify(list, listOf(expired.encoded, publisher.certificate.encoded), now)?.size)
    }

    @Test
    fun aVersionThatOnlyLooksLikeZeroInThirtyTwoBitsIsRefused() {
        refused("version", Fixtures.masterList(signer, listed, version = 1L shl 32), listOf(publisher.certificate))
    }

    @Test
    fun aListWithoutCertificatesIsRefused() {
        refused("no certificate", Fixtures.masterList(signer, emptyList()), listOf(publisher.certificate))
    }

    @Test
    fun withoutAnIssuerTheListIsRefused() {
        refused("issuer", Fixtures.masterList(signer, listed), emptyList())
    }

    @Test
    fun anIssuerThatIsNotACertificateIsRefused() {
        assertNull(verifier.verify(Fixtures.masterList(signer, listed), listOf(byteArrayOf(1, 2, 3)), now))
    }

    @Test
    fun aSignerWithoutTheMasterListKeyUsageIsRefused() {
        refused("key usage", Fixtures.masterList(Signer(publisher, usage = null), listed), listOf(publisher.certificate))
    }

    @Test
    fun anExpiredSignerOrIssuerIsRefused() {
        val expired = Signer(publisher, notAfter = Date(System.currentTimeMillis() - 1000))
        refused("validity", Fixtures.masterList(expired, listed), listOf(publisher.certificate))

        refused("validity", Fixtures.masterList(signer, listed), listOf(publisher.certificate), at = now + 400 * DAY / 1000)
    }

    @Test
    fun signedContentThatIsNoMasterListIsRefused() {
        val otherType = Fixtures.masterList(signer, listed, contentType = ASN1ObjectIdentifier("1.2.840.113549.1.7.1"))
        refused("content type", otherType, listOf(publisher.certificate))
        refused("version", Fixtures.masterList(signer, listed, version = 1), listOf(publisher.certificate))
        refused("not a signed", ByteArray(64) { it.toByte() }, listOf(publisher.certificate))
    }

    @Test
    fun aZipWithExactlyOneListIsRead() {
        val list = Fixtures.masterList(signer, listed)
        val archive = zip("readme.txt" to byteArrayOf(1), "lists/20261001.ml" to list)

        assertEquals(listed.size, verifier.verify(archive, listOf(publisher.certificate.encoded), now)?.size)
    }

    @Test
    fun aZipWithoutAListOrWithSeveralIsRefused() {
        val list = Fixtures.masterList(signer, listed)

        refused("zip", zip("readme.txt" to byteArrayOf(1)), listOf(publisher.certificate))
        refused("zip", zip("a.ml" to list, "b.ml" to list), listOf(publisher.certificate))
    }

    private fun refused(reason: String, bytes: ByteArray, issuers: List<X509Certificate>, at: Long = now) {
        val encoded = issuers.map { it.encoded }
        assertContains(assertFailsWith<MasterListRefused> { BouncyCastleMasterListVerifier.read(bytes, encoded, at) }.message!!, reason)
        assertNull(verifier.verify(bytes, encoded, at))
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun indexOf(bytes: ByteArray, part: ByteArray): Int =
        (0..bytes.size - part.size).first { start -> part.indices.all { bytes[start + it] == part[it] } }
}
