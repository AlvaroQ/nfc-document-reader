package io.github.alvaroq.nfcdocumentreader.trustlist

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual fun nowEpochSeconds(): Long = System.currentTimeMillis() / 1000

internal actual fun platformDownload(): Download = Download { url ->
    withContext(Dispatchers.IO) {
        // HttpsURLConnection does not follow a redirect to another protocol, so the answer always comes over https.
        val connection = URL(url).openConnection() as? HttpsURLConnection ?: return@withContext null
        try {
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = true
            if (connection.responseCode != 200) return@withContext null
            connection.inputStream.use { input ->
                val body = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    body.write(buffer, 0, read)
                    if (body.size() > TrustListLoader.MAX_DOWNLOAD_BYTES) return@withContext null
                }
                body.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal actual fun platformStorage(directory: String): ListStorage = FileStorage(File(directory))

internal class FileStorage(private val directory: File) : ListStorage {
    private fun list(name: String) = File(directory, "$name.ml")
    private fun date(name: String) = File(directory, "$name.at")

    override fun read(name: String): StoredList? = runCatching {
        val at = date(name).readText().trim().toLong()
        StoredList(list(name).readBytes(), at)
    }.getOrNull()

    override fun write(name: String, list: StoredList): Boolean = runCatching {
        directory.mkdirs()
        // The date goes last: a list without its date is not read, so a half-written pair is never used.
        date(name).delete()
        val incoming = File(directory, "$name.ml.new")
        incoming.writeBytes(list.bytes)
        check(incoming.renameTo(list(name)) || (list(name).delete() && incoming.renameTo(list(name))))
        date(name).writeText(list.fetchedAtEpochSeconds.toString())
        true
    }.getOrDefault(false)

    override fun delete(name: String) {
        date(name).delete()
        list(name).delete()
    }
}
