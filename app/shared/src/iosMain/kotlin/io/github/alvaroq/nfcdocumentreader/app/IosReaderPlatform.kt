@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.gmrtd.GmrtdDocumentReader
import io.github.alvaroq.nfcdocumentreader.ios.IosPolling
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.posix.memcpy

/**
 * iOS: one engine, gmrtd, and the system NFC sheet. What the person chooses is
 * the polling mode. The trust anchors are the `.cer` files of the
 * `trust-anchors` folder of the application's documents, which Finder and the
 * Files application can reach.
 */
class IosReaderPlatform : ReaderPlatform {
    override val choices: List<ReaderChoice> = listOf(
        ReaderChoice(ISO14443, "ISO 14443 polling"),
        ReaderChoice(PACE, "PACE polling"),
    )
    override val choicesNote: String = "iOS has one engine, gmrtd. PACE polling is for identity cards that answer no other polling."

    private val readers = mutableMapOf<String, DocumentReader>()

    override fun reader(choice: ReaderChoice): DocumentReader = readers.getOrPut(choice.id) {
        GmrtdDocumentReader(if (choice.id == PACE) IosPolling.PACE else IosPolling.ISO14443)
    }

    override fun trustAnchors(): List<ByteArray> {
        val documents = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
            ?: return emptyList()
        val folder = "$documents/trust-anchors"
        val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(folder, error = null) ?: return emptyList()
        return names.filterIsInstance<String>()
            .filter { it.endsWith(".cer") }
            .mapNotNull { NSData.dataWithContentsOfFile("$folder/$it")?.toByteArray() }
    }

    // The system decoder reads JPEG and JPEG 2000. The declared size is read first
    // (the image is decoded lazily), and an image over the pixel limit is not decoded.
    override fun decodePhoto(image: FaceImage): ImageBitmap? {
        val picture = UIImage.imageWithData(image.bytes.toNSData()) ?: return null
        val (width, height) = picture.size.useContents { width to height }
        val scale = picture.scale
        val pixels = width * scale * height * scale
        if (width <= 0.0 || height <= 0.0 || pixels > MAX_FACE_IMAGE_PIXELS) return null
        // Compose draws from encoded bytes it knows: PNG carries the decoded picture across.
        val png = UIImagePNGRepresentation(picture)?.toByteArray() ?: return null
        return Image.makeFromEncoded(png).toComposeImageBitmap()
    }

    private companion object {
        const val ISO14443 = "iso14443"
        const val PACE = "pace"
    }
}

private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

private fun NSData.toByteArray(): ByteArray {
    val bytes = ByteArray(length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}
