package io.github.alvaroq.nfcdocumentreader.jmrtd

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA224Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA384Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.engines.RSAEngine
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.signers.ISO9796d2Signer
import org.jmrtd.lds.ActiveAuthenticationInfo
import java.math.BigInteger
import java.security.Provider
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey

/**
 * Verifies the chip's answer to an Active Authentication challenge (ICAO
 * 9303 part 11 §6.1): RSA with ISO/IEC 9796-2 scheme 1, or plain ECDSA.
 */
internal object ActiveAuthentication {

    /** @param ecdsaAlgorithmOid from the ActiveAuthenticationInfo of DG14, needed for ECDSA keys. */
    fun verify(
        publicKey: PublicKey,
        ecdsaAlgorithmOid: String?,
        challenge: ByteArray,
        response: ByteArray,
        provider: Provider,
    ): Boolean = runCatching {
        when (publicKey) {
            is RSAPublicKey -> verifyRsa(publicKey, challenge, response)
            is ECPublicKey -> verifyEcdsa(publicKey, ecdsaAlgorithmOid, challenge, response, provider)
            else -> false
        }
    }.getOrDefault(false)

    private fun verifyRsa(key: RSAPublicKey, challenge: ByteArray, response: ByteArray): Boolean {
        // The trailer names the hash: 0xBC is SHA-1, otherwise the byte before 0xCC (ISO/IEC 10118-3).
        val recovered = BigInteger(1, response).modPow(key.publicExponent, key.modulus).toByteArray()
        if (recovered.size < 2) return false
        val last = recovered[recovered.size - 1].toInt() and 0xFF
        val implicit = last == 0xBC
        val digest: Digest = when {
            implicit -> SHA1Digest()
            last != 0xCC -> return false
            else -> when (recovered[recovered.size - 2].toInt() and 0xFF) {
                0x33 -> SHA1Digest()
                0x34 -> SHA256Digest()
                0x35 -> SHA512Digest()
                0x36 -> SHA384Digest()
                0x38 -> SHA224Digest()
                else -> return false
            }
        }
        val signer = ISO9796d2Signer(RSAEngine(), digest, implicit)
        signer.init(false, RSAKeyParameters(false, key.modulus, key.publicExponent))
        signer.updateWithRecoveredMessage(response)
        signer.update(challenge, 0, challenge.size)
        return signer.verifySignature(response)
    }

    private fun verifyEcdsa(
        key: ECPublicKey,
        algorithmOid: String?,
        challenge: ByteArray,
        response: ByteArray,
        provider: Provider,
    ): Boolean {
        if (response.isEmpty() || response.size % 2 != 0) return false
        val hash = when (algorithmOid) {
            ActiveAuthenticationInfo.ECDSA_PLAIN_SHA1_OID -> "SHA1"
            ActiveAuthenticationInfo.ECDSA_PLAIN_SHA224_OID -> "SHA224"
            ActiveAuthenticationInfo.ECDSA_PLAIN_SHA256_OID -> "SHA256"
            ActiveAuthenticationInfo.ECDSA_PLAIN_SHA384_OID -> "SHA384"
            ActiveAuthenticationInfo.ECDSA_PLAIN_SHA512_OID -> "SHA512"
            else -> return false
        }
        val half = response.size / 2
        val der = DERSequence(
            arrayOf(
                ASN1Integer(BigInteger(1, response.copyOfRange(0, half))),
                ASN1Integer(BigInteger(1, response.copyOfRange(half, response.size))),
            ),
        ).encoded
        return Signature.getInstance("${hash}withECDSA", provider).run {
            initVerify(key)
            update(challenge)
            verify(der)
        }
    }
}
