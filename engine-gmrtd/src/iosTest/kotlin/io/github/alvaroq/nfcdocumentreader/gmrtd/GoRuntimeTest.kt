@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeNewReader
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeTransceiverProtocol
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.darwin.NSObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Go runtime of the gmrtd binding and the Kotlin/Native runtime live in
 * one process: Kotlin calls Go, and Go calls back into a Kotlin object for
 * every command. No document is involved.
 */
class GoRuntimeTest {
    private class Answering(private val response: ByteArray) : NSObject(), GmrtdFacadeTransceiverProtocol {
        var commands = 0

        override fun transceive(apdu: NSData?): NSData? {
            commands++
            return response.usePinned { NSData.create(bytes = it.addressOf(0), length = response.size.toULong()) }
        }
    }

    @Test
    fun goCallsBackIntoKotlinForEveryCommand() {
        val fileNotFound = Answering(byteArrayOf(0x6A, 0x82.toByte()))

        val result = assertNotNull(assertNotNull(GmrtdFacadeNewReader(fileNotFound, null)).readMrz("L898902C3", "740812", "120415"))

        assertTrue(fileNotFound.commands > 0)
        assertNotEquals(FAILURE_NONE, result.failure())
        assertEquals(0x6A82L, result.lastStatusWord())
    }

    @Test
    fun aDocumentThatIsGoneIsReportedAsALostConnection() {
        val gone = Answering(byteArrayOf(0))

        val result = assertNotNull(assertNotNull(GmrtdFacadeNewReader(gone, null)).readMrz("L898902C3", "740812", "120415"))

        assertEquals(1, gone.commands)
        assertEquals(FAILURE_CONNECTION_LOST, result.failure())
    }

    private companion object {
        const val FAILURE_NONE = 0L
        const val FAILURE_CONNECTION_LOST = 4L
    }
}
