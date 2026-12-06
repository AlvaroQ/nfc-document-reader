package io.github.alvaroq.nfcdocumentreader.jmrtd

import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.jmrtd.lds.SODFile
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DAY = 24L * 60 * 60 * 1000

/** Throwaway keys and certificates made at test time: nothing here comes from a real document. */
class PassiveAuthenticationTest {
    private val provider = BouncyCastleProvider()
    private val now = Date()

    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC", provider).apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun certificate(
        subject: String,
        subjectKeys: KeyPair,
        issuer: String,
        issuerKeys: KeyPair,
        notAfter: Date = Date(now.time + 365 * DAY),
    ): X509Certificate {
        val builder = JcaX509v3CertificateBuilder(
            X500Name(issuer), BigInteger.valueOf(System.nanoTime()), Date(now.time - 2 * 365 * DAY), notAfter,
            X500Name(subject), subjectKeys.public,
        )
        val signer = JcaContentSignerBuilder("SHA256withECDSA").setProvider(provider).build(issuerKeys.private)
        return JcaX509CertificateConverter().setProvider(provider).getCertificate(builder.build(signer))
    }

    private val cscaKeys = keyPair()
    private val csca = certificate("CN=Test CSCA,C=UT", cscaKeys, "CN=Test CSCA,C=UT", cscaKeys)
    private val signerKeys = keyPair()
    private val documentSigner = certificate("CN=Test DS,C=UT", signerKeys, "CN=Test CSCA,C=UT", cscaKeys)

    private val dg1 = byteArrayOf(0x61, 0x03, 1, 2, 3)
    private val dg2 = byteArrayOf(0x75, 0x02, 4, 5)
    private val files = mapOf(1 to dg1, 2 to dg2)

    private fun sod(signer: X509Certificate = documentSigner, keys: KeyPair = signerKeys): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        return SODFile("SHA-256", "SHA256withECDSA", files.mapValues { digest.digest(it.value) }, keys.private, signer).encoded
    }

    private fun anchors(vararg certificates: X509Certificate) = TrustAnchors.Certificates(certificates.map { it.encoded })

    private fun verify(sod: ByteArray, read: Map<Int, ByteArray> = files, anchors: TrustAnchors = anchors(csca)) =
        PassiveAuthentication.verify(sod, read, anchors, provider, now)

    @Test
    fun an_untouched_document_with_its_anchor_passes_every_check() {
        val result = verify(sod())
        assertEquals(CheckResult.Passed, result.dataGroupHashes)
        assertEquals(CheckResult.Passed, result.sodSignature)
        assertEquals(CheckResult.Passed, result.trustChain)
    }

    @Test
    fun a_changed_data_group_fails_the_hash_check_only() {
        val result = verify(sod(), read = mapOf(1 to dg1, 2 to byteArrayOf(0x75, 0x02, 4, 6)))
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), result.dataGroupHashes)
        assertEquals(CheckResult.Passed, result.sodSignature)
        assertEquals(CheckResult.Passed, result.trustChain)
    }

    @Test
    fun a_data_group_the_sod_does_not_list_fails_the_hash_check() {
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), verify(sod(), read = files + (11 to byteArrayOf(1))).dataGroupHashes)
    }

    @Test
    fun a_changed_sod_fails_its_signature() {
        val bytes = sod()
        val digest = MessageDigest.getInstance("SHA-256").digest(dg1)
        val at = bytes.indices.first { i -> digest.indices.all { bytes[i + it] == digest[it] } }
        bytes[at] = (bytes[at] + 1).toByte()
        val result = verify(bytes)
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), result.sodSignature)
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), result.dataGroupHashes)
    }

    @Test
    fun without_anchors_the_trust_chain_is_not_available_and_never_passed() {
        val result = verify(sod(), anchors = TrustAnchors.None)
        assertEquals(CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS), result.trustChain)
        assertEquals(CheckResult.Passed, result.sodSignature)
    }

    @Test
    fun an_issuer_that_is_not_among_the_anchors_is_not_available_and_not_a_failure() {
        val otherKeys = keyPair()
        val other = certificate("CN=Other CSCA,C=UT", otherKeys, "CN=Other CSCA,C=UT", otherKeys)
        assertEquals(CheckResult.notAvailable(CheckReason.NO_MATCHING_TRUST_ANCHOR), verify(sod(), anchors = anchors(other)).trustChain)
    }

    @Test
    fun an_anchor_with_the_same_name_and_another_key_fails() {
        val forgedKeys = keyPair()
        val forged = certificate("CN=Test CSCA,C=UT", forgedKeys, "CN=Test CSCA,C=UT", forgedKeys)
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), verify(sod(), anchors = anchors(forged)).trustChain)
        assertEquals(CheckResult.Passed, verify(sod(), anchors = anchors(forged, csca)).trustChain)
    }

    @Test
    fun a_self_made_signer_passes_the_signature_but_not_the_trust_chain() {
        val attackerKeys = keyPair()
        val attacker = certificate("CN=Test DS,C=UT", attackerKeys, "CN=Test CSCA,C=UT", attackerKeys)
        val result = verify(sod(attacker, attackerKeys))
        assertEquals(CheckResult.Passed, result.sodSignature)
        assertEquals(CheckResult.failed(CheckReason.MISMATCH), result.trustChain)
    }

    @Test
    fun an_expired_document_signer_is_reported() {
        val expired = certificate("CN=Test DS,C=UT", signerKeys, "CN=Test CSCA,C=UT", cscaKeys, notAfter = Date(now.time - DAY))
        assertEquals(CheckResult.failed(CheckReason.CERTIFICATE_NOT_VALID), verify(sod(expired)).trustChain)
    }

    @Test
    fun unreadable_data_fails_and_unusable_anchors_do_not_match() {
        val garbage = verify(byteArrayOf(0x77, 0x02, 1, 2))
        assertEquals(CheckResult.failed(CheckReason.DATA_UNREADABLE), garbage.dataGroupHashes)
        assertEquals(CheckResult.failed(CheckReason.DATA_UNREADABLE), garbage.sodSignature)
        assertEquals(CheckResult.failed(CheckReason.DATA_UNREADABLE), garbage.trustChain)
        assertEquals(CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS), verify(ByteArray(0), anchors = TrustAnchors.None).trustChain)
        val badAnchor = TrustAnchors.Certificates(listOf(byteArrayOf(1, 2, 3)))
        assertEquals(CheckResult.notAvailable(CheckReason.NO_MATCHING_TRUST_ANCHOR), verify(sod(), anchors = badAnchor).trustChain)
    }
}
