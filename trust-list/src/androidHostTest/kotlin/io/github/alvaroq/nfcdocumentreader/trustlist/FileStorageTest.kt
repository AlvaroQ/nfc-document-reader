package io.github.alvaroq.nfcdocumentreader.trustlist

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileStorageTest {
    private val directory = File(Files.createTempDirectory("trust-list").toFile(), "not-created-yet")
    private val storage = platformStorage(directory.path)

    @Test
    fun whatIsWrittenIsReadBackAndReplaced() {
        assertNull(storage.read("publisher"))

        assertTrue(storage.write("publisher", StoredList(byteArrayOf(1, 2, 3), 1000)))
        assertTrue(storage.write("publisher", StoredList(byteArrayOf(4, 5), 2000)))

        val stored = storage.read("publisher")
        assertContentEquals(byteArrayOf(4, 5), stored?.bytes)
        assertEquals(2000L, stored?.fetchedAtEpochSeconds)
        assertNull(storage.read("another"))
    }

    @Test
    fun aDeletedListIsGone() {
        storage.write("publisher", StoredList(byteArrayOf(1), 1000))

        storage.delete("publisher")

        assertNull(storage.read("publisher"))
        assertEquals(emptyList(), directory.list().orEmpty().toList())
    }

    @Test
    fun aListWithoutItsDateIsNotRead() {
        storage.write("publisher", StoredList(byteArrayOf(1), 1000))
        File(directory, "publisher.at").delete()

        assertNull(storage.read("publisher"))
    }
}
