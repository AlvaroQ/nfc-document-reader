package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.ui.graphics.ImageBitmap
import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.FaceImage

/** One way to read: an engine on Android, an engine and a polling mode on iOS. */
class ReaderChoice(val id: String, val label: String)

/** What only a platform can do. Everything else is shared. */
interface ReaderPlatform {
    /** The choices offered, the first one is selected at the start. */
    val choices: List<ReaderChoice>

    /** A line under the choices, for what a platform does not offer. */
    val choicesNote: String?

    /** The reader of [choice], created on first use and kept. Called from the main thread. */
    fun reader(choice: ReaderChoice): DocumentReader

    /** DER certificates found in the trust-anchors folder of this application, none when it has none. */
    fun trustAnchors(): List<ByteArray>

    /**
     * Decodes the face image, or null when it cannot be decoded or is too
     * large. Runs off the main thread: the controller calls it from a worker.
     */
    fun decodePhoto(image: FaceImage): ImageBitmap?
}

/** The pixel limit of a decoded face image, the same as the library's photo artifact. */
const val MAX_FACE_IMAGE_PIXELS: Int = 4_000_000
