package io.github.alvaroq.nfcdocumentreader.gmrtd

import kotlinx.coroutines.CoroutineDispatcher

/*
 * The Go facade (go/facade/facade.go) as the engine sees it. gomobile
 * generates a Java binding for Android and an Objective-C one for iOS; each
 * platform adapts its binding to these two interfaces.
 */

/** The numbers of go/facade/facade.go. On Android a device test compares them with the binding. */
internal object Facade {
    const val FailureNone = 0L
    const val FailureOther = 1L
    const val FailureAccessControl = 2L
    const val FailureNoSecureMessaging = 3L
    const val FailureConnectionLost = 4L
    const val FailureBadCredential = 5L

    const val CheckNotAvailable = 0L
    const val CheckPassed = 1L
    const val CheckFailed = 2L

    const val ChainReasonNone = 0L
    const val ChainReasonNoAnchors = 1L
    const val ChainReasonNoMatchingAnchor = 2L
    const val ChainReasonNotValid = 3L

    const val ChipReasonNone = 0L
    const val ChipReasonNotOffered = 1L
    const val ChipReasonUnreadable = 2L
    const val ChipReasonNotVerified = 3L

    const val ChipMethodNone = 0L
    const val ChipMethodChipAuthentication = 1L
    const val ChipMethodPaceCam = 2L
    const val ChipMethodActiveAuthentication = 3L

    const val FileCardAccess = 0L
    const val FileCom = 30L
    const val FileSod = 29L
}

internal interface FacadeReader {
    /** False when [der] is not a certificate. */
    fun addTrustAnchor(der: ByteArray): Boolean
    fun setMaxLe(maxLe: Long)
    /** Asks for one more data group: 1, 2, 11 or 12. EF.DG14 and EF.DG15 are always read, and nothing else is. */
    fun readDataGroup(number: Long)
    fun skipPace()
    fun allowBacAfterAnyPaceError()
    fun setActiveAuthenticationChallenge(challenge: ByteArray)
    fun readMrz(documentNumber: String, dateOfBirth: String, dateOfExpiry: String): FacadeResult
    fun readCan(can: String): FacadeResult
}

internal interface FacadeResult {
    fun failure(): Long
    fun lastStatusWord(): Long
    fun paceAttempted(): Boolean
    fun paceSucceeded(): Boolean
    fun bacAttempted(): Boolean
    fun bacSucceeded(): Boolean
    fun file(id: Long): ByteArray?
    fun dataGroupHashes(): Long
    fun sodSignature(): Long
    fun trustChain(): Long
    fun trustChainReason(): Long
    fun chipAuthenticity(): Long
    fun chipReason(): Long
    fun chipMethod(): Long
    fun activeAuthSignature(): ByteArray?

    /** Stage, status word and announced identifiers of a failed chip-authenticity step; no key, no holder data. */
    fun chipDiagnostics(): String
}

/**
 * A gmrtd reader. [transceive] returns the whole response to one command, or
 * fewer than two bytes when the document is gone.
 */
internal expect fun newFacadeReader(transceive: (ByteArray) -> ByteArray, phase: (Long, Long) -> Unit): FacadeReader

/**
 * The certificates of a verified master list, or null when go/facade/masterlist.go
 * refuses it. [issuers] holds DER certificates one after another.
 */
internal expect fun facadeVerifyMasterList(masterList: ByteArray, issuers: ByteArray, atEpochSeconds: Long): List<ByteArray>?

/** Where a read runs: it blocks its thread until the document answered everything. */
internal expect val readDispatcher: CoroutineDispatcher
