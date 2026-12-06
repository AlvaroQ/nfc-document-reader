package io.github.alvaroq.nfcdocumentreader.trustlistcli

import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider

/** Why a master list was refused. The message names the rule, never file contents. */
class MasterListException(message: String) : Exception(message)

class MasterListContent(
    /** The certificates of the list, without duplicates. */
    val certificates: List<X509Certificate>,
    val signer: X509Certificate,
    /** False only when the caller asked to skip the issuer check. */
    val signerIssuerVerified: Boolean,
)

/**
 * Reads a CSCA master list (ICAO Doc 9303 part 12): a CMS signed object whose
 * content is a set of CSCA certificates.
 *
 * A list is accepted only when all of this holds:
 * - the signed content is a master list of version 0;
 * - every signature of the object verifies with a certificate carried in it;
 * - that signer certificate has the master list signing key usage and is
 *   inside its validity period;
 * - the signer certificate was issued by one of the given issuers (the CSCA
 *   of the publishing state, obtained through another channel), itself an
 *   authority inside its validity period; the signer is not an authority
 *   and is not one of the given issuers.
 *
 * The last rule is what ties the list to its publisher: without it, anybody
 * can sign a list. It is skipped only on explicit request.
 *
 * The listed certificates themselves are not judged: they are returned as
 * the publisher listed them, expired ones and link certificates included.
 */
object MasterList {
    private const val MASTER_LIST = "2.23.136.1.1.2"
    private const val MASTER_LIST_SIGNING = "2.23.136.1.1.3"
    private val provider = BouncyCastleProvider()

    fun read(
        bytes: ByteArray,
        issuers: List<X509Certificate>,
        at: Date = Date(),
        skipIssuerCheck: Boolean = false,
    ): MasterListContent {
        val signed = try {
            CMSSignedData(bytes)
        } catch (_: Exception) {
            throw MasterListException("the input is not a signed object (CMS)")
        }
        if (signed.signedContentTypeOID != MASTER_LIST) {
            throw MasterListException("wrong content type: the signed content is not a CSCA master list")
        }

        val signers = signed.signerInfos.signers
        if (signers.isEmpty()) throw MasterListException("the list carries no signature")
        val signerCertificates = signers.map { verifiedSigner(signed, it) }
        val signer = signerCertificates.first()

        for (certificate in signerCertificates) {
            if (!valid(certificate, at)) throw MasterListException("validity: the signer certificate is expired or not yet valid")
            if (certificate.extendedKeyUsage?.contains(MASTER_LIST_SIGNING) != true) {
                throw MasterListException("key usage: the signer certificate is not a master list signer")
            }
            if (!skipIssuerCheck) checkIssuer(certificate, issuers, at)
        }

        return MasterListContent(listedCertificates(signed), signer, signerIssuerVerified = !skipIssuerCheck)
    }

    private fun verifiedSigner(signed: CMSSignedData, signer: SignerInformation): X509Certificate {
        @Suppress("UNCHECKED_CAST")
        val holder = (signed.certificates.getMatches(signer.sid as org.bouncycastle.util.Selector<X509CertificateHolder>))
            .firstOrNull() ?: throw MasterListException("signature: the signer certificate is not in the list object")
        // A verifier that does not look at the certificate dates: they are
        // judged apart, against the date the caller gives.
        val certificate = x509(holder.encoded)
        val verified = try {
            signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(certificate.publicKey))
        } catch (_: Exception) {
            false
        }
        if (!verified) throw MasterListException("signature: the list does not match its signature")
        return certificate
    }

    private fun checkIssuer(signer: X509Certificate, issuers: List<X509Certificate>, at: Date) {
        // A signer that vouches for itself proves nothing: the issuer must be
        // another certificate, and a master list signer is never an authority.
        if (signer.basicConstraints >= 0 || issuers.any { it == signer || it.publicKey == signer.publicKey }) {
            throw MasterListException("issuer: the signer certificate is an authority or was given as its own issuer")
        }
        val issuer = issuers.firstOrNull { candidate ->
            candidate.subjectX500Principal == signer.issuerX500Principal &&
                runCatching { signer.verify(candidate.publicKey, provider) }.isSuccess
        } ?: throw MasterListException("issuer: the signer certificate was not issued by a given issuer certificate")
        if (issuer.basicConstraints < 0) throw MasterListException("issuer: the given issuer certificate is not an authority")
        if (!valid(issuer, at)) throw MasterListException("validity: the issuer certificate is expired or not yet valid")
    }

    private fun listedCertificates(signed: CMSSignedData): List<X509Certificate> {
        val certificates = try {
            val content = ASN1Sequence.getInstance(signed.signedContent.content as ByteArray)
            if (content.size() != 2) throw MasterListException("the master list content is malformed")
            if (ASN1Integer.getInstance(content.getObjectAt(0)).value.toInt() != 0) {
                throw MasterListException("version: only master lists of version 0 are known")
            }
            ASN1Set.getInstance(content.getObjectAt(1)).map { x509(it.toASN1Primitive().encoded) }
        } catch (refusal: MasterListException) {
            throw refusal
        } catch (_: Exception) {
            throw MasterListException("the master list content is malformed")
        }
        if (certificates.isEmpty()) throw MasterListException("the master list holds no certificate")
        return certificates.distinct()
    }

    private fun valid(certificate: X509Certificate, at: Date): Boolean =
        runCatching { certificate.checkValidity(at) }.isSuccess

    internal fun x509(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509", provider).generateCertificate(ByteArrayInputStream(der)) as X509Certificate
}
