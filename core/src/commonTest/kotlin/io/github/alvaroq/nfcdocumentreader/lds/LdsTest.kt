package io.github.alvaroq.nfcdocumentreader.lds

import io.github.alvaroq.nfcdocumentreader.BiometricEncoding
import io.github.alvaroq.nfcdocumentreader.FaceImageFormat
import io.github.alvaroq.nfcdocumentreader.engine.DocumentArrivals
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.faceImageFromDg2
import io.github.alvaroq.nfcdocumentreader.engine.mrzFromDg1
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

internal fun tlv(tag: Int, value: ByteArray): ByteArray {
    val tagBytes = generateSequence(tag) { it ushr 8 }.takeWhile { it != 0 }.map { it.toByte() }.toList().reversed()
    val length = when {
        value.size < 0x80 -> listOf(value.size.toByte())
        value.size < 0x100 -> listOf(0x81.toByte(), value.size.toByte())
        else -> listOf(0x82.toByte(), (value.size ushr 8).toByte(), value.size.toByte())
    }
    return (tagBytes + length).toByteArray() + value
}

private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

/** A synthetic ISO/IEC 19794-5 record around [image], with [featurePoints] feature points. */
private fun facialRecord(image: ByteArray, featurePoints: Int = 0): ByteArray {
    val blockLength = 20 + featurePoints * 8 + 12 + image.size
    val header = "FAC".encodeToByteArray() + bytes(0) + "010".encodeToByteArray() + bytes(0) +
        bytes(0, 0, 0, 14 + blockLength) + bytes(0, 1)
    val information = bytes(0, 0, blockLength ushr 8, blockLength, 0, featurePoints) + ByteArray(14)
    return header + information + ByteArray(featurePoints * 8) + ByteArray(12) + image
}

private fun dg2(biometricData: ByteArray): ByteArray =
    tlv(0x75, tlv(0x7F61, tlv(0x02, bytes(1)) + tlv(0x7F60, tlv(0xA1, tlv(0x87, bytes(1, 1))) + biometricData)))

private val JPEG = bytes(0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3)
private val JP2 = bytes(0, 0, 0, 0x0C, 0x6A, 0x50, 0x20, 0x20, 9, 9)

@OptIn(EngineApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LdsTest {
    @Test
    fun tlv_reader_handles_long_tags_and_lengths() {
        val value = ByteArray(300) { it.toByte() }
        val objects = readTlvs(tlv(0x5F1F, bytes(1, 2)) + bytes(0x00) + tlv(0x7F61, value))
        assertEquals(listOf(0x5F1F, 0x7F61), objects.map { it.tag })
        assertContentEquals(bytes(1, 2), objects[0].value())
        assertContentEquals(value, objects[1].value())
    }

    @Test
    fun tlv_reader_stops_at_malformed_data_without_failing() {
        assertEquals(emptyList(), readTlvs(bytes(0x61, 0x05, 1, 2)))
        assertEquals(emptyList(), readTlvs(bytes(0x61, 0x85, 1, 1, 1, 1, 1)))
        assertEquals(emptyList(), readTlvs(bytes(0x5F)))
        assertEquals(1, readTlvs(bytes(0x61, 0x01, 7, 0x62, 0x7F)).size)
    }

    @Test
    fun dg1_gives_the_mrz() {
        val zone = "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<L898902C36UTO7408122F1204159ZE184226B<<<<<10"
        val mrz = assertNotNull(mrzFromDg1(tlv(0x61, tlv(0x5F1F, zone.encodeToByteArray()))))
        assertEquals("L898902C3", mrz.documentNumber)
        assertNull(mrzFromDg1(tlv(0x75, tlv(0x5F1F, zone.encodeToByteArray()))))
        assertNull(mrzFromDg1(ByteArray(0)))
    }

    @Test
    fun dg2_gives_the_first_face_image_as_stored() {
        val jpeg = assertNotNull(faceImageFromDg2(dg2(tlv(0x5F2E, facialRecord(JPEG)))))
        assertContentEquals(JPEG, jpeg.bytes)
        assertEquals(FaceImageFormat.JPEG, jpeg.format)
        assertEquals(BiometricEncoding.ISO_19794_5, jpeg.encoding)

        val jp2 = assertNotNull(faceImageFromDg2(dg2(tlv(0x5F2E, facialRecord(JP2, featurePoints = 3)))))
        assertContentEquals(JP2, jp2.bytes)
        assertEquals(FaceImageFormat.JPEG2000, jp2.format)
    }

    @Test
    fun dg2_in_the_newer_container_is_found_by_the_image_signature() {
        // ISO/IEC 39794-5: face image data block -> representations -> one
        // representation -> image representation -> base -> 2D block -> image.
        val representation = tlv(0x80, bytes(0)) + tlv(0xA1, tlv(0xA0, tlv(0xA0, tlv(0x80, JPEG) + tlv(0xA1, tlv(0xA0, tlv(0x80, bytes(1)))))))
        val block = tlv(0xA0, tlv(0x80, bytes(3)) + tlv(0x81, bytes(0x07, 0xE3))) + tlv(0xA1, tlv(0x30, representation))
        val face = assertNotNull(faceImageFromDg2(dg2(tlv(0x7F2E, tlv(0xA1, tlv(0x65, block))))))
        assertContentEquals(JPEG, face.bytes)
        assertEquals(BiometricEncoding.ISO_39794_5, face.encoding)
    }

    @Test
    fun dg2_without_a_usable_image_gives_none() {
        assertNull(faceImageFromDg2(ByteArray(0)))
        assertNull(faceImageFromDg2(dg2(tlv(0x5F2E, bytes(1, 2, 3)))))
        assertNull(faceImageFromDg2(dg2(tlv(0x5F2E, facialRecord(JPEG).dropLast(2).toByteArray()))))
        assertNull(faceImageFromDg2(tlv(0x61, bytes(1))))
    }

    @Test
    fun arrivals_reuse_a_document_still_present_or_wait_for_the_next() = runTest {
        val arrivals = DocumentArrivals<String>()
        arrivals.offer("first")
        assertEquals("first", arrivals.next { true })

        val waiting = async { arrivals.next { false } }
        runCurrent()
        assertFalse(waiting.isCompleted)
        arrivals.offer("second")
        assertEquals("second", waiting.await())

        arrivals.clear()
        val afterClear = async { arrivals.next { true } }
        runCurrent()
        assertFalse(afterClear.isCompleted)
        arrivals.offer("third")
        assertEquals("third", afterClear.await())
    }
}
