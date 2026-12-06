package io.github.alvaroq.nfcdocumentreader.trustlist

import io.github.alvaroq.nfcdocumentreader.MasterListVerifier
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipInputStream
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder

/** Why a master list was refused. The message names the rule, never file contents. */
internal class MasterListRefused(message: String) : Exception(message)

/**
 * A [MasterListVerifier] for Android, on the Bouncy Castle classes this
 * artifact brings (the provider of the system is not used).
 *
 * A list is accepted only when all of this holds:
 * - the signed content is a master list of version 0;
 * - every signature of the object verifies with a certificate carried in it;
 * - that signer certificate has the master list signing key usage and is
 *   inside its validity period;
 * - the signer certificate was issued by one of the given issuers, itself an
 *   authority inside its validity period; the signer is not an authority
 *   and is not one of the given issuers.
 *
 * The listed certificates themselves are not judged: they are returned as
 * the publisher listed them, expired ones and link certificates included.
 */
public class BouncyCastleMasterListVerifier : MasterListVerifier {
    override fun verify(masterList: ByteArray, issuerCertificates: List<ByteArray>, atEpochSeconds: Long): List<ByteArray>? =
        try {
            read(masterList, issuerCertificates, atEpochSeconds)
        } catch (_: Exception) {
            null
        }

    internal companion object {
        private const val MASTER_LIST = "2.23.136.1.1.2"
        private const val MASTER_LIST_SIGNING = "2.23.136.1.1.3"
        private const val MAX_LIST = 32 * 1024 * 1024
        private const val MAX_ZIP_ENTRIES = 1000
        private val provider = BouncyCastleProvider()

        fun read(masterList: ByteArray, issuerCertificates: List<ByteArray>, atEpochSeconds: Long): List<ByteArray> {
            val at = Date(atEpochSeconds * 1000)
            val issuers = issuerCertificates.map {
                runCatching { x509(it) }.getOrNull() ?: throw MasterListRefused("issuer: a given issuer is not a certificate")
            }
            val signed = try {
                CMSSignedData(unzipped(masterList))
            } catch (refusal: MasterListRefused) {
                throw refusal
            } catch (_: Exception) {
                throw MasterListRefused("the input is not a signed object (CMS)")
            }
            if (signed.signedContentTypeOID != MASTER_LIST) {
                throw MasterListRefused("wrong content type: the signed content is not a CSCA master list")
            }
            val signers = signed.signerInfos.signers
            if (signers.isEmpty()) throw MasterListRefused("signature: the list carries no signature")
            for (signer in signers) {
                val holder = verifiedSigner(signed, signer)
                val certificate = x509(holder.encoded)
                if (!valid(certificate, at)) throw MasterListRefused("validity: the signer certificate is expired or not yet valid")
                if (certificate.extendedKeyUsage?.contains(MASTER_LIST_SIGNING) != true) {
                    throw MasterListRefused("key usage: the signer certificate is not a master list signer")
                }
                checkIssuer(holder, certificate, issuers, at)
            }
            return listedCertificates(signed)
        }

        private fun verifiedSigner(signed: CMSSignedData, signer: SignerInformation): X509CertificateHolder {
            @Suppress("UNCHECKED_CAST")
            val holder = signed.certificates.getMatches(signer.sid as org.bouncycastle.util.Selector<X509CertificateHolder>)
                .firstOrNull() ?: throw MasterListRefused("signature: the signer certificate is not in the list object")
            // A verifier that does not look at the certificate dates: they are
            // judged apart, against the time the caller gives.
            val verified = try {
                signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(x509(holder.encoded).publicKey))
            } catch (_: Exception) {
                false
            }
            if (!verified) throw MasterListRefused("signature: the list does not match its signature")
            return holder
        }

        private fun checkIssuer(holder: X509CertificateHolder, signer: X509Certificate, issuers: List<X509Certificate>, at: Date) {
            // A signer that vouches for itself proves nothing: the issuer must be
            // another certificate, and a master list signer is never an authority.
            if (signer.basicConstraints >= 0 || issuers.any { it == signer || it.publicKey == signer.publicKey }) {
                throw MasterListRefused("issuer: the signer certificate is an authority or was given as its own issuer")
            }
            // Every given certificate that issued the signer is tried: an authority
            // renewed under the same name and key is given next to its expired one.
            val issued = issuers.filter { candidate ->
                candidate.subjectX500Principal == signer.issuerX500Principal && runCatching {
                    holder.isSignatureValid(JcaContentVerifierProviderBuilder().setProvider(provider).build(candidate.publicKey))
                }.getOrDefault(false)
            }
            if (issued.isEmpty()) throw MasterListRefused("issuer: the signer certificate was not issued by a given issuer certificate")
            val authorities = issued.filter { it.basicConstraints >= 0 }
            if (authorities.isEmpty()) throw MasterListRefused("issuer: the given issuer certificate is not an authority")
            if (authorities.none { valid(it, at) }) throw MasterListRefused("validity: the issuer certificate is expired or not yet valid")
        }

        private fun listedCertificates(signed: CMSSignedData): List<ByteArray> {
            val certificates = try {
                val content = ASN1Sequence.getInstance(signed.signedContent.content as ByteArray)
                if (content.size() != 2) throw MasterListRefused("the master list content is malformed")
                if (ASN1Integer.getInstance(content.getObjectAt(0)).value.signum() != 0) {
                    throw MasterListRefused("version: only master lists of version 0 are known")
                }
                // Each entry must be a certificate; it is handed on in DER.
                ASN1Set.getInstance(content.getObjectAt(1)).map { x509(it.toASN1Primitive().encoded).encoded }
            } catch (refusal: MasterListRefused) {
                throw refusal
            } catch (_: Exception) {
                throw MasterListRefused("the master list content is malformed")
            }
            if (certificates.isEmpty()) throw MasterListRefused("the master list holds no certificate")
            return certificates.distinctBy { it.toList() }
        }

        private fun valid(certificate: X509Certificate, at: Date): Boolean =
            runCatching { certificate.checkValidity(at) }.isSuccess

        private fun x509(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509", provider).generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        /** The single `.ml` entry when [input] is a zip; [input] itself otherwise. */
        private fun unzipped(input: ByteArray): ByteArray {
            if (input.size < 4 || input[0] != 'P'.code.toByte() || input[1] != 'K'.code.toByte()) return input
            var list: ByteArray? = null
            try {
                ZipInputStream(ByteArrayInputStream(input)).use { zip ->
                    var entries = 0
                    var unpacked = 0L
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (++entries > MAX_ZIP_ENTRIES) throw MasterListRefused("the zip holds too many entries")
                        if (entry.isDirectory) continue
                        val isList = entry.name.endsWith(".ml", ignoreCase = true)
                        // Refused at the second list, before it is unpacked.
                        if (isList && list != null) throw MasterListRefused("the zip must hold exactly one .ml file, it holds more")
                        // Every entry is unpacked to move on: all of that work is bounded.
                        val bytes = bounded(zip, MAX_LIST - unpacked, keep = isList)
                        unpacked += bytes.second
                        if (isList) list = bytes.first
                    }
                }
            } catch (refusal: MasterListRefused) {
                throw refusal
            } catch (_: Exception) {
                throw MasterListRefused("the zip cannot be read")
            }
            return list ?: throw MasterListRefused("the zip must hold exactly one .ml file, it holds none")
        }

        private fun bounded(input: InputStream, limit: Long, keep: Boolean): Pair<ByteArray?, Long> {
            val kept = if (keep) ByteArrayOutputStream() else null
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw MasterListRefused("the zip unpacks to too much data")
                kept?.write(buffer, 0, read)
            }
            return kept?.toByteArray() to total
        }
    }
}
