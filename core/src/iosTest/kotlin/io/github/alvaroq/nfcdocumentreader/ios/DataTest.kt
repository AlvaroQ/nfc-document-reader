package io.github.alvaroq.nfcdocumentreader.ios

import io.github.alvaroq.nfcdocumentreader.BiometricEncoding
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.FaceImageFormat
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DataTest {
    private val bytes = ByteArray(300) { it.toByte() }

    @Test
    fun theImageBytesReachSwiftUnchanged() {
        val data = FaceImage(bytes, FaceImageFormat.JPEG, BiometricEncoding.ISO_19794_5).data()

        assertTrue(bytes.contentEquals(data.toByteArray()))
    }

    @Test
    fun trustAnchorsAreBuiltFromData() {
        val anchors = trustAnchorsOf(listOf(bytes.toNSData(), ByteArray(0).toNSData()))

        assertIs<TrustAnchors.Certificates>(anchors)
        assertEquals(2, anchors.derCertificates.size)
        assertTrue(bytes.contentEquals(anchors.derCertificates[0]))
        assertEquals(0, anchors.derCertificates[1].size)
    }
}
