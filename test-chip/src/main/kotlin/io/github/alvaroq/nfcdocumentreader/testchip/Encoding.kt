package io.github.alvaroq.nfcdocumentreader.testchip

import java.io.ByteArrayOutputStream

internal fun tlv(tag: Int, value: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    var started = false
    for (shift in intArrayOf(24, 16, 8, 0)) {
        val byte = (tag ushr shift) and 0xFF
        if (byte != 0 || started || shift == 0) {
            out.write(byte)
            started = true
        }
    }
    out.write(berLength(value.size))
    out.write(value)
    return out.toByteArray()
}

internal fun berLength(length: Int): ByteArray = when {
    length < 0x80 -> byteArrayOf(length.toByte())
    length < 0x100 -> byteArrayOf(0x81.toByte(), length.toByte())
    length < 0x10000 -> byteArrayOf(0x82.toByte(), (length ushr 8).toByte(), length.toByte())
    else -> byteArrayOf(0x83.toByte(), (length ushr 16).toByte(), (length ushr 8).toByte(), length.toByte())
}

internal fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

internal fun ByteArray.xor(other: ByteArray): ByteArray = ByteArray(size) { (this[it].toInt() xor other[it].toInt()).toByte() }

/** ISO/IEC 9797-1 padding method 2: 0x80, then zeros up to a multiple of [block]. */
internal fun pad(data: ByteArray, block: Int): ByteArray {
    val padded = ByteArray((data.size / block + 1) * block)
    data.copyInto(padded)
    padded[data.size] = 0x80.toByte()
    return padded
}

internal fun unpad(data: ByteArray): ByteArray? {
    var end = data.size - 1
    while (end >= 0 && data[end] == 0.toByte()) end--
    if (end < 0 || data[end] != 0x80.toByte()) return null
    return data.copyOf(end)
}

/** A command APDU taken apart (ISO/IEC 7816-4, short and extended length). */
internal class Command(val cla: Int, val ins: Int, val p1: Int, val p2: Int, val data: ByteArray, val le: Int?, val extended: Boolean) {
    companion object {
        fun parse(apdu: ByteArray): Command? {
            if (apdu.size < 4) return null
            fun u(i: Int) = apdu[i].toInt() and 0xFF
            val body = apdu.size - 4
            var data = ByteArray(0)
            var le: Int? = null
            var extended = false
            when {
                body == 0 -> Unit
                body == 1 -> le = if (u(4) == 0) 256 else u(4)
                u(4) == 0 && body >= 3 -> {
                    extended = true
                    val first = (u(5) shl 8) or u(6)
                    if (body == 3) {
                        le = if (first == 0) 65536 else first
                    } else {
                        if (body < 3 + first) return null
                        data = apdu.copyOfRange(7, 7 + first)
                        when (body - 3 - first) {
                            0 -> Unit
                            2 -> le = ((u(7 + first) shl 8) or u(8 + first)).let { if (it == 0) 65536 else it }
                            else -> return null
                        }
                    }
                }
                else -> {
                    val lc = u(4)
                    if (body < 1 + lc) return null
                    data = apdu.copyOfRange(5, 5 + lc)
                    when (body - 1 - lc) {
                        0 -> Unit
                        1 -> le = if (u(5 + lc) == 0) 256 else u(5 + lc)
                        else -> return null
                    }
                }
            }
            return Command(u(0), u(1), u(2), u(3), data, le, extended)
        }
    }
}

internal fun status(sw: Int): ByteArray = byteArrayOf((sw ushr 8).toByte(), sw.toByte())
