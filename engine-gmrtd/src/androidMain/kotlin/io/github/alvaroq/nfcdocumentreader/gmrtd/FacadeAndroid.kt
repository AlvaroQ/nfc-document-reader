package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.facade.Listener
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.facade.Reader
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.facade.Result
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.facade.Transceiver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import io.github.alvaroq.nfcdocumentreader.gmrtd.binding.facade.Facade as Binding

internal actual fun newFacadeReader(transceive: (ByteArray) -> ByteArray, phase: (Long, Long) -> Unit): FacadeReader =
    AndroidReader(Binding.newReader(Transceiver(transceive), Listener(phase)))

internal actual fun facadeVerifyMasterList(masterList: ByteArray, issuers: ByteArray, atEpochSeconds: Long): List<ByteArray>? {
    val list = Binding.verifyMasterList(masterList, issuers, atEpochSeconds) ?: return null
    // A certificate the binding does not hand over makes the whole list unusable: never a partial list.
    return (0 until list.count()).map { list.certificate(it) ?: return null }
}

internal actual val readDispatcher: CoroutineDispatcher get() = Dispatchers.IO

private class AndroidReader(private val reader: Reader) : FacadeReader {
    override fun addTrustAnchor(der: ByteArray): Boolean = try {
        reader.addTrustAnchor(der)
        true
    } catch (e: Exception) {
        false
    }

    override fun setMaxLe(maxLe: Long) = reader.setMaxLe(maxLe)
    override fun readDataGroup(number: Long) = reader.readDataGroup(number)
    override fun skipPace() = reader.skipPace()
    override fun allowBacAfterAnyPaceError() = reader.allowBacAfterAnyPaceError()
    override fun setActiveAuthenticationChallenge(challenge: ByteArray) = reader.setActiveAuthenticationChallenge(challenge)
    override fun readMrz(documentNumber: String, dateOfBirth: String, dateOfExpiry: String): FacadeResult =
        AndroidResult(reader.readMrz(documentNumber, dateOfBirth, dateOfExpiry))
    override fun readCan(can: String): FacadeResult = AndroidResult(reader.readCan(can))
}

private class AndroidResult(private val result: Result) : FacadeResult {
    override fun failure(): Long = result.failure()
    override fun lastStatusWord(): Long = result.lastStatusWord()
    override fun paceAttempted(): Boolean = result.paceAttempted()
    override fun paceSucceeded(): Boolean = result.paceSucceeded()
    override fun bacAttempted(): Boolean = result.bacAttempted()
    override fun bacSucceeded(): Boolean = result.bacSucceeded()
    override fun file(id: Long): ByteArray? = result.file(id)
    override fun dataGroupHashes(): Long = result.dataGroupHashes()
    override fun sodSignature(): Long = result.sodSignature()
    override fun trustChain(): Long = result.trustChain()
    override fun trustChainReason(): Long = result.trustChainReason()
    override fun chipAuthenticity(): Long = result.chipAuthenticity()
    override fun chipReason(): Long = result.chipReason()
    override fun chipMethod(): Long = result.chipMethod()
    override fun activeAuthSignature(): ByteArray? = result.activeAuthSignature()
    override fun chipDiagnostics(): String = result.chipDiagnostics()
}
