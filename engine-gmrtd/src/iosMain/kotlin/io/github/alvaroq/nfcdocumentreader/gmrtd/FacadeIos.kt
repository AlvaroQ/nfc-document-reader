@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeListenerProtocol
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeNewReader
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeReader
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeResult
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeTransceiverProtocol
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.GmrtdFacadeVerifyMasterList
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSData
import platform.Foundation.create
import platform.darwin.NSObject
import platform.posix.memcpy

internal actual fun newFacadeReader(transceive: (ByteArray) -> ByteArray, phase: (Long, Long) -> Unit): FacadeReader =
    IosReader(checkNotNull(GmrtdFacadeNewReader(IosTransceiver(transceive), IosListener(phase))))

internal actual fun facadeVerifyMasterList(masterList: ByteArray, issuers: ByteArray, atEpochSeconds: Long): List<ByteArray>? {
    val list = GmrtdFacadeVerifyMasterList(masterList.toNSData(), issuers.toNSData(), atEpochSeconds) ?: return null
    // A certificate the binding does not hand over makes the whole list unusable: never a partial list.
    return (0 until list.count()).map { list.certificate(it)?.toByteArray() ?: return null }
}

internal actual val readDispatcher: CoroutineDispatcher get() = Dispatchers.IO

private class IosTransceiver(private val onCommand: (ByteArray) -> ByteArray) : NSObject(), GmrtdFacadeTransceiverProtocol {
    override fun transceive(apdu: NSData?): NSData? = onCommand(apdu?.toByteArray() ?: ByteArray(0)).toNSData()
}

private class IosListener(private val onPhase: (Long, Long) -> Unit) : NSObject(), GmrtdFacadeListenerProtocol {
    override fun phase(phase: Long, dataGroup: Long) = onPhase(phase, dataGroup)
}

private class IosReader(private val reader: GmrtdFacadeReader) : FacadeReader {
    override fun addTrustAnchor(der: ByteArray): Boolean = reader.addTrustAnchor(der.toNSData(), null)
    override fun setMaxLe(maxLe: Long) = reader.setMaxLe(maxLe)
    override fun readDataGroup(number: Long) = reader.readDataGroup(number)
    override fun skipPace() = reader.skipPace()
    override fun allowBacAfterAnyPaceError() = reader.allowBacAfterAnyPaceError()
    override fun setActiveAuthenticationChallenge(challenge: ByteArray) = reader.setActiveAuthenticationChallenge(challenge.toNSData())
    override fun readMrz(documentNumber: String, dateOfBirth: String, dateOfExpiry: String): FacadeResult =
        IosResult(checkNotNull(reader.readMrz(documentNumber, dateOfBirth, dateOfExpiry)))
    override fun readCan(can: String): FacadeResult = IosResult(checkNotNull(reader.readCan(can)))
}

private class IosResult(private val result: GmrtdFacadeResult) : FacadeResult {
    override fun failure(): Long = result.failure()
    override fun lastStatusWord(): Long = result.lastStatusWord()
    override fun paceAttempted(): Boolean = result.paceAttempted()
    override fun paceSucceeded(): Boolean = result.paceSucceeded()
    override fun bacAttempted(): Boolean = result.bacAttempted()
    override fun bacSucceeded(): Boolean = result.bacSucceeded()
    override fun file(id: Long): ByteArray? = result.file(id)?.toByteArray()
    override fun dataGroupHashes(): Long = result.dataGroupHashes()
    override fun sodSignature(): Long = result.sodSignature()
    override fun trustChain(): Long = result.trustChain()
    override fun trustChainReason(): Long = result.trustChainReason()
    override fun chipAuthenticity(): Long = result.chipAuthenticity()
    override fun chipReason(): Long = result.chipReason()
    override fun chipMethod(): Long = result.chipMethod()
    override fun activeAuthSignature(): ByteArray? = result.activeAuthSignature()?.toByteArray()
    override fun chipDiagnostics(): String = result.chipDiagnostics()
}

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toByteArray(): ByteArray {
    val bytes = ByteArray(length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}
