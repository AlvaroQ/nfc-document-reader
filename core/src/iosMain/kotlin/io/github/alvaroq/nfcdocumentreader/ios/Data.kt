@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.alvaroq.nfcdocumentreader.ios

import io.github.alvaroq.nfcdocumentreader.DocumentFile
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/*
 * Swift sees a Kotlin ByteArray as an opaque object. These give it `Data`
 * where an application needs bytes. Each call copies; nothing is kept.
 */

/** The image bytes as stored in the document, for `UIImage(data:)` or an image decoder. */
public fun FaceImage.data(): NSData = bytes.toNSData()

/** The bytes of [file] as read from the document, or null when it was not read. */
public fun DocumentReadResult.rawFileData(file: DocumentFile): NSData? = rawFiles[file]?.toNSData()

/** Trust anchors from DER certificates, one `Data` each. */
public fun trustAnchorsOf(derCertificates: List<NSData>): TrustAnchors =
    TrustAnchors.Certificates(derCertificates.map { it.toByteArray() })

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toByteArray(): ByteArray {
    val bytes = ByteArray(length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}
