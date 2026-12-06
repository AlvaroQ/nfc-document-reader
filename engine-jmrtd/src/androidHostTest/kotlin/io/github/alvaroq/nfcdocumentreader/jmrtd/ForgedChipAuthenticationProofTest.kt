package io.github.alvaroq.nfcdocumentreader.jmrtd

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import io.github.alvaroq.nfcdocumentreader.ChipAuthenticationMethod
import io.github.alvaroq.nfcdocumentreader.ReadOptions
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import io.github.alvaroq.nfcdocumentreader.testchip.ChipBehaviour
import io.github.alvaroq.nfcdocumentreader.testchip.ChipRemovedException
import io.github.alvaroq.nfcdocumentreader.testchip.Curve
import io.github.alvaroq.nfcdocumentreader.testchip.SimulatedChip
import io.github.alvaroq.nfcdocumentreader.testchip.TestDocument
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A copy without the private key answers 9000 to the key agreement of Chip
 * Authentication. Whatever it then answers to the command that proves the
 * new keys, the chip is not authentic.
 */
@OptIn(EngineApi::class)
class ForgedChipAuthenticationProofTest {
    private val key = AccessCredential.MrzKey("L898902C3", "740812", "120415")

    private fun document(tripleDes: Boolean, pace: Boolean) = TestDocument.Builder().apply {
        if (pace) this.pace = Curve.BRAINPOOL_P256R1
        chipAuthentication = Curve.BRAINPOOL_P256R1
        chipAuthenticationTripleDes = tripleDes
    }.build()

    private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Reads [chip]; [forge] gets the last answer of the chip and gives the answer to the first protected SELECT after the key agreement. */
    private fun read(chip: SimulatedChip, forge: ((ByteArray) -> ByteArray)? = null): ReadOutcome {
        var agreed = false
        var forged = false
        var last = ByteArray(0)
        val transport = object : ChipTransport {
            override val supportsExtendedLength: Boolean = true

            override fun transceive(command: ByteArray): ByteArray {
                val protected = command[0].toInt() and 0x0C == 0x0C
                val instruction = command[1].toInt() and 0xFF
                if (forge != null && agreed && !forged && protected && instruction == 0xA4) {
                    forged = true
                    return forge(last)
                }
                val answer = try {
                    chip.transmit(command)
                } catch (e: ChipRemovedException) {
                    throw ConnectionLostException()
                }
                last = answer
                // General Authenticate (AES) or MSE:Set KAT (3DES) inside secure messaging.
                if (protected && (instruction == 0x86 || (instruction == 0x22 && command[3].toInt() and 0xFF == 0xA6))) agreed = true
                return answer
            }
        }
        var outcome: ReadOutcome? = null
        runTest {
            outcome = JmrtdEngine().read(EngineRequest(transport, key, ReadOptions.Default, {}, { _, _ -> }))
        }
        assertTrue(forge == null || forged, "the proof command was never sent")
        return outcome!!
    }

    @Test
    fun noAnswerOfACopyToTheProofCommandPassesTheChip() {
        val forgeries = mapOf<String, (ByteArray) -> ByteArray>(
            "bare 9000" to { hex("9000") },
            "status object without a MAC" to { hex("990290009000") },
            "status object with an all-zero MAC" to { hex("990290008E0800000000000000009000") },
            "a MAC alone" to { hex("8E0811223344556677889000") },
            "data and a made-up MAC" to { hex("870301AABB8E0811223344556677889000") },
            "the previous protected answer again" to { last -> last },
            "bare 6A82" to { hex("6A82") },
            "bare 6700" to { hex("6700") },
            "bare 6988" to { hex("6988") },
            "two zero bytes" to { ByteArray(2) },
        )
        for (tripleDes in listOf(false, true)) for (pace in listOf(true, false)) for ((name, forge) in forgeries) {
            val chip = SimulatedChip(document(tripleDes, pace), ChipBehaviour().apply { cloneChipAuthentication = true })

            val result = assertIs<ReadOutcome.Success>(read(chip, forge), "$name, 3DES $tripleDes, PACE $pace").result

            assertEquals(CheckStatus.FAILED, result.verification.chipAuthenticity.status, "$name, 3DES $tripleDes, PACE $pace")
            assertEquals(ChipAuthenticationMethod.CHIP_AUTHENTICATION, result.verification.chipAuthenticationMethod)
        }
    }

    @Test
    fun aGenuineChipPassesWithEitherCipherAndEitherAccessProtocol() {
        for (tripleDes in listOf(false, true)) for (pace in listOf(true, false)) {
            val result = assertIs<ReadOutcome.Success>(read(SimulatedChip(document(tripleDes, pace)))).result

            assertEquals(CheckStatus.PASSED, result.verification.chipAuthenticity.status, "3DES $tripleDes, PACE $pace")
            assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
        }
    }

    // The document leaving the field at the proof command is a lost connection, not a chip that failed.
    @Test
    fun aDocumentRemovedAtTheProofCommandIsAConnectionLossAndNotAFailedChip() {
        for (tripleDes in listOf(false, true)) {
            val commands = SimulatedChip(document(tripleDes, pace = true)).also { read(it) }.instructions.size
            val chip = SimulatedChip(document(tripleDes, pace = true), ChipBehaviour().apply { removeAfterCommands = commands - 1 })

            assertFailsWith<ConnectionLostException>("3DES $tripleDes") { read(chip) }
        }
    }
}
