package io.github.alvaroq.nfcdocumentreader.photo

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gemalto.jp2.JP2Encoder
import io.github.alvaroq.nfcdocumentreader.BiometricEncoding
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.FaceImageFormat
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.runner.RunWith

/** The pictures are generated here: a plain colour, so no real face is stored in the project. */
@RunWith(AndroidJUnit4::class)
class FaceImageBitmapTest {
    private val picture: Bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).apply { eraseColor(COLOUR) }

    @Test
    fun aJpegImageIsDecoded() {
        val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()

        assertPicture(face(bytes, FaceImageFormat.JPEG).decodeBitmap())
    }

    @Test
    fun aJpeg2000FileIsDecoded() {
        val bytes = JP2Encoder(picture).setOutputFormat(JP2Encoder.FORMAT_JP2).encode()

        assertPicture(face(bytes, FaceImageFormat.JPEG2000).decodeBitmap())
    }

    @Test
    fun aBareJpeg2000CodestreamIsDecoded() {
        val bytes = JP2Encoder(picture).setOutputFormat(JP2Encoder.FORMAT_J2K).encode()

        assertPicture(face(bytes, FaceImageFormat.JPEG2000).decodeBitmap())
    }

    @Test
    fun theBytesDecideAndNotTheDeclaredFormat() {
        val bytes = JP2Encoder(picture).setOutputFormat(JP2Encoder.FORMAT_JP2).encode()

        assertPicture(face(bytes, FaceImageFormat.UNKNOWN).decodeBitmap())
    }

    @Test
    fun bytesThatAreNoPictureGiveNothing() {
        val jpegSignatureAndFiller = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(600) { (it * 31).toByte() }
        val truncatedJpeg2000 = JP2Encoder(picture).setOutputFormat(JP2Encoder.FORMAT_JP2).encode().copyOf(40)

        assertNull(face(jpegSignatureAndFiller, FaceImageFormat.JPEG).decodeBitmap())
        assertNull(face(truncatedJpeg2000, FaceImageFormat.JPEG2000).decodeBitmap())
        assertNull(face(ByteArray(0), FaceImageFormat.UNKNOWN).decodeBitmap())
    }

    @Test
    fun aPictureThatDeclaresMorePixelsThanTheLimitIsNotDecoded() {
        val jpeg = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()
        val jpeg2000 = JP2Encoder(picture).setOutputFormat(JP2Encoder.FORMAT_JP2).encode()
        val codestream = JP2Encoder(picture).setOutputFormat(JP2Encoder.FORMAT_J2K).encode()

        for (bytes in listOf(jpeg, jpeg2000, codestream)) {
            assertNull(face(bytes, FaceImageFormat.UNKNOWN).decodeBitmap(maxPixels = WIDTH * HEIGHT - 1))
            assertPicture(face(bytes, FaceImageFormat.UNKNOWN).decodeBitmap(maxPixels = WIDTH * HEIGHT))
        }
    }

    private fun face(bytes: ByteArray, format: FaceImageFormat) = FaceImage(bytes, format, BiometricEncoding.ISO_19794_5)

    private fun assertPicture(bitmap: Bitmap?) {
        val decoded = assertNotNull(bitmap)
        assertEquals(WIDTH, decoded.width)
        assertEquals(HEIGHT, decoded.height)
        val pixel = decoded.getPixel(WIDTH / 2, HEIGHT / 2)
        // Lossy encodings may move a channel by a few steps.
        for (channel in listOf(Color::red, Color::green, Color::blue)) {
            val difference = channel(pixel) - channel(COLOUR)
            assert(difference in -6..6) { "channel differs by $difference" }
        }
    }

    private companion object {
        const val WIDTH = 48
        const val HEIGHT = 64
        val COLOUR = Color.rgb(40, 120, 200)
    }
}
