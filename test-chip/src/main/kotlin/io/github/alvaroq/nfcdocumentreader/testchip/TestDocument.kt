package io.github.alvaroq.nfcdocumentreader.testchip

import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.icao.DataGroupHash
import org.bouncycastle.asn1.icao.ICAOObjectIdentifiers
import org.bouncycastle.asn1.icao.LDSSecurityObject
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date

/** The elementary files of the simulated document, by file identifier. */
public object FileId {
    public const val CARD_ACCESS: Int = 0x011C
    public const val COM: Int = 0x011E
    public const val SOD: Int = 0x011D
    public const val DG1: Int = 0x0101
    public const val DG2: Int = 0x0102
    public const val DG14: Int = 0x010E
    public const val DG15: Int = 0x010F
}

/**
 * A synthetic document: the ICAO 9303 specimen holder by default, files
 * built here and signed by a throwaway authority made at run time. Nothing
 * comes from a real document.
 */
public class TestDocument internal constructor(
    public val documentNumber: String,
    public val dateOfBirth: String,
    public val dateOfExpiry: String,
    /** The six-digit card access number, usable with PACE. */
    public val cardAccessNumber: String,
    files: Map<Int, ByteArray>,
    /** The certificate of the throwaway authority that signed the document: the trust anchor to supply. */
    public val authorityCertificate: ByteArray,
    internal val activeAuthenticationKey: PrivateKey?,
    internal val pace: Curve?,
    internal val chipAuthenticationCurve: Curve?,
    internal val chipAuthenticationKey: BigInteger?,
    internal val chipAuthenticationTripleDes: Boolean,
) {
    private val content = files.toMutableMap()

    public fun file(fileId: Int): ByteArray? = content[fileId]?.copyOf()

    /** Replaces a file after signing, as a tampered document would have. */
    public fun replaceFile(fileId: Int, bytes: ByteArray) {
        content[fileId] = bytes.copyOf()
    }

    public class Builder {
        /** ICAO 9303 part 4 specimen, both lines of a TD3 zone. */
        public var mrz: String =
            "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<" + "L898902C36UTO7408122F1204159ZE184226B<<<<<10"
        public var documentNumber: String = "L898902C3"
        public var dateOfBirth: String = "740812"
        public var dateOfExpiry: String = "120415"
        public var cardAccessNumber: String = "123456"

        /** Not a decodable picture: a JPEG signature followed by filler. */
        public var faceImage: ByteArray = bytes(0xFF, 0xD8, 0xFF, 0xE0) + ByteArray(600) { (it * 31).toByte() }

        /**
         * Stores the face as an ISO/IEC 39794-5 block (tag 7F2E) with its
         * mandatory fields only, instead of the ISO/IEC 19794-5 record.
         */
        public var faceInNewerContainer: Boolean = false

        /** Adds DG15 with an RSA key the chip answers Active Authentication with. */
        public var activeAuthentication: Boolean = false

        /** Adds EF.CardAccess announcing PACE (generic mapping, ECDH, AES-128) on this curve. */
        public var pace: Curve? = null

        /** Adds DG14 with a key the chip answers Chip Authentication (ECDH, AES-128) with. */
        public var chipAuthentication: Curve? = null

        /**
         * Makes [chipAuthentication] announce 3DES instead of AES-128. Such a
         * chip takes the key of the reader in MSE:Set KAT and refuses
         * MSE:Set AT with status word 6A88, as a real passport was seen to do.
         */
        public var chipAuthenticationTripleDes: Boolean = false

        /** The document signer certificate stopped being valid half a year ago. */
        public var signerCertificateExpired: Boolean = false

        /** The security object is signed with a key that is not the one in the signer certificate. */
        public var signedWithAnotherKey: Boolean = false

        public fun build(): TestDocument {
            val provider = BouncyCastleProvider()
            val now = System.currentTimeMillis()
            val files = LinkedHashMap<Int, ByteArray>()
            files[FileId.DG1] = tlv(0x61, tlv(0x5F1F, mrz.toByteArray(Charsets.US_ASCII)))
            files[FileId.DG2] = dg2(faceImage, faceInNewerContainer)

            var activeKey: PrivateKey? = null
            if (activeAuthentication) {
                val keys = KeyPairGenerator.getInstance("RSA", provider).apply { initialize(1024) }.generateKeyPair()
                files[FileId.DG15] = tlv(0x6F, keys.public.encoded)
                activeKey = keys.private
            }

            var chipKey: BigInteger? = null
            chipAuthentication?.let { curve ->
                val spec = curve.spec
                val key = randomScalar(spec.n, java.security.SecureRandom())
                chipKey = key
                val x9 = org.bouncycastle.asn1.x9.X9ECParameters(spec.curve, org.bouncycastle.asn1.x9.X9ECPoint(spec.g, false), spec.n, spec.h)
                val publicKey = org.bouncycastle.asn1.x509.SubjectPublicKeyInfo(
                    AlgorithmIdentifier(org.bouncycastle.asn1.x9.X9ObjectIdentifiers.id_ecPublicKey, x9),
                    spec.g.multiply(key).getEncoded(false),
                )
                val infos = org.bouncycastle.asn1.DERSet(
                    arrayOf(
                        org.bouncycastle.asn1.DERSequence(arrayOf(ASN1ObjectIdentifier(PK_ECDH), publicKey)),
                        org.bouncycastle.asn1.DERSequence(arrayOf(ASN1ObjectIdentifier(if (chipAuthenticationTripleDes) CA_ECDH_3DES else CA_ECDH_AES_128), org.bouncycastle.asn1.ASN1Integer(1))),
                    ),
                )
                files[FileId.DG14] = tlv(0x6E, infos.encoded)
            }

            val tags = files.keys.map { DATA_GROUP_TAGS.getValue(it) }
            files[FileId.COM] = tlv(
                0x60,
                tlv(0x5F01, "0107".toByteArray()) + tlv(0x5F36, "040000".toByteArray()) +
                    tlv(0x5C, ByteArray(tags.size) { tags[it].toByte() }),
            )

            fun ecKeys(): KeyPair =
                KeyPairGenerator.getInstance("EC", provider).apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

            fun certificate(
                subject: String,
                subjectKeys: KeyPair,
                issuer: String,
                issuerKeys: KeyPair,
                authority: Boolean,
                notAfter: Long = now + YEAR,
            ): X509Certificate {
                val builder = JcaX509v3CertificateBuilder(
                    X500Name(issuer), BigInteger.valueOf(now + subject.hashCode()), Date(now - YEAR), Date(notAfter),
                    X500Name(subject), subjectKeys.public,
                )
                builder.addExtension(Extension.basicConstraints, true, BasicConstraints(authority))
                val identifiers = org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils()
                builder.addExtension(Extension.subjectKeyIdentifier, false, identifiers.createSubjectKeyIdentifier(subjectKeys.public))
                builder.addExtension(Extension.authorityKeyIdentifier, false, identifiers.createAuthorityKeyIdentifier(issuerKeys.public))
                val usage = if (authority) KeyUsage.keyCertSign or KeyUsage.cRLSign else KeyUsage.digitalSignature
                builder.addExtension(Extension.keyUsage, true, KeyUsage(usage))
                val signer = JcaContentSignerBuilder("SHA256withECDSA").setProvider(provider).build(issuerKeys.private)
                return JcaX509CertificateConverter().setProvider(provider).getCertificate(builder.build(signer))
            }

            val authorityKeys = ecKeys()
            val authority = certificate(AUTHORITY, authorityKeys, AUTHORITY, authorityKeys, authority = true)
            val signerKeys = ecKeys()
            val signer = certificate(
                "CN=Test Document Signer,O=Simulated,C=UT", signerKeys, AUTHORITY, authorityKeys, authority = false,
                notAfter = if (signerCertificateExpired) now - YEAR / 2 else now + YEAR,
            )
            val signingKey = if (signedWithAnotherKey) ecKeys().private else signerKeys.private

            val digest = MessageDigest.getInstance("SHA-256")
            val hashes = files.filterKeys { it != FileId.COM && it != FileId.CARD_ACCESS }
                .map { (fileId, bytes) -> DataGroupHash(fileId and 0x1F, org.bouncycastle.asn1.DEROctetString(digest.digest(bytes))) }
                .sortedBy { it.dataGroupNumber }
            val securityObject = LDSSecurityObject(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256), hashes.toTypedArray())
            val generator = CMSSignedDataGenerator()
            generator.addSignerInfoGenerator(
                JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().setProvider(provider).build())
                    .build(JcaContentSignerBuilder("SHA256withECDSA").setProvider(provider).build(signingKey), signer),
            )
            generator.addCertificates(JcaCertStore(listOf(signer)))
            val signed = generator.generate(
                CMSProcessableByteArray(ASN1ObjectIdentifier(ICAOObjectIdentifiers.id_icao_ldsSecurityObject.id), securityObject.encoded),
                true,
            )
            files[FileId.SOD] = tlv(0x77, signed.toASN1Structure().getEncoded("DER"))

            pace?.let { curve ->
                val info = org.bouncycastle.asn1.DERSequence(
                    arrayOf(
                        ASN1ObjectIdentifier(PACE_ECDH_GM_AES_128),
                        org.bouncycastle.asn1.ASN1Integer(2),
                        org.bouncycastle.asn1.ASN1Integer(curve.parameterId.toLong()),
                    ),
                )
                files[FileId.CARD_ACCESS] = org.bouncycastle.asn1.DERSet(info).encoded
            }

            return TestDocument(
                documentNumber, dateOfBirth, dateOfExpiry, cardAccessNumber, files, authority.encoded, activeKey,
                pace, chipAuthentication, chipKey, chipAuthenticationTripleDes,
            )
        }
    }

    private companion object {
        const val YEAR = 365L * 24 * 60 * 60 * 1000
        const val AUTHORITY = "CN=Test Country Signing Authority,O=Simulated,C=UT"
        val DATA_GROUP_TAGS = mapOf(FileId.DG1 to 0x61, FileId.DG2 to 0x75, FileId.DG14 to 0x6E, FileId.DG15 to 0x6F)

        /** DG2 with one ISO/IEC 19794-5 facial record around [image], or with the newer container. */
        fun dg2(image: ByteArray, newerContainer: Boolean = false): ByteArray {
            if (newerContainer) {
                val header = tlv(0xA1, tlv(0x80, bytes(1, 1)) + tlv(0x81, bytes(2)) + tlv(0x87, bytes(1, 1)) + tlv(0x88, bytes(0, 8)))
                // FaceImageDataBlock: version (generation 3, year 2019), then one
                // representation: its id, and base -> 2D block -> image and format.
                val information = tlv(0xA1, tlv(0xA0, tlv(0x80, bytes(1))))
                val representation = tlv(0x80, bytes(0)) + tlv(0xA1, tlv(0xA0, tlv(0xA0, tlv(0x80, image) + information)))
                val block = tlv(0xA0, tlv(0x80, bytes(3)) + tlv(0x81, bytes(0x07, 0xE3))) + tlv(0xA1, tlv(0x30, representation))
                val data = tlv(0x7F2E, tlv(0xA1, tlv(0x65, block)))
                return tlv(0x75, tlv(0x7F61, tlv(0x02, bytes(1)) + tlv(0x7F60, header + data)))
            }
            val blockLength = 20 + 12 + image.size
            val recordLength = 14 + blockLength
            val record = "FAC".toByteArray() + bytes(0) + "010".toByteArray() + bytes(0) +
                bytes(recordLength ushr 24, recordLength ushr 16, recordLength ushr 8, recordLength, 0, 1) +
                bytes(blockLength ushr 24, blockLength ushr 16, blockLength ushr 8, blockLength, 0, 0) + ByteArray(14) +
                ByteArray(12) + image
            val header = tlv(0xA1, tlv(0x80, bytes(1, 1)) + tlv(0x81, bytes(2)) + tlv(0x87, bytes(1, 1)) + tlv(0x88, bytes(0, 8)))
            return tlv(0x75, tlv(0x7F61, tlv(0x02, bytes(1)) + tlv(0x7F60, header + tlv(0x5F2E, record))))
        }
    }
}
