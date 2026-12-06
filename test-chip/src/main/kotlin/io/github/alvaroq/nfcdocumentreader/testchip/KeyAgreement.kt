package io.github.alvaroq.nfcdocumentreader.testchip

import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.jce.ECNamedCurveTable
import org.bouncycastle.jce.spec.ECNamedCurveParameterSpec
import org.bouncycastle.math.ec.ECPoint
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The curves the simulated chip offers, with their ICAO 9303 part 11 standardized parameter identifiers. */
public enum class Curve(internal val curveName: String, internal val parameterId: Int) {
    SECP256R1("secp256r1", 12),
    BRAINPOOL_P256R1("brainpoolP256r1", 13),
    ;

    internal val spec: ECNamedCurveParameterSpec get() = ECNamedCurveTable.getParameterSpec(curveName)
}

internal const val PACE_ECDH_GM_AES_128 = "0.4.0.127.0.7.2.2.4.2.2"
internal const val CA_ECDH_3DES = "0.4.0.127.0.7.2.2.3.2.1"
internal const val CA_ECDH_AES_128 = "0.4.0.127.0.7.2.2.3.2.2"
internal const val PK_ECDH = "0.4.0.127.0.7.2.2.1.2"

internal fun oidContent(oid: String): ByteArray = ASN1ObjectIdentifier(oid).encoded.let { it.copyOfRange(2, it.size) }

internal fun randomScalar(order: BigInteger, random: SecureRandom): BigInteger {
    while (true) {
        val candidate = BigInteger(order.bitLength(), random)
        if (candidate.signum() > 0 && candidate < order) return candidate
    }
}

internal fun ECPoint.x(): ByteArray {
    val size = (curve.fieldSize + 7) / 8
    val raw = normalize().affineXCoord.toBigInteger().toByteArray()
    val out = ByteArray(size)
    val length = minOf(raw.size, size)
    raw.copyInto(out, size - length, raw.size - length, raw.size)
    return out
}

/** The children of a constructed data object, by tag (single-byte tags, lengths up to two bytes). */
internal fun children(data: ByteArray): Map<Int, ByteArray>? {
    val out = LinkedHashMap<Int, ByteArray>()
    var position = 0
    while (position < data.size) {
        val tag = data[position++].toInt() and 0xFF
        if (position >= data.size) return null
        var length = data[position++].toInt() and 0xFF
        if (length > 0x80) {
            val count = length and 0x7F
            if (count > 2 || position + count > data.size) return null
            length = 0
            repeat(count) { length = (length shl 8) or (data[position++].toInt() and 0xFF) }
        }
        if (position + length > data.size) return null
        out[tag] = data.copyOfRange(position, position + length)
        position += length
    }
    return out
}

/**
 * PACE with generic mapping over ECDH and AES-128, chip side (ICAO 9303
 * part 11 §4.4). One instance is one run of the protocol.
 */
internal class PaceRun(private val curve: Curve, password: ByteArray, private val random: SecureRandom) {
    private val spec = curve.spec
    private val nonce = ByteArray(16).also { random.nextBytes(it) }
    private val passwordKey = deriveKey(password, 3)
    private var step = 0
    private var mappingKey: BigInteger? = null
    private var generator: ECPoint? = null
    private var chipKey: BigInteger? = null
    private var readerPoint: ECPoint? = null
    private var secret: ByteArray? = null

    /** The secure channel, once the reader's token was accepted. */
    var channel: SecureChannel? = null
        private set

    /** The answer to one GENERAL AUTHENTICATE, or `null` for a status word of failure. */
    fun next(data: ByteArray): Pair<ByteArray, Int> {
        val objects = children(data)?.get(0x7C)?.let(::children) ?: return FAILED
        return try {
            when (step++) {
                0 -> {
                    val encrypted = Cipher.getInstance("AES/CBC/NoPadding").run {
                        init(Cipher.ENCRYPT_MODE, SecretKeySpec(passwordKey, "AES"), IvParameterSpec(ByteArray(16)))
                        doFinal(nonce)
                    }
                    tlv(0x7C, tlv(0x80, encrypted)) to 0x9000
                }
                1 -> {
                    val reader = spec.curve.decodePoint(objects[0x81] ?: return FAILED)
                    val key = randomScalar(spec.n, random)
                    mappingKey = key
                    val shared = reader.multiply(key)
                    generator = spec.g.multiply(BigInteger(1, nonce)).add(shared).normalize()
                    tlv(0x7C, tlv(0x82, spec.g.multiply(key).getEncoded(false))) to 0x9000
                }
                2 -> {
                    val reader = spec.curve.decodePoint(objects[0x83] ?: return FAILED)
                    val key = randomScalar(spec.n, random)
                    chipKey = key
                    readerPoint = reader
                    secret = reader.multiply(key).x()
                    tlv(0x7C, tlv(0x84, generator!!.multiply(key).getEncoded(false))) to 0x9000
                }
                3 -> {
                    val macKey = deriveKey(secret!!, 2)
                    val chipPoint = generator!!.multiply(chipKey!!).getEncoded(false)
                    val expected = token(macKey, chipPoint)
                    // A wrong password shows here: both sides derived different keys.
                    if (!MessageDigest.isEqual(expected, objects[0x85] ?: return FAILED)) return ByteArray(0) to WRONG_PASSWORD
                    channel = SecureChannel(aes = true, encKey = deriveKey(secret!!, 1), macKey = macKey, ssc = ByteArray(16))
                    tlv(0x7C, tlv(0x86, token(macKey, readerPoint!!.getEncoded(false)))) to 0x9000
                }
                else -> FAILED
            }
        } catch (e: RuntimeException) {
            FAILED
        }
    }

    private fun token(macKey: ByteArray, publicPoint: ByteArray): ByteArray =
        cmac(macKey, tlv(0x7F49, tlv(0x06, oidContent(PACE_ECDH_GM_AES_128)) + tlv(0x86, publicPoint))).copyOf(8)

    companion object {
        const val WRONG_PASSWORD = -1
        val FAILED = ByteArray(0) to 0x6A80
    }
}
