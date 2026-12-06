package io.github.alvaroq.nfcdocumentreader.trustlist

import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithURL
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.memcpy

internal actual fun nowEpochSeconds(): Long = NSDate().timeIntervalSince1970.toLong()

internal actual fun platformDownload(): Download = Download { url ->
    val address = NSURL.URLWithString(url) ?: return@Download null
    suspendCancellableCoroutine { continuation ->
        val configuration = NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
            timeoutIntervalForRequest = 30.0
            timeoutIntervalForResource = 120.0
        }
        val session = NSURLSession.sessionWithConfiguration(configuration)
        val task = session.dataTaskWithURL(address) { data, response, error ->
            val http = response as? NSHTTPURLResponse
            // After redirects the answer must still come over https.
            val accepted = error == null && data != null && http != null && http.statusCode.toInt() == 200 &&
                http.URL?.scheme == "https" && data.length.toLong() <= TrustListLoader.MAX_DOWNLOAD_BYTES
            session.finishTasksAndInvalidate()
            continuation.resume(if (accepted) data?.toByteArray() else null)
        }
        continuation.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}

internal actual fun platformStorage(directory: String): ListStorage = FileStorage(directory)

@OptIn(ExperimentalForeignApi::class)
internal class FileStorage(private val directory: String) : ListStorage {
    private fun list(name: String) = "$directory/$name.ml"
    private fun date(name: String) = "$directory/$name.at"

    override fun read(name: String): StoredList? {
        val at = NSString.stringWithContentsOfFile(date(name), NSUTF8StringEncoding, null)?.trim()?.toLongOrNull()
            ?: return null
        val data = NSData.dataWithContentsOfFile(list(name)) ?: return null
        return StoredList(data.toByteArray(), at)
    }

    override fun write(name: String, list: StoredList): Boolean {
        val files = NSFileManager.defaultManager
        files.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
        // The date goes last: a list without its date is not read, so a half-written pair is never used.
        files.removeItemAtPath(date(name), null)
        if (!list.bytes.toNSData().writeToFile(list(name), atomically = true)) return false
        @Suppress("CAST_NEVER_SUCCEEDS")
        return (list.fetchedAtEpochSeconds.toString() as NSString).writeToFile(date(name), atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    override fun delete(name: String) {
        NSFileManager.defaultManager.removeItemAtPath(date(name), null)
        NSFileManager.defaultManager.removeItemAtPath(list(name), null)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    return ByteArray(size).also { target -> target.usePinned { memcpy(it.addressOf(0), this.bytes, length) } }
}

@OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
