@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.alvaroq.nfcdocumentreader.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreNFC.NFCISO7816APDU
import platform.CoreNFC.NFCISO7816TagProtocol
import platform.CoreNFC.NFCPollingISO14443
import platform.CoreNFC.NFCPollingPACE
import platform.CoreNFC.NFCReaderSession
import platform.CoreNFC.NFCTagProtocol
import platform.CoreNFC.NFCTagReaderSession
import platform.CoreNFC.NFCTagReaderSessionDelegateProtocol
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_create
import platform.posix.memcpy

/* What the connector needs from CoreNFC, so that its rules are tested without a phone. */

internal interface NfcSession {
    var alertMessage: String

    fun begin(events: NfcSessionEvents)

    /** Closes the system sheet, with [errorMessage] shown as a failure when given. */
    fun invalidate(errorMessage: String?)
}

internal interface NfcSessionEvents {
    fun documentConnected(document: NfcDocument)

    fun connectionFailed()

    /** The session ended; [code] is the NFCReaderError code. */
    fun invalidated(code: Long)
}

internal interface NfcDocument {
    /** [onAnswer] gets the response with its status word, or null when the command failed. */
    fun send(command: ByteArray, onAnswer: (ByteArray?) -> Unit)
}

internal fun coreNfcAvailable(): Boolean = NFCReaderSession.readingAvailable

internal class CoreNfcSession(polling: IosPolling) : NfcSession {
    private val delegate = Delegate()
    private val session = NFCTagReaderSession(
        pollingOption = if (polling == IosPolling.PACE) NFCPollingPACE else NFCPollingISO14443,
        delegate = delegate,
        queue = dispatch_queue_create("io.github.alvaroq.nfcdocumentreader.session", null),
    )

    override var alertMessage: String
        get() = session.alertMessage
        set(value) {
            session.alertMessage = value
        }

    override fun begin(events: NfcSessionEvents) {
        delegate.events = events
        session.beginSession()
    }

    override fun invalidate(errorMessage: String?) {
        if (errorMessage == null) session.invalidateSession() else session.invalidateSessionWithErrorMessage(errorMessage)
    }

    private class Delegate : NSObject(), NFCTagReaderSessionDelegateProtocol {
        var events: NfcSessionEvents? = null

        override fun tagReaderSessionDidBecomeActive(session: NFCTagReaderSession) {}

        @ObjCSignatureOverride
        override fun tagReaderSession(session: NFCTagReaderSession, didInvalidateWithError: NSError) {
            events?.invalidated(didInvalidateWithError.code)
        }

        @ObjCSignatureOverride
        override fun tagReaderSession(session: NFCTagReaderSession, didDetectTags: List<*>) {
            val tag = didDetectTags.singleOrNull() as? NFCTagProtocol
            val iso = tag?.asNFCISO7816Tag()
            if (tag == null || iso == null) {
                // Several documents at once, or something that is not a document.
                session.restartPolling()
                return
            }
            session.connectToTag(tag) { error ->
                if (error == null) events?.documentConnected(Document(iso)) else events?.connectionFailed()
            }
        }
    }

    private class Document(private val tag: NFCISO7816TagProtocol) : NfcDocument {
        override fun send(command: ByteArray, onAnswer: (ByteArray?) -> Unit) {
            val apdu = NFCISO7816APDU(data = command.usePinned { NSData.create(bytes = it.addressOf(0), length = command.size.toULong()) })
            tag.sendCommandAPDU(apdu) { data, sw1, sw2, error ->
                if (error != null) {
                    onAnswer(null)
                } else {
                    val body = data?.length?.toInt() ?: 0
                    val bytes = ByteArray(body + 2)
                    if (body > 0) bytes.usePinned { memcpy(it.addressOf(0), data!!.bytes, body.toULong()) }
                    bytes[body] = sw1.toByte()
                    bytes[body + 1] = sw2.toByte()
                    onAnswer(bytes)
                }
            }
        }
    }
}
