package io.github.alvaroq.nfcdocumentreader.engine

import io.github.alvaroq.nfcdocumentreader.BiometricEncoding
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.FaceImageFormat
import io.github.alvaroq.nfcdocumentreader.lds.Tlv
import io.github.alvaroq.nfcdocumentreader.lds.readTlvs
import io.github.alvaroq.nfcdocumentreader.mrz.MrzData
import io.github.alvaroq.nfcdocumentreader.mrz.parseMrz

/*
 * Decoding of the logical data structure (ICAO 9303 part 10) shared by every
 * engine, so all of them give the same result for the same file.
 */

private const val TAG_DG1 = 0x61
private const val TAG_MRZ = 0x5F1F
private const val TAG_DG2 = 0x75
private const val TAG_BIOMETRIC_GROUP = 0x7F61
private const val TAG_BIOMETRIC_TEMPLATE = 0x7F60
private const val TAG_BIOMETRIC_DATA = 0x5F2E
private const val TAG_BIOMETRIC_DATA_CONSTRUCTED = 0x7F2E

/** The MRZ stored in the raw content of DG1, or `null` when it is not a DG1 file. */
@EngineApi
public fun mrzFromDg1(dg1: ByteArray): MrzData? {
    val mrz = readTlvs(dg1).firstOrNull { it.tag == TAG_DG1 }?.child(TAG_MRZ) ?: return null
    return parseMrz(mrz.value().decodeToString())
}

/**
 * The first face image in the raw content of DG2, or `null` when none is
 * found. The image bytes are returned as stored, never decoded.
 */
@EngineApi
public fun faceImageFromDg2(dg2: ByteArray): FaceImage? {
    val group = readTlvs(dg2).firstOrNull { it.tag == TAG_DG2 }?.child(TAG_BIOMETRIC_GROUP) ?: return null
    for (template in group.children().filter { it.tag == TAG_BIOMETRIC_TEMPLATE }) {
        template.child(TAG_BIOMETRIC_DATA)?.let { block -> iso19794Face(block)?.let { return it } }
        template.child(TAG_BIOMETRIC_DATA_CONSTRUCTED)?.let { block -> embeddedImage(block)?.let { return it } }
    }
    return null
}

private const val FACIAL_RECORD_HEADER = 14
private const val FACIAL_INFORMATION = 20
private const val FEATURE_POINT = 8
private const val IMAGE_INFORMATION = 12

/**
 * ISO/IEC 19794-5:2005: record header "FAC\0", then per image a facial
 * information block, its feature points, the image information and the
 * image data.
 */
private fun iso19794Face(block: Tlv): FaceImage? {
    val data = block.value()
    if (data.size < FACIAL_RECORD_HEADER + FACIAL_INFORMATION + IMAGE_INFORMATION) return null
    if (data[0] != 'F'.code.toByte() || data[1] != 'A'.code.toByte() || data[2] != 'C'.code.toByte()) return null
    val blockStart = FACIAL_RECORD_HEADER
    val blockLength = data.uint(blockStart, 4)
    val featurePoints = data.uint(blockStart + 4, 2)
    val imageStart = blockStart + FACIAL_INFORMATION + featurePoints * FEATURE_POINT + IMAGE_INFORMATION
    val imageEnd = blockStart + blockLength
    if (blockLength <= 0 || imageStart >= imageEnd || imageEnd > data.size) return null
    val image = data.copyOfRange(imageStart, imageEnd)
    return FaceImage(image, formatOf(image), BiometricEncoding.ISO_19794_5)
}

/**
 * ISO/IEC 39794-5 keeps the image inside nested objects. Until its structure
 * is decoded field by field, the image is located by its signature: the
 * bytes are still exactly the ones stored.
 */
private fun embeddedImage(block: Tlv): FaceImage? {
    val pending = ArrayDeque(block.children())
    while (pending.isNotEmpty()) {
        val item = pending.removeFirst()
        val value = item.value()
        if (formatOf(value) != FaceImageFormat.UNKNOWN) return FaceImage(value, formatOf(value), BiometricEncoding.ISO_39794_5)
        // Constructed objects have bit 6 set in the first tag byte.
        var first = item.tag
        while (first ushr 8 != 0) first = first ushr 8
        if (first and 0x20 != 0) pending.addAll(item.children())
    }
    return null
}

private val JPEG = intArrayOf(0xFF, 0xD8, 0xFF)
private val JP2 = intArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20)
private val J2K = intArrayOf(0xFF, 0x4F, 0xFF, 0x51)

private fun formatOf(image: ByteArray): FaceImageFormat = when {
    image.startsWith(JPEG) -> FaceImageFormat.JPEG
    image.startsWith(JP2) || image.startsWith(J2K) -> FaceImageFormat.JPEG2000
    else -> FaceImageFormat.UNKNOWN
}

private fun ByteArray.startsWith(prefix: IntArray): Boolean =
    size >= prefix.size && prefix.indices.all { this[it].toInt() and 0xFF == prefix[it] }

private fun ByteArray.uint(offset: Int, length: Int): Int {
    var value = 0
    for (i in offset until offset + length) value = (value shl 8) or (this[i].toInt() and 0xFF)
    return value
}
