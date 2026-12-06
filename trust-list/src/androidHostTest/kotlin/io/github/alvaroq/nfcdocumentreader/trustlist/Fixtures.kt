package io.github.alvaroq.nfcdocumentreader.trustlist

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder

/** Throwaway authorities and master lists, generated for each test run. */
internal object Fixtures {
    const val DAY = 24L * 3600 * 1000
    val MASTER_LIST = ASN1ObjectIdentifier("2.23.136.1.1.2")
    val MASTER_LIST_SIGNING = KeyPurposeId.getInstance(ASN1ObjectIdentifier("2.23.136.1.1.3"))
    private var serial = 1L

    class Authority(val name: String, val keys: KeyPair = keys()) {
        val certificate: X509Certificate = certificate(name, keys, name, keys, authority = true)
    }

    fun keys(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    fun certificate(
        subject: String,
        subjectKeys: KeyPair,
        issuer: String,
        issuerKeys: KeyPair,
        authority: Boolean = false,
        usage: KeyPurposeId? = null,
        notBefore: Date = Date(System.currentTimeMillis() - DAY),
        notAfter: Date = Date(System.currentTimeMillis() + 365 * DAY),
    ): X509Certificate {
        val builder = JcaX509v3CertificateBuilder(
            X500Name("CN=$issuer,C=UT"), BigInteger.valueOf(serial++), notBefore, notAfter,
            X500Name("CN=$subject,C=UT"), subjectKeys.public,
        )
        if (authority) builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        if (usage != null) builder.addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(usage))
        return JcaX509CertificateConverter().getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(issuerKeys.private)),
        )
    }

    /** A master list signer of [authority], with the key usage ICAO requires. */
    class Signer(val certificate: X509Certificate, val keys: KeyPair) {
        constructor(
            authority: Authority,
            usage: KeyPurposeId? = MASTER_LIST_SIGNING,
            notAfter: Date = Date(System.currentTimeMillis() + 365 * DAY),
            keys: KeyPair = keys(),
        ) : this(certificate("Master List Signer", keys, authority.name, authority.keys, usage = usage, notAfter = notAfter), keys)
    }

    fun masterList(
        signer: Signer,
        certificates: List<X509Certificate>,
        contentType: ASN1ObjectIdentifier = MASTER_LIST,
        version: Long = 0,
        secondSigner: Signer? = null,
    ): ByteArray {
        val set = ASN1EncodableVector().apply { certificates.forEach { add(Certificate.getInstance(it.encoded)) } }
        val content = DERSequence(arrayOf(ASN1Integer(version), DERSet(set))).encoded
        val generator = CMSSignedDataGenerator()
        generator.addSignerInfoGenerator(
            JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(signer.keys.private), signer.certificate),
        )
        if (secondSigner != null) {
            generator.addSignerInfoGenerator(
                JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
                    .build(JcaContentSignerBuilder("SHA256withECDSA").build(secondSigner.keys.private), secondSigner.certificate),
            )
        }
        generator.addCertificates(JcaCertStore(listOfNotNull(signer.certificate, secondSigner?.certificate)))
        return generator.generate(CMSProcessableByteArray(contentType, content), true).encoded
    }
}
