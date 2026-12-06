package io.github.alvaroq.nfcdocumentreader.engine

import io.github.alvaroq.nfcdocumentreader.AccessProtocol
import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckResult
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.NfcAvailability
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.VerificationReport

/** A transport that answers every command with `9000`. */
@OptIn(EngineApi::class)
internal class FakeTransport : ChipTransport {
    override val supportsExtendedLength: Boolean = false
    override fun transceive(command: ByteArray): ByteArray = byteArrayOf(0x90.toByte(), 0x00)
}

/** A connector with a document always present, unless told otherwise. */
@OptIn(EngineApi::class)
internal class FakeConnector(
    var availability: NfcAvailability = NfcAvailability.AVAILABLE,
    var onConnect: () -> Unit = {},
) : DocumentConnector {
    var connections = 0

    override fun availability(): NfcAvailability = availability

    override suspend fun connect(
        request: ConnectRequest,
        block: suspend (DocumentConnection) -> ReadOutcome,
    ): ReadOutcome {
        connections++
        onConnect()
        return block(object : DocumentConnection {
            override val transport: ChipTransport = FakeTransport()
        })
    }
}

/** An engine whose behaviour is the lambda it is given. */
@OptIn(EngineApi::class)
internal class FakeEngine(private val behaviour: suspend (EngineRequest) -> ReadOutcome) : ReaderEngine {
    override val name: String = "fake"
    var reads = 0

    override suspend fun read(request: EngineRequest): ReadOutcome {
        reads++
        return behaviour(request)
    }
}

internal fun emptySuccess(): ReadOutcome = ReadOutcome.Success(
    DocumentReadResult(
        mrz = null,
        faceImage = null,
        verification = VerificationReport(
            dataGroupHashes = CheckResult.Passed,
            sodSignature = CheckResult.Passed,
            trustChain = CheckResult.notAvailable(CheckReason.NO_TRUST_ANCHORS),
            chipAuthenticity = CheckResult.notAvailable(CheckReason.NOT_SUPPORTED_BY_DOCUMENT),
        ),
        rawFiles = emptyMap(),
        accessProtocol = AccessProtocol.PACE,
    ),
)
