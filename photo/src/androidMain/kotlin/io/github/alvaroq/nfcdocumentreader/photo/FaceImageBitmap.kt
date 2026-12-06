package io.github.alvaroq.nfcdocumentreader.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gemalto.jp2.JP2Decoder
import io.github.alvaroq.nfcdocumentreader.FaceImage

/**
 * The most pixels (width times height) [decodeBitmap] decodes unless told
 * otherwise: about 16 MB as a bitmap, several times a face image of a
 * travel document.
 */
public const val DEFAULT_MAX_FACE_IMAGE_PIXELS: Int = 4_000_000

/**
 * Decodes the face image of a document into a [Bitmap], or returns `null`
 * when the bytes are not a picture this artifact can decode, or when the
 * picture declares more than [maxPixels] pixels.
 *
 * JPEG is decoded by the platform and JPEG 2000 (both the JP2 file format
 * and a bare codestream) by OpenJPEG. The image is personal data: nothing is
 * logged or written, and a failure reports no detail of the content.
 *
 * The bytes come from the chip and a native decoder reads them. Decode only
 * the image of a read whose `dataGroupHashes` check passed, and call this
 * off the main thread. The size the picture declares is read first, and a
 * picture above [maxPixels] is not decoded: a few bytes can declare a
 * picture that needs gigabytes of memory.
 */
@JvmOverloads
public fun FaceImage.decodeBitmap(maxPixels: Int = DEFAULT_MAX_FACE_IMAGE_PIXELS): Bitmap? =
    try {
        // The bytes decide, not the declared format: a chip can label its image wrongly.
        if (JP2Decoder.isJPEG2000(bytes)) {
            val header = JP2Decoder(bytes).readHeader()
            if (header != null && withinPixelLimit(header.width, header.height, maxPixels)) JP2Decoder(bytes).decode() else null
        } else {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
            if (withinPixelLimit(size.outWidth, size.outHeight, maxPixels)) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: LinkageError) {
        // The native decoder is missing for this ABI.
        null
    }

/** Whether a picture of this declared size may be decoded. A size that is not positive is no picture. */
internal fun withinPixelLimit(width: Int, height: Int, maxPixels: Int): Boolean =
    width > 0 && height > 0 && width.toLong() * height.toLong() <= maxPixels.toLong()
