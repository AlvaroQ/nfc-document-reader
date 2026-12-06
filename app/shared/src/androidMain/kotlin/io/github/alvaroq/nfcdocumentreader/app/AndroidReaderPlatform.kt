package io.github.alvaroq.nfcdocumentreader.app

import android.app.Activity
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.gmrtd.GmrtdDocumentReader
import io.github.alvaroq.nfcdocumentreader.jmrtd.JmrtdDocumentReader
import io.github.alvaroq.nfcdocumentreader.photo.decodeBitmap
import java.io.File

/**
 * Android: both engines, readers bound to [activity] (each owns the NFC reader
 * mode of its activity), the trust anchors in the application's folder on
 * shared storage, and the photo through the photo artifact.
 */
class AndroidReaderPlatform(private val activity: Activity) : ReaderPlatform {
    override val choices: List<ReaderChoice> = listOf(ReaderChoice(GMRTD, "gmrtd"), ReaderChoice(JMRTD, "JMRTD"))
    override val choicesNote: String? = null

    private val readers = mutableMapOf<String, DocumentReader>()

    override fun reader(choice: ReaderChoice): DocumentReader = readers.getOrPut(choice.id) {
        if (choice.id == JMRTD) JmrtdDocumentReader(activity) else GmrtdDocumentReader(activity)
    }

    /**
     * Certificates written by the trust-list-cli tool and copied to this
     * application's `files/trust-anchors` folder on shared storage. Without
     * any, the trust chain check reports "not available".
     */
    override fun trustAnchors(): List<ByteArray> =
        File(activity.getExternalFilesDir(null), "trust-anchors").listFiles { file -> file.extension == "cer" }
            ?.map { it.readBytes() }.orEmpty()

    // The library's own pixel limit applies: an image declaring more is not decoded.
    override fun decodePhoto(image: FaceImage): ImageBitmap? = image.decodeBitmap(MAX_FACE_IMAGE_PIXELS)?.asImageBitmap()

    private companion object {
        const val GMRTD = "gmrtd"
        const val JMRTD = "jmrtd"
    }
}
