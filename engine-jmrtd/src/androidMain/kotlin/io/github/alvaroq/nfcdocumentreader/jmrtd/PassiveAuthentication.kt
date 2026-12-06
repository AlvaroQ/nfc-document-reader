package io.github.alvaroq.nfcdocumentreader.jmrtd

import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.icao.LDSSecurityObject
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.Provider
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date

/** The three document-side checks of passive authentication (ICAO 9303 part 11 §5). */
internal class PassiveAuthenticationResult(
    val dataGroupHashes: CheckResult,
    val sodSignature: CheckResult,
    val trustChain: CheckResult,
)

/**
 * Passive authentication over raw file contents. Each check is reported on
 * its own: a check that could not run is "not available" or "failed", never
 * "passed". Revocation lists are not consulted.
 */
internal object PassiveAuthentication {
    private const val SOD_TAG = 0x77

    fun verify(
        sod: ByteArray,
        dataGroups: Map<Int, ByteArray>,
        anchors: TrustAnchors,
        provider: Provider,
        now: Date = Date(),
    ): PassiveAuthenticationResult {
        val noAnchors = anchors is TrustAnchors.None
        val signedData = runCatching { CMSSignedData(unwrap(sod)) }.getOrNull()
            ?: return PassiveAuthenticationResult(
                dataGroupHashes = CheckResult.failed(CheckReason.DATA_UNREADABLE),
                sodSignature = CheckResult.failed(CheckReason.DATA_UNREADABLE),
                trustChain = if (noAnchors) CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS) else CheckResult.failed(CheckReason.DATA_UNREADABLE),
            )
        val signer = signedData.signerInfos.signers.firstOrNull()
        val signerCertificate = signer?.let {
            @Suppress("UNCHECKED_CAST")
            (signedData.certificates.getMatches(it.sid as org.bouncycastle.util.Selector<X509CertificateHolder>)).firstOrNull()
        }

        val sodSignature = when {
            signer == null || signerCertificate == null -> CheckResult.failed(CheckReason.DATA_UNREADABLE)
            runCatching {
                // With the key alone: given the certificate, Bouncy Castle also checks its
                // dates against the signing time, and those belong to the trust chain.
                signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(
                    org.bouncycastle.cert.jcajce.JcaX509CertificateConverter().setProvider(provider).getCertificate(signerCertificate).publicKey,
                ))
            }.getOrDefault(false) -> CheckResult.Passed
            else -> CheckResult.failed(CheckReason.MISMATCH)
        }

        return PassiveAuthenticationResult(
            dataGroupHashes = hashes(signedData, dataGroups, provider),
            sodSignature = sodSignature,
            trustChain = trustChain(signerCertificate, anchors, provider, now),
        )
    }

    private fun hashes(signedData: CMSSignedData, dataGroups: Map<Int, ByteArray>, provider: Provider): CheckResult {
        val signed: Map<Int, ByteArray>
        val digest: MessageDigest
        try {
            val content = signedData.signedContent.content as ByteArray
            val securityObject = LDSSecurityObject.getInstance(ASN1Primitive.fromByteArray(content))
            signed = securityObject.datagroupHash.associate { it.dataGroupNumber to it.dataGroupHashValue.octets }
            digest = MessageDigest.getInstance(securityObject.digestAlgorithmIdentifier.algorithm.id, provider)
        } catch (_: Exception) {
            return CheckResult.failed(CheckReason.DATA_UNREADABLE)
        }
        if (dataGroups.isEmpty()) return CheckResult.notAvailable(CheckReason.DATA_UNREADABLE)
        val allMatch = dataGroups.all { (number, bytes) ->
            signed[number]?.let { MessageDigest.isEqual(it, digest.digest(bytes)) } == true
        }
        return if (allMatch) CheckResult.Passed else CheckResult.failed(CheckReason.MISMATCH)
    }

    private fun trustChain(
        signerCertificate: X509CertificateHolder?,
        anchors: TrustAnchors,
        provider: Provider,
        now: Date,
    ): CheckResult {
        val ders = when (anchors) {
            TrustAnchors.None -> return CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS)
            is TrustAnchors.Certificates -> anchors.derCertificates
        }
        val documentSigner = signerCertificate
            ?.let { runCatching { JcaX509CertificateConverter().setProvider(provider).getCertificate(it) }.getOrNull() }
            ?: return CheckResult.failed(CheckReason.DATA_UNREADABLE)
        val factory = CertificateFactory.getInstance("X.509", provider)
        val issuers = ders
            .mapNotNull { runCatching { factory.generateCertificate(ByteArrayInputStream(it)) as X509Certificate }.getOrNull() }
            .filter { it.subjectX500Principal == documentSigner.issuerX500Principal }
        // The anchors say nothing about this issuer: nothing was checked, so it is
        // neither a pass nor a failure. A name that matches with a key that does not is one.
        if (issuers.isEmpty()) return CheckResult.notAvailable(CheckReason.NO_MATCHING_TRUST_ANCHOR)
        val issuer = issuers.firstOrNull { runCatching { documentSigner.verify(it.publicKey, provider) }.isSuccess }
            ?: return CheckResult.failed(CheckReason.MISMATCH)
        val valid = runCatching {
            documentSigner.checkValidity(now)
            issuer.checkValidity(now)
        }.isSuccess
        return if (valid) CheckResult.Passed else CheckResult.failed(CheckReason.CERTIFICATE_NOT_VALID)
    }

    /** EF.SOD is a CMS ContentInfo inside application tag 23. */
    private fun unwrap(sod: ByteArray): ByteArray {
        require(sod.size > 2 && sod[0].toInt() and 0xFF == SOD_TAG)
        var position = 1
        var length = sod[position++].toInt() and 0xFF
        if (length > 0x80) {
            val count = length and 0x7F
            require(count in 1..4 && position + count <= sod.size)
            length = 0
            repeat(count) { length = (length shl 8) or (sod[position++].toInt() and 0xFF) }
        }
        require(length >= 0 && position + length <= sod.size)
        return sod.copyOfRange(position, position + length)
    }
}
