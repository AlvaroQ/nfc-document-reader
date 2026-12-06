package io.github.alvaroq.nfcdocumentreader.android

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.IsoDep
import android.os.Bundle
import android.view.WindowManager
import io.github.alvaroq.nfcdocumentreader.NfcAvailability
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectRequest
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.DocumentArrivals
import io.github.alvaroq.nfcdocumentreader.engine.DocumentConnection
import io.github.alvaroq.nfcdocumentreader.engine.DocumentConnector
import io.github.alvaroq.nfcdocumentreader.engine.DocumentNotDetectedException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.ListeningHandle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android NFC reader mode (NFC-A and NFC-B, no NDEF check, no platform
 * sounds) as a [DocumentConnector]. One instance per activity.
 *
 * It keeps platform handles only: nothing read from a document is stored or
 * logged here.
 */
@EngineApi
public class AndroidDocumentConnector(private val activity: Activity) : DocumentConnector {
    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)

    /** Documents detected while reader mode is on; see [keepListening]. */
    private val arrivals = DocumentArrivals<Tag>()

    private val lock = Any()

    /** Holders of reader mode: [keepListening] handles plus the read in progress. Guarded by [lock]. */
    private var readerModeHolders = 0

    /** Whether enabling reader mode succeeded; retried by every new holder while it has not. Guarded by [lock]. */
    private var readerModeOn = false

    override fun availability(): NfcAvailability = when {
        adapter == null -> NfcAvailability.UNSUPPORTED
        !adapter.isEnabled -> NfcAvailability.DISABLED
        else -> NfcAvailability.AVAILABLE
    }

    /**
     * Turns reader mode on until every holder releases it. While it is on,
     * Android hands every document to [arrivals] instead of the system
     * dispatch, so a document placed while its key is being entered is
     * picked up when the read starts. NfcAdapter re-applies reader mode on
     * resume by itself. A failed enable (NFC off when the screen opened) is
     * retried by the next holder, such as the read itself.
     */
    private fun holdReaderMode() {
        val nfc = adapter ?: return
        synchronized(lock) {
            readerModeHolders++
            if (readerModeOn) return
            readerModeOn = runCatching {
                nfc.enableReaderMode(
                    activity,
                    { tag -> arrivals.offer(tag) },
                    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                    Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, PRESENCE_CHECK_MS) },
                )
            }.isSuccess
        }
    }

    private fun releaseReaderMode() {
        val nfc = adapter ?: return
        synchronized(lock) {
            if (readerModeHolders == 0 || --readerModeHolders > 0) return
            arrivals.clear()
            if (readerModeOn) runCatching { nfc.disableReaderMode(activity) }
            readerModeOn = false
        }
    }

    override fun keepListening(): ListeningHandle {
        holdReaderMode()
        val released = AtomicBoolean(false)
        return ListeningHandle { if (released.compareAndSet(false, true)) releaseReaderMode() }
    }

    override suspend fun connect(
        request: ConnectRequest,
        block: suspend (DocumentConnection) -> ReadOutcome,
    ): ReadOutcome {
        holdReaderMode()
        // A read takes several seconds: the screen must not turn off mid-read.
        keepScreenOn(true)
        try {
            return withContext(Dispatchers.IO) {
                // One call is one document: the one already on the phone, or the next one placed.
                val timeout = request.timeout
                val tag = if (timeout == null) {
                    arrivals.next(::isStillOnThePhone)
                } else {
                    withTimeoutOrNull(timeout) { arrivals.next(::isStillOnThePhone) } ?: throw DocumentNotDetectedException()
                }
                // The presence probe blocks and ignores cancellation: a read
                // cancelled meanwhile must not touch the chip.
                ensureActive()
                val isoDep = IsoDep.get(tag) ?: return@withContext ReadOutcome.Failure(ReadError.DocumentUnsupported)
                coroutineScope {
                    // Closing the tag is what unblocks a transceive after a cancel.
                    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            runCatching { isoDep.close() }
                        }
                    }
                    try {
                        try {
                            isoDep.connect()
                            isoDep.timeout = ISO_DEP_TIMEOUT_MS
                        } catch (_: IOException) {
                            throw ConnectionLostException()
                        } catch (_: SecurityException) {
                            throw ConnectionLostException()
                        }
                        block(Connection(IsoDepTransport(isoDep)))
                    } finally {
                        closer.cancel()
                    }
                }
            }
        } finally {
            keepScreenOn(false)
            releaseReaderMode()
        }
    }

    private fun keepScreenOn(on: Boolean) {
        runCatching {
            activity.runOnUiThread {
                runCatching {
                    if (on) {
                        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }
    }

    /**
     * Whether a document detected earlier is still in the field: Android
     * reports it only once, so it is probed by connecting. A document that
     * left (or reader mode restarted) fails to connect. The probe closes its
     * connection: a Tag accepts one connected technology at a time, and the
     * read opens its own.
     */
    private fun isStillOnThePhone(tag: Tag): Boolean {
        val isoDep = IsoDep.get(tag) ?: return false
        return try {
            isoDep.connect()
            true
        } catch (_: Exception) {
            // IOException when it left, SecurityException for an out-of-date tag.
            false
        } finally {
            runCatching { isoDep.close() }
        }
    }

    private class Connection(override val transport: ChipTransport) : DocumentConnection

    private class IsoDepTransport(private val isoDep: IsoDep) : ChipTransport {
        override val supportsExtendedLength: Boolean = runCatching { isoDep.isExtendedLengthApduSupported }.getOrDefault(false)

        override fun transceive(command: ByteArray): ByteArray =
            try {
                isoDep.transceive(command)
            } catch (_: TagLostException) {
                throw ConnectionLostException()
            } catch (_: SecurityException) {
                // "Tag is out of date": the document left and came back.
                throw ConnectionLostException()
            } catch (_: IllegalStateException) {
                // The tag was closed under the read (cancel).
                throw ConnectionLostException()
            }
    }

    private companion object {
        const val ISO_DEP_TIMEOUT_MS = 10_000
        const val PRESENCE_CHECK_MS = 250
    }
}
