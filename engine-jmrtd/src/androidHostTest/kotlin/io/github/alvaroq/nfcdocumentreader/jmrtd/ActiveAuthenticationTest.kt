package io.github.alvaroq.nfcdocumentreader.jmrtd

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.RSAEngine
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.signers.ISO9796d2Signer
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.jmrtd.lds.ActiveAuthenticationInfo
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The chip side is played with throwaway keys made at test time. */
class ActiveAuthenticationTest {
    private val provider = BouncyCastleProvider()
    private val challenge = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    private val otherChallenge = byteArrayOf(8, 7, 6, 5, 4, 3, 2, 1)

    private val rsa: KeyPair = KeyPairGenerator.getInstance("RSA", provider).apply { initialize(1024) }.generateKeyPair()
    private val ec: KeyPair =
        KeyPairGenerator.getInstance("EC", provider).apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun rsaResponse(sha256: Boolean): ByteArray {
        val key = rsa.private as RSAPrivateKey
        val signer = ISO9796d2Signer(RSAEngine(), if (sha256) SHA256Digest() else SHA1Digest(), !sha256)
        signer.init(true, RSAKeyParameters(true, key.modulus, key.privateExponent))
        // The chip signs its own nonce followed by the challenge. The nonce fills
        // the recoverable part (1024-bit key: 106 bytes with SHA-1, 93 with
        // SHA-256), so the challenge is not carried inside the signature.
        val nonce = ByteArray(if (sha256) 93 else 106) { (it * 7).toByte() }
        signer.update(nonce, 0, nonce.size)
        signer.update(challenge, 0, challenge.size)
        return signer.generateSignature()
    }

    private fun ecdsaPlain(): ByteArray {
        val der = Signature.getInstance("SHA256withECDSA", provider).run {
            initSign(ec.private)
            update(challenge)
            sign()
        }
        val sequence = ASN1Sequence.getInstance(der)
        return (0..1).map { i ->
            val raw = ASN1Integer.getInstance(sequence.getObjectAt(i)).positiveValue.toByteArray()
            ByteArray(32).also { out ->
                val from = maxOf(0, raw.size - 32)
                raw.copyInto(out, 32 - (raw.size - from), from)
            }
        }.reduce { a, b -> a + b }
    }

    private fun verify(key: java.security.PublicKey, oid: String?, challenge: ByteArray, response: ByteArray) =
        ActiveAuthentication.verify(key, oid, challenge, response, provider)

    @Test
    fun rsa_answer_with_the_implicit_sha1_trailer_is_verified() {
        val response = rsaResponse(sha256 = false)
        assertTrue(verify(rsa.public, null, challenge, response))
        assertFalse(verify(rsa.public, null, otherChallenge, response))
    }

    @Test
    fun rsa_answer_with_an_explicit_sha256_trailer_is_verified() {
        val response = rsaResponse(sha256 = true)
        assertTrue(verify(rsa.public, null, challenge, response))
        assertFalse(verify(rsa.public, null, otherChallenge, response))
    }

    @Test
    fun rsa_answer_of_another_key_or_damaged_is_rejected() {
        val other = KeyPairGenerator.getInstance("RSA", provider).apply { initialize(1024) }.generateKeyPair()
        val response = rsaResponse(sha256 = false)
        assertFalse(verify(other.public, null, challenge, response))
        assertFalse(verify(rsa.public, null, challenge, response.copyOf().also { it[10] = (it[10] + 1).toByte() }))
        assertFalse(verify(rsa.public, null, challenge, ByteArray(0)))
    }

    @Test
    fun ecdsa_plain_answer_is_verified_only_with_its_algorithm() {
        val response = ecdsaPlain()
        val oid = ActiveAuthenticationInfo.ECDSA_PLAIN_SHA256_OID
        assertTrue(verify(ec.public, oid, challenge, response))
        assertFalse(verify(ec.public, oid, otherChallenge, response))
        assertFalse(verify(ec.public, null, challenge, response))
        assertFalse(verify(ec.public, ActiveAuthenticationInfo.ECDSA_PLAIN_SHA384_OID, challenge, response))
        assertFalse(verify(ec.public, oid, challenge, response.copyOf(63)))
    }
}
