@file:OptIn(EngineApi::class)

package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.ReadOptions
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The engine code shared with Android, through the Objective-C binding. No
 * document: the simulated chip is JVM code, so the protocol rules are proven
 * on Android only.
 */
class EngineOnIosTest {
    private class Transport(private val answer: (ByteArray) -> ByteArray) : ChipTransport {
        var commands = 0
        override val supportsExtendedLength = false
        override fun transceive(command: ByteArray): ByteArray {
            commands++
            return answer(command)
        }
    }

    private val key = AccessCredential.MrzKey("L898902C3", "740812", "120415")

    @Test
    fun aDocumentThatAnswersNothingUsefulIsAFailureAndNotACrash() {
        val transport = Transport { byteArrayOf(0x6A, 0x82.toByte()) }
        val shown = mutableListOf<ReadProgress>()

        val outcome = runBlocking {
            GmrtdEngine().read(EngineRequest(transport, key, ReadOptions { }, { shown += it }, { _, _ -> }))
        }

        assertIs<ReadOutcome.Failure>(outcome)
        assertTrue(transport.commands > 0)
        assertEquals(ReadProgress.OPENING, shown.first())
    }

    @Test
    fun aLostDocumentIsReportedToTheCore() {
        val transport = Transport { throw ConnectionLostException() }

        assertFailsWith<ConnectionLostException> {
            runBlocking { GmrtdEngine().read(EngineRequest(transport, key, ReadOptions { }, { }, { _, _ -> })) }
        }
        assertEquals(1, transport.commands)
    }

    @Test
    fun bytesCrossTheBindingUnchanged() {
        val bytes = ByteArray(300) { it.toByte() }

        assertTrue(bytes.contentEquals(bytes.toNSData().toByteArray()))
        assertEquals(0, ByteArray(0).toNSData().toByteArray().size)
    }
}
