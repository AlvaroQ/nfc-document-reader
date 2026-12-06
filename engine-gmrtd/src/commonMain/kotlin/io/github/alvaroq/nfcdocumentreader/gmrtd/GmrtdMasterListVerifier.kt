package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.MasterListVerifier

/**
 * A [MasterListVerifier] on the gmrtd code this engine already carries, for
 * Android and iOS. It reads no document and makes no network request.
 *
 * A list is accepted only when all of this holds:
 * - the signed content is a master list of version 0;
 * - every signature of the object verifies with a certificate carried in it;
 * - that signer certificate has the master list signing key usage, is inside
 *   its validity period and is not an authority;
 * - the signer certificate was issued by one of the given issuers: an
 *   authority inside its validity period, with the issuer name the signer
 *   gives and another key.
 *
 * gmrtd asks two more things of the signer certificate: the digitalSignature
 * key usage, and an authority key identifier equal to the subject key
 * identifier of its issuer. The listed certificates themselves are not
 * judged: they are returned as the publisher listed them, expired ones and
 * link certificates included.
 */
public class GmrtdMasterListVerifier : MasterListVerifier {
    override fun verify(masterList: ByteArray, issuerCertificates: List<ByteArray>, atEpochSeconds: Long): List<ByteArray>? {
        // The issuers reach Go as one run of bytes: each entry must be exactly one
        // DER object, so that an entry cannot carry a second certificate behind the first.
        if (issuerCertificates.isEmpty() || issuerCertificates.any { !it.isOneDerSequence() } || masterList.isEmpty()) return null
        val issuers = ByteArray(issuerCertificates.sumOf { it.size })
        var offset = 0
        for (certificate in issuerCertificates) {
            certificate.copyInto(issuers, offset)
            offset += certificate.size
        }
        return try {
            facadeVerifyMasterList(masterList, issuers, atEpochSeconds)?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }
}

/** True when the bytes are one DER SEQUENCE and nothing else: a definite length that ends where the array ends. */
internal fun ByteArray.isOneDerSequence(): Boolean {
    if (size < 2 || this[0] != 0x30.toByte()) return false
    val first = this[1].toInt() and 0xFF
    if (first < 0x80) return size == 2 + first
    val lengthBytes = first and 0x7F
    if (lengthBytes !in 1..4 || size < 2 + lengthBytes) return false
    var length = 0L
    for (i in 0 until lengthBytes) length = (length shl 8) or (this[2 + i].toLong() and 0xFF)
    return size.toLong() == 2L + lengthBytes + length
}
