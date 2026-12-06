package io.github.alvaroq.nfcdocumentreader.testchip

import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.engines.RSAEngine
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.signers.ISO9796d2Signer
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPrivateKey
import javax.crypto.Cipher

/** Thrown by [SimulatedChip.transmit] when the document "left the field" ([ChipBehaviour.removeAfterCommands]). */
public class ChipRemovedException : RuntimeException("The simulated document was removed")

/** How the simulated chip deviates from a well-behaved one. */
public class ChipBehaviour {
    /** Status word answered to a wrong key in BAC (chips use 6300 or 6982). */
    public var wrongKeyStatus: Int = 0x6300

    /** Status word answered to a wrong password at the end of PACE. */
    public var wrongPasswordStatus: Int = 0x6300

    /** The document leaves the field after this many commands. */
    public var removeAfterCommands: Int? = null

    /** Extended-length commands are answered with 6700 (wrong length), outside secure messaging. */
    public var refuseExtendedLength: Boolean = false

    /** PACE is announced but its first command is answered with this status word: a failure that says nothing about the key. */
    public var paceSetupStatus: Int? = null

    /** The Active Authentication answer is a signature that does not verify, as a cloned chip without the key would give. */
    public var wrongActiveAuthenticationSignature: Boolean = false

    /**
     * Files (see [FileId]) the chip answers "file not found" (6A82) for, although the document has them: a copy
     * that leaves out a file its EF.SOD lists.
     */
    public var hiddenFiles: Set<Int> = emptySet()

    /**
     * The key agreement of Chip Authentication is answered 9000 and the session keys stay as they were: a copy
     * that has the files of a genuine document and not its private key.
     */
    public var cloneChipAuthentication: Boolean = false
}

/**
 * The chip side of an ICAO 9303 document, command by command, with real
 * cryptography and fresh randomness on every run.
 */
public class SimulatedChip(private val document: TestDocument, private val behaviour: ChipBehaviour = ChipBehaviour()) {
    private val random = SecureRandom()
    private var channel: SecureChannel? = null
    private var selected: ByteArray? = null
    private var selectedId: Int? = null
    private var challenge: ByteArray? = null
    private var pace: PaceRun? = null
    private var chipAuthenticationSet = false
    private var nextChannel: SecureChannel? = null
    private val seen = mutableListOf<Int>()
    private val asked = mutableListOf<Int>()

    /** The instruction byte of every command received, in order. */
    public val instructions: List<Int> get() = seen.toList()

    /** The identifier (see [FileId]) of every file a SELECT named, in order, whether or not the chip gave it. */
    public val selectedFiles: List<Int> get() = asked.toList()

    /** How many commands carried more than 256 bytes of expected answer and were served. */
    public var extendedReads: Int = 0
        private set

    public fun transmit(apdu: ByteArray): ByteArray {
        behaviour.removeAfterCommands?.let { if (seen.size >= it) throw ChipRemovedException() }
        val command = Command.parse(apdu) ?: return status(0x6700)
        seen += command.ins
        val protected = command.cla and 0x0C == 0x0C
        val secure = channel
        if (!protected) {
            // An unprotected command ends the secure session.
            channel = null
            val (data, sw) = handle(command.ins, command.p1, command.p2, command.data, command.le, command.extended, secured = false)
            return data + status(sw)
        }
        if (secure == null) return status(0x6982)
        // A chip without extended length refuses the command as it arrives,
        // before secure messaging: the answer is bare and the counter does not move.
        if (command.extended && behaviour.refuseExtendedLength) return status(0x6700)
        val plain = secure.unwrap(command)
        if (plain == null) {
            channel = null
            return status(0x6988)
        }
        val extended = command.extended && (plain.le ?: 0) > 256
        val (data, sw) = handle(command.ins, command.p1, command.p2, plain.data, plain.le, extended, secured = true)
        val answer = secure.wrap(data, sw)
        // New keys apply from the command after the one that agreed them.
        nextChannel?.let { channel = it }
        nextChannel = null
        return answer
    }

    private fun handle(ins: Int, p1: Int, p2: Int, data: ByteArray, le: Int?, extended: Boolean, secured: Boolean): Pair<ByteArray, Int> =
        when (ins) {
            0xA4 -> select(p1, data, secured)
            0xB0 -> readBinary(p1, p2, le, extended, secured)
            0x84 -> ByteArray(8).also { random.nextBytes(it); challenge = it } to 0x9000
            0x82 -> externalAuthenticate(data)
            0x88 -> internalAuthenticate(data, secured)
            0x22 -> manageSecurityEnvironment(p1, p2, data, secured)
            0x86 -> generalAuthenticate(data, secured)
            else -> NOTHING to 0x6D00
        }

    private fun select(p1: Int, data: ByteArray, secured: Boolean): Pair<ByteArray, Int> {
        if (p1 == 0x04) return NOTHING to if (data.contentEquals(APPLICATION)) 0x9000 else 0x6A82
        if (data.size != 2) return NOTHING to 0x6A82
        return selectFile(((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF), secured)
    }

    private fun selectFile(fileId: Int, secured: Boolean): Pair<ByteArray, Int> {
        asked += fileId
        if (fileId in behaviour.hiddenFiles) return NOTHING to 0x6A82
        val file = document.file(fileId) ?: return NOTHING to 0x6A82
        if (fileId != FileId.CARD_ACCESS && !secured) return NOTHING to 0x6982
        selected = file
        selectedId = fileId
        return NOTHING to 0x9000
    }

    private fun readBinary(p1: Int, p2: Int, le: Int?, extended: Boolean, secured: Boolean): Pair<ByteArray, Int> {
        val offset: Int
        if (p1 and 0x80 != 0) {
            // Short file identifier: the low five bits, in the application's file range.
            val (_, sw) = selectFile(0x0100 or (p1 and 0x1F), secured)
            if (sw != 0x9000) return NOTHING to sw
            offset = p2
        } else {
            offset = (p1 shl 8) or p2
        }
        val file = selected ?: return NOTHING to 0x6986
        if (!secured && selectedId != FileId.CARD_ACCESS) return NOTHING to 0x6982
        val wanted = le ?: 256
        if (wanted > 256) {
            if (!extended || behaviour.refuseExtendedLength) return NOTHING to 0x6700
            extendedReads++
        }
        if (offset >= file.size) return NOTHING to 0x6B00
        return file.copyOfRange(offset, minOf(file.size, offset + wanted)) to 0x9000
    }

    private fun manageSecurityEnvironment(p1: Int, p2: Int, data: ByteArray, secured: Boolean): Pair<ByteArray, Int> {
        val objects = children(data) ?: return NOTHING to 0x6A80
        if (p1 == 0xC1 && p2 == 0xA4) {
            val curve = document.pace ?: return NOTHING to 0x6A88
            behaviour.paceSetupStatus?.let { return NOTHING to it }
            if (!(objects[0x80] ?: NOTHING).contentEquals(oidContent(PACE_ECDH_GM_AES_128))) return NOTHING to 0x6A80
            val password = when (objects[0x83]?.singleOrNull()?.toInt()) {
                1 -> MessageDigest.getInstance("SHA-1").digest(mrzInformation().toByteArray(Charsets.US_ASCII))
                2 -> document.cardAccessNumber.toByteArray(Charsets.US_ASCII)
                else -> return NOTHING to 0x6A88
            }
            pace = PaceRun(curve, password, random)
            return NOTHING to 0x9000
        }
        if (p1 == 0x41 && secured && document.chipAuthenticationKey != null && document.chipAuthenticationTripleDes) {
            if (p2 != 0xA6) return NOTHING to 0x6A88
            return agreeOnChipAuthenticationKeys(objects[0x91], aes = false)
        }
        if (p1 == 0x41 && p2 == 0xA4 && secured && document.chipAuthenticationKey != null) {
            if (!(objects[0x80] ?: NOTHING).contentEquals(oidContent(CA_ECDH_AES_128))) return NOTHING to 0x6A80
            chipAuthenticationSet = true
            return NOTHING to 0x9000
        }
        return NOTHING to 0x6A86
    }

    private fun generalAuthenticate(data: ByteArray, secured: Boolean): Pair<ByteArray, Int> {
        if (secured) return chipAuthentication(data)
        val run = pace ?: return NOTHING to 0x6985
        val (answer, sw) = run.next(data)
        if (sw != 0x9000) pace = null
        if (sw == PaceRun.WRONG_PASSWORD) return NOTHING to behaviour.wrongPasswordStatus
        run.channel?.let {
            channel = it
            pace = null
        }
        return answer to sw
    }

    /** Chip Authentication version 1 with ECDH and AES-128 (ICAO 9303 part 11 §6.2). */
    private fun chipAuthentication(data: ByteArray): Pair<ByteArray, Int> {
        if (!chipAuthenticationSet) return NOTHING to 0x6985
        chipAuthenticationSet = false
        val (_, sw) = agreeOnChipAuthenticationKeys(children(data)?.get(0x7C)?.let(::children)?.get(0x80), aes = true)
        return (if (sw == 0x9000) tlv(0x7C, NOTHING) else NOTHING) to sw
    }

    /** The new keys take over after this answer; with 3DES the reader's key comes in MSE:Set KAT. */
    private fun agreeOnChipAuthenticationKeys(readerPoint: ByteArray?, aes: Boolean): Pair<ByteArray, Int> {
        val key = document.chipAuthenticationKey
        val curve = document.chipAuthenticationCurve
        if (key == null || curve == null) return NOTHING to 0x6985
        if (behaviour.cloneChipAuthentication) return NOTHING to 0x9000
        val secret = try {
            curve.spec.curve.decodePoint(readerPoint ?: return NOTHING to 0x6A80).multiply(key).x()
        } catch (e: RuntimeException) {
            return NOTHING to 0x6A80
        }
        nextChannel = SecureChannel(aes, encKey = deriveKey(secret, 1), macKey = deriveKey(secret, 2), ssc = ByteArray(if (aes) 16 else 8))
        return NOTHING to 0x9000
    }

    /** Basic Access Control, chip side (ICAO 9303 part 11 §4.3). */
    private fun externalAuthenticate(data: ByteArray): Pair<ByteArray, Int> {
        val chipNonce = challenge ?: return NOTHING to 0x6985
        challenge = null
        if (data.size != 40) return NOTHING to 0x6700
        val seed = MessageDigest.getInstance("SHA-1").digest(mrzInformation().toByteArray(Charsets.US_ASCII)).copyOf(16)
        val encKey = deriveKey(seed, 1)
        val macKey = deriveKey(seed, 2)
        val encrypted = data.copyOf(32)
        if (!MessageDigest.isEqual(retailMac(macKey, pad(encrypted, 8)), data.copyOfRange(32, 40))) {
            return NOTHING to behaviour.wrongKeyStatus
        }
        val plain = tripleDes(Cipher.DECRYPT_MODE, encKey, encrypted)
        val readerNonce = plain.copyOfRange(0, 8)
        if (!plain.copyOfRange(8, 16).contentEquals(chipNonce)) return NOTHING to behaviour.wrongKeyStatus
        val readerKey = plain.copyOfRange(16, 32)
        val chipKey = ByteArray(16).also { random.nextBytes(it) }
        val answer = tripleDes(Cipher.ENCRYPT_MODE, encKey, chipNonce + readerNonce + chipKey)
        val sessionSeed = readerKey.xor(chipKey)
        channel = SecureChannel(
            aes = false,
            encKey = deriveKey(sessionSeed, 1),
            macKey = deriveKey(sessionSeed, 2),
            ssc = chipNonce.copyOfRange(4, 8) + readerNonce.copyOfRange(4, 8),
        )
        // The answer itself travels unprotected: the session starts with the next command.
        return answer + retailMac(macKey, pad(answer, 8)) to 0x9000
    }

    /** Active Authentication with RSA: ISO/IEC 9796-2 scheme 1 over a chip nonce and the challenge. */
    private fun internalAuthenticate(data: ByteArray, secured: Boolean): Pair<ByteArray, Int> {
        if (!secured) return NOTHING to 0x6982
        val key = document.activeAuthenticationKey as? RSAPrivateKey ?: return NOTHING to 0x6D00
        if (data.size != 8) return NOTHING to 0x6700
        val signer = ISO9796d2Signer(RSAEngine(), SHA1Digest(), true)
        signer.init(true, RSAKeyParameters(true, key.modulus, key.privateExponent))
        // The nonce fills the recoverable part, so the challenge is not carried in the signature.
        val nonce = ByteArray((key.modulus.bitLength() + 7) / 8 - 20 - 2).also { random.nextBytes(it) }
        signer.update(nonce, 0, nonce.size)
        signer.update(data, 0, data.size)
        val signature = signer.generateSignature()
        if (behaviour.wrongActiveAuthenticationSignature) signature[signature.size / 2] = (signature[signature.size / 2].toInt() xor 1).toByte()
        return signature to 0x9000
    }

    private fun mrzInformation(): String {
        val number = document.documentNumber.padEnd(9, '<')
        return number + checkDigit(number) + document.dateOfBirth + checkDigit(document.dateOfBirth) +
            document.dateOfExpiry + checkDigit(document.dateOfExpiry)
    }

    private companion object {
        val NOTHING = ByteArray(0)
        val APPLICATION = bytes(0xA0, 0x00, 0x00, 0x02, 0x47, 0x10, 0x01)

        fun checkDigit(field: String): Char {
            val weights = intArrayOf(7, 3, 1)
            val sum = field.withIndex().sumOf { (index, c) ->
                val value = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'A'..'Z' -> c - 'A' + 10
                    else -> 0
                }
                value * weights[index % 3]
            }
            return '0' + sum % 10
        }
    }
}
