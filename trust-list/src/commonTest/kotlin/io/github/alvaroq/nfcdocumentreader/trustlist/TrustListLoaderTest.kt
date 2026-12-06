package io.github.alvaroq.nfcdocumentreader.trustlist

import io.github.alvaroq.nfcdocumentreader.MasterListVerifier
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.test.runTest

class TrustListLoaderTest {
    private val issuer = byteArrayOf(9, 9)
    private val source = MasterListSource("publisher", "https://lists.example/master.ml", listOf(issuer))
    private val goodList = byteArrayOf(1, 2, 3)
    private val newerList = byteArrayOf(1, 2, 3, 4)
    private val forgedList = byteArrayOf(6, 6, 6)

    /** A list is "signed" when it starts with 1; it holds one certificate per byte. */
    private val verifier = object : MasterListVerifier {
        var issuersSeen: List<ByteArray> = emptyList()
        var timeSeen = 0L
        override fun verify(masterList: ByteArray, issuerCertificates: List<ByteArray>, atEpochSeconds: Long): List<ByteArray>? {
            issuersSeen = issuerCertificates
            timeSeen = atEpochSeconds
            return if (masterList.firstOrNull() == 1.toByte()) masterList.map { byteArrayOf(it) } else null
        }
    }

    private class FakeDownload(var answer: ByteArray?) : Download {
        val urls = mutableListOf<String>()
        override suspend fun get(url: String): ByteArray? {
            urls += url
            return answer
        }
    }

    private class FakeStorage(var stored: StoredList? = null, var writable: Boolean = true) : ListStorage {
        override fun read(name: String): StoredList? = stored
        override fun write(name: String, list: StoredList): Boolean {
            if (writable) stored = list
            return writable
        }
        override fun delete(name: String) {
            stored = null
        }
    }

    private var now = 1_000_000L

    private fun loader(download: Download, storage: ListStorage) =
        TrustListLoader(source, verifier, download, storage, refreshAfter = 7.days, clock = { now })

    @Test
    fun aVerifiedDownloadYieldsTheAnchorsAndIsKept() = runTest {
        val download = FakeDownload(goodList)
        val storage = FakeStorage()

        val result = loader(download, storage).load()

        val available = assertIs<TrustListResult.Available>(result)
        assertEquals(3, available.trustAnchors.derCertificates.size)
        assertTrue(available.refreshed)
        assertNull(available.refreshFailure)
        assertEquals(now, available.fetchedAtEpochSeconds)
        assertEquals(listOf("https://lists.example/master.ml"), download.urls)
        assertContentEquals(goodList, storage.stored?.bytes)
        assertEquals(now, storage.stored?.fetchedAtEpochSeconds)
        assertContentEquals(issuer, verifier.issuersSeen.single())
        assertEquals(now, verifier.timeSeen)
    }

    @Test
    fun aFreshKeptListIsUsedWithoutDownloading() = runTest {
        val download = FakeDownload(newerList)
        val storage = FakeStorage(StoredList(goodList, now - 6.days.inWholeSeconds))

        val available = assertIs<TrustListResult.Available>(loader(download, storage).load())

        assertEquals(3, available.trustAnchors.derCertificates.size)
        assertFalse(available.refreshed)
        assertNull(available.refreshFailure)
        assertEquals(now - 6.days.inWholeSeconds, available.fetchedAtEpochSeconds)
        assertTrue(download.urls.isEmpty())
    }

    @Test
    fun anOldKeptListIsReplacedByANewDownload() = runTest {
        val storage = FakeStorage(StoredList(goodList, now - 8.days.inWholeSeconds))

        val available = assertIs<TrustListResult.Available>(loader(FakeDownload(newerList), storage).load())

        assertEquals(4, available.trustAnchors.derCertificates.size)
        assertTrue(available.refreshed)
        assertContentEquals(newerList, storage.stored?.bytes)
    }

    @Test
    fun aFailedDownloadWithNothingKeptGivesNoAnchors() = runTest {
        val result = loader(FakeDownload(null), FakeStorage()).load()

        assertEquals(TrustListFailure.DOWNLOAD_FAILED, assertIs<TrustListResult.Unavailable>(result).reason)
        assertEquals(TrustAnchors.None, result.trustAnchorsOrNone())
    }

    @Test
    fun aDownloadThatDoesNotVerifyGivesNoAnchorsAndIsNotKept() = runTest {
        val storage = FakeStorage()

        val result = loader(FakeDownload(forgedList), storage).load()

        assertEquals(TrustListFailure.NOT_VERIFIED, assertIs<TrustListResult.Unavailable>(result).reason)
        assertEquals(TrustAnchors.None, result.trustAnchorsOrNone())
        assertNull(storage.stored)
    }

    @Test
    fun anOldKeptListStillServesWhenTheDownloadFails() = runTest {
        val storage = FakeStorage(StoredList(goodList, now - 30.days.inWholeSeconds))

        val available = assertIs<TrustListResult.Available>(loader(FakeDownload(null), storage).load())

        assertEquals(3, available.trustAnchors.derCertificates.size)
        assertFalse(available.refreshed)
        assertEquals(TrustListFailure.DOWNLOAD_FAILED, available.refreshFailure)
        assertEquals(now - 30.days.inWholeSeconds, available.fetchedAtEpochSeconds)
    }

    @Test
    fun anOldKeptListStillServesWhenTheNewOneDoesNotVerifyAndIsNotReplaced() = runTest {
        val storage = FakeStorage(StoredList(goodList, now - 30.days.inWholeSeconds))

        val available = assertIs<TrustListResult.Available>(loader(FakeDownload(forgedList), storage).load())

        assertEquals(3, available.trustAnchors.derCertificates.size)
        assertEquals(TrustListFailure.NOT_VERIFIED, available.refreshFailure)
        assertContentEquals(goodList, storage.stored?.bytes)
    }

    // What is kept is verified on every load: a changed file never becomes an anchor.
    @Test
    fun aKeptListThatNoLongerVerifiesIsDroppedAndDownloadedAgain() = runTest {
        val download = FakeDownload(goodList)
        val storage = FakeStorage(StoredList(forgedList, now - 1.days.inWholeSeconds))

        val available = assertIs<TrustListResult.Available>(loader(download, storage).load())

        assertTrue(available.refreshed)
        assertEquals(1, download.urls.size)
        assertContentEquals(goodList, storage.stored?.bytes)
    }

    @Test
    fun aKeptListThatNoLongerVerifiesAndNoDownloadGivesNoAnchors() = runTest {
        val storage = FakeStorage(StoredList(forgedList, now - 1.days.inWholeSeconds))

        val result = loader(FakeDownload(null), storage).load()

        assertEquals(TrustListFailure.DOWNLOAD_FAILED, assertIs<TrustListResult.Unavailable>(result).reason)
        assertNull(storage.stored)
    }

    @Test
    fun aListThatCannotBeKeptStillYieldsItsAnchors() = runTest {
        val available = assertIs<TrustListResult.Available>(loader(FakeDownload(goodList), FakeStorage(writable = false)).load())

        assertTrue(available.refreshed)
        assertEquals(TrustListFailure.STORAGE_FAILED, available.refreshFailure)
    }

    @Test
    fun aKeptListDatedInTheFutureIsNotTrustedAsFresh() = runTest {
        val download = FakeDownload(goodList)
        val storage = FakeStorage(StoredList(goodList, now + 400.days.inWholeSeconds))

        assertTrue(assertIs<TrustListResult.Available>(loader(download, storage).load()).refreshed)
        assertEquals(1, download.urls.size)
    }

    @Test
    fun aSourceMustBeHttpsWithIssuersAndAPlainName() {
        assertFailsWith<IllegalArgumentException> { MasterListSource("publisher", "http://lists.example/master.ml", listOf(issuer)) }
        assertFailsWith<IllegalArgumentException> { MasterListSource("publisher", "https://lists.example/master.ml", emptyList()) }
        assertFailsWith<IllegalArgumentException> { MasterListSource("../publisher", "https://lists.example/master.ml", listOf(issuer)) }
        assertFailsWith<IllegalArgumentException> { MasterListSource("", "https://lists.example/master.ml", listOf(issuer)) }
    }

    @Test
    fun aVerifierThatThrowsGivesNoAnchors() = runTest {
        val throwing = MasterListVerifier { _, _, _ -> throw IllegalStateException("broken") }
        val storage = FakeStorage()

        val result = TrustListLoader(source, throwing, FakeDownload(goodList), storage, 7.days) { now }.load()

        assertEquals(TrustListFailure.NOT_VERIFIED, assertIs<TrustListResult.Unavailable>(result).reason)
        assertEquals(TrustAnchors.None, result.trustAnchorsOrNone())
        assertNull(storage.stored)
    }

    @Test
    fun aStorageThatThrowsNeverBreaksALoad() = runTest {
        val broken = object : ListStorage {
            override fun read(name: String): StoredList? = throw IllegalStateException("read")
            override fun write(name: String, list: StoredList): Boolean = throw IllegalStateException("write")
            override fun delete(name: String) = throw IllegalStateException("delete")
        }
        val available = assertIs<TrustListResult.Available>(loader(FakeDownload(goodList), broken).load())
        assertEquals(TrustListFailure.STORAGE_FAILED, available.refreshFailure)

        // A kept list that no longer verifies, in a storage that cannot delete it.
        val undeletable = object : ListStorage {
            override fun read(name: String): StoredList? = StoredList(forgedList, now)
            override fun write(name: String, list: StoredList): Boolean = false
            override fun delete(name: String) = throw IllegalStateException("delete")
        }
        val unavailable = assertIs<TrustListResult.Unavailable>(loader(FakeDownload(null), undeletable).load())
        assertEquals(TrustListFailure.DOWNLOAD_FAILED, unavailable.reason)
    }

    @Test
    fun aKeptDateFarInThePastIsNotFresh() = runTest {
        val download = FakeDownload(newerList)
        val storage = FakeStorage(StoredList(goodList, Long.MIN_VALUE))

        val available = assertIs<TrustListResult.Available>(loader(download, storage).load())

        assertTrue(available.refreshed)
        assertEquals(1, download.urls.size)
        assertEquals(4, available.trustAnchors.derCertificates.size)
    }
}
