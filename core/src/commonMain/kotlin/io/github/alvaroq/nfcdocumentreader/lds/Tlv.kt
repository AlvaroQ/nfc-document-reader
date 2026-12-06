package io.github.alvaroq.nfcdocumentreader.lds

/** One BER-TLV object inside a larger array: [tag], and where its value is. */
internal class Tlv(val tag: Int, private val source: ByteArray, val valueStart: Int, val valueLength: Int) {
    val end: Int get() = valueStart + valueLength
    fun value(): ByteArray = source.copyOfRange(valueStart, end)

    /** The objects inside a constructed value. */
    fun children(): List<Tlv> = readTlvs(source, valueStart, end)
    fun child(tag: Int): Tlv? = children().firstOrNull { it.tag == tag }
}

/**
 * The BER-TLV objects between [from] and [to]. Stops quietly at the first
 * malformed object, so a damaged file gives fewer objects, never a crash.
 */
internal fun readTlvs(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): List<Tlv> {
    val result = mutableListOf<Tlv>()
    var position = from
    while (position < to) {
        // Filler bytes are allowed between objects.
        if (bytes[position] == 0x00.toByte() || bytes[position] == 0xFF.toByte()) {
            position++
            continue
        }
        var tag = bytes[position++].toInt() and 0xFF
        if (tag and 0x1F == 0x1F) {
            do {
                if (position >= to) return result
                val next = bytes[position++].toInt() and 0xFF
                tag = (tag shl 8) or next
            } while (next and 0x80 != 0 && tag ushr 24 == 0)
        }
        if (position >= to) return result
        var length = bytes[position++].toInt() and 0xFF
        if (length == 0x80) return result
        if (length > 0x80) {
            val count = length and 0x7F
            if (count > 4 || position + count > to) return result
            length = 0
            repeat(count) { length = (length shl 8) or (bytes[position++].toInt() and 0xFF) }
        }
        if (length < 0 || length > to - position) return result
        result += Tlv(tag, bytes, position, length)
        position += length
    }
    return result
}
