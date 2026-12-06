package io.github.alvaroq.nfcdocumentreader.testchip

import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.engines.DESEngine
import org.bouncycastle.crypto.macs.CMac
import org.bouncycastle.crypto.macs.ISO9797Alg3Mac
import org.bouncycastle.crypto.params.KeyParameter
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Secure messaging, chip side (ICAO 9303 part 11 §9.8): 3DES with retail MAC, or AES with CMAC. */
internal class SecureChannel(private val aes: Boolean, private val encKey: ByteArray, private val macKey: ByteArray, ssc: ByteArray) {
    private val block = if (aes) 16 else 8
    private var counter = BigInteger(1, ssc)

    class Plain(val data: ByteArray, val le: Int?)

    private fun counterBytes(): ByteArray {
        val raw = counter.toByteArray()
        val out = ByteArray(block)
        val length = minOf(raw.size, block)
        raw.copyInto(out, block - length, raw.size - length, raw.size)
        return out
    }

    /** The data and expected length of a protected command, or `null` when its checksum is wrong. */
    fun unwrap(command: Command): Plain? {
        counter = counter.add(BigInteger.ONE)
        var encrypted: ByteArray? = null
        var le: Int? = null
        var mac: ByteArray? = null
        val body = command.data
        var position = 0
        var macStart = body.size
        while (position < body.size) {
            val start = position
            val tag = body[position++].toInt() and 0xFF
            if (position >= body.size) return null
            var length = body[position++].toInt() and 0xFF
            if (length > 0x80) {
                val count = length and 0x7F
                if (count > 2 || position + count > body.size) return null
                length = 0
                repeat(count) { length = (length shl 8) or (body[position++].toInt() and 0xFF) }
            }
            if (position + length > body.size) return null
            val value = body.copyOfRange(position, position + length)
            position += length
            when (tag) {
                0x87 -> encrypted = value.copyOfRange(1, value.size)
                0x85 -> encrypted = value
                0x97 -> le = value.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
                    .let { if (it == 0) (if (value.size == 1) 256 else 65536) else it }
                0x8E -> {
                    mac = value
                    macStart = start
                }
                else -> return null
            }
        }
        val header = bytes(command.cla, command.ins, command.p1, command.p2)
        val expected = mac(counterBytes() + pad(header, block) + body.copyOf(macStart))
        if (mac == null || !MessageDigest.isEqual(mac, expected)) return null
        val data = encrypted?.let { unpad(cipher(Cipher.DECRYPT_MODE, it)) ?: return null } ?: ByteArray(0)
        return Plain(data, le)
    }

    fun wrap(data: ByteArray, sw: Int): ByteArray {
        counter = counter.add(BigInteger.ONE)
        val out = ByteArrayOutputStream()
        if (data.isNotEmpty()) out.write(tlv(0x87, bytes(1) + cipher(Cipher.ENCRYPT_MODE, pad(data, block))))
        out.write(tlv(0x99, status(sw)))
        out.write(tlv(0x8E, mac(counterBytes() + out.toByteArray())))
        out.write(status(sw))
        return out.toByteArray()
    }

    private fun cipher(mode: Int, input: ByteArray): ByteArray =
        if (aes) {
            val key = SecretKeySpec(encKey, "AES")
            val iv = Cipher.getInstance("AES/ECB/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, key)
                doFinal(counterBytes())
            }
            Cipher.getInstance("AES/CBC/NoPadding").run {
                init(mode, key, IvParameterSpec(iv))
                doFinal(input)
            }
        } else {
            tripleDes(mode, encKey, input)
        }

    private fun mac(input: ByteArray): ByteArray {
        val padded = pad(input, block)
        return if (aes) cmac(macKey, padded).copyOf(8) else retailMac(macKey, padded)
    }
}

/** Two-key 3DES in CBC mode with a zero IV, no padding. */
internal fun tripleDes(mode: Int, key: ByteArray, input: ByteArray): ByteArray =
    Cipher.getInstance("DESede/CBC/NoPadding").run {
        init(mode, SecretKeySpec(key + key.copyOf(8), "DESede"), IvParameterSpec(ByteArray(8)))
        doFinal(input)
    }

/** ISO/IEC 9797-1 MAC algorithm 3 over data that is already padded. */
internal fun retailMac(key: ByteArray, padded: ByteArray): ByteArray {
    val mac = ISO9797Alg3Mac(DESEngine())
    mac.init(KeyParameter(key))
    mac.update(padded, 0, padded.size)
    return ByteArray(8).also { mac.doFinal(it, 0) }
}

internal fun cmac(key: ByteArray, input: ByteArray): ByteArray {
    val mac = CMac(AESEngine.newInstance())
    mac.init(KeyParameter(key))
    mac.update(input, 0, input.size)
    return ByteArray(16).also { mac.doFinal(it, 0) }
}

/** Key derivation of ICAO 9303 part 11 §9.7.1: 3DES (two keys) or AES-128/192/256. */
internal fun deriveKey(secret: ByteArray, counter: Int, aesKeyBytes: Int? = null): ByteArray {
    val input = secret + bytes(0, 0, 0, counter)
    return when (aesKeyBytes) {
        null, 16 -> MessageDigest.getInstance("SHA-1").digest(input).copyOf(16)
        else -> MessageDigest.getInstance("SHA-256").digest(input).copyOf(aesKeyBytes)
    }
}
