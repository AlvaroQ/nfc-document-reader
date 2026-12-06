package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.mrz.MrzScanConfirmation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock

/** Why a camera cannot be used: the typed form stays available in both cases. */
enum class CameraProblem { PERMISSION_DENIED, UNAVAILABLE }

/**
 * The camera of a platform. It shows the preview and hands over, for every
 * frame it recognises, only the raw recognised text: no image, no
 * coordinates. Everything else (the key, the confirmation, the form) is shared.
 * It asks for the camera permission itself and reports a [CameraProblem]
 * instead of showing a silent black preview.
 */
interface MrzCamera {
    /**
     * Shows the preview and runs the recognition while it is in the
     * composition; leaving it releases the camera and the recogniser.
     * Callbacks must arrive on the main thread: the session is not thread-safe.
     */
    @Composable
    fun Preview(
        torch: Boolean,
        onText: (String) -> Unit,
        onTorchAvailable: (Boolean) -> Unit,
        onProblem: (CameraProblem) -> Unit,
        modifier: Modifier,
    )
}

/** What the scan screen shows. */
sealed interface ScanState {
    /** Looking for a key. */
    data object Scanning : ScanState

    /** Two frames in a row gave the same key, check digits included. */
    class Confirmed(val key: AccessCredential.MrzKey) : ScanState {
        override fun toString(): String = "Confirmed(redacted)"
    }

    /** The camera cannot be used. */
    data class Problem(val problem: CameraProblem) : ScanState

    /** The screen is gone: nothing is held. */
    data object Closed : ScanState
}

/**
 * One scan: the recognised text of each frame goes through the library's key
 * reader and its two-frame confirmation. The text itself is never stored:
 * only the last valid key is held by the confirmation, and [close] drops it.
 */
class MrzScanSession {
    private var confirmation = MrzScanConfirmation()
    private val mutableState = MutableStateFlow<ScanState>(ScanState.Scanning)

    val state: StateFlow<ScanState> get() = mutableState

    /** One frame's text; ignored unless the session is still scanning. Main thread only. */
    fun onText(text: String) {
        if (mutableState.value != ScanState.Scanning) return
        val key = confirmation.offer(text) ?: return
        mutableState.value = ScanState.Confirmed(key)
    }

    fun onProblem(problem: CameraProblem) {
        if (mutableState.value == ScanState.Closed) return
        confirmation = MrzScanConfirmation()
        mutableState.value = ScanState.Problem(problem)
    }

    /** Scans again from nothing: the frame seen before is forgotten. */
    fun restart() {
        if (mutableState.value == ScanState.Closed) return
        confirmation = MrzScanConfirmation()
        mutableState.value = ScanState.Scanning
    }

    /** The screen goes away: the key and the last frame are dropped for good. */
    fun close() {
        confirmation = MrzScanConfirmation()
        mutableState.value = ScanState.Closed
    }
}

/** The line shown when the camera cannot be used; the form below it still works. */
fun scanProblemMessage(problem: CameraProblem): String = when (problem) {
    CameraProblem.PERMISSION_DENIED ->
        "The camera permission was not granted. You can type the document number and the dates instead."
    CameraProblem.UNAVAILABLE ->
        "No usable camera was found. You can type the document number and the dates instead."
}

/**
 * The form filled from a scanned key. The card access number is cleared: a
 * typed one would win over the fields. The key holds only two-digit years;
 * the century shown is a convenience (the key read back is the same): the
 * expiry is this century, the birth is the latest year not after [currentYear].
 */
fun KeyForm.withScannedKey(key: AccessCredential.MrzKey, currentYear: Int): KeyForm =
    copy(
        number = key.documentNumber,
        birthDate = displayDate(key.dateOfBirth, birth = true, currentYear = currentYear),
        expiryDate = displayDate(key.dateOfExpiry, birth = false, currentYear = currentYear),
        can = "",
    )

/** A YYMMDD date of the MRZ as dd/MM/yyyy (same century guess as [withScannedKey]); any other shape as it is. */
internal fun mrzDateText(yyMmDd: String, birth: Boolean, currentYear: Int): String =
    if (yyMmDd.length == 6 && yyMmDd.all { it in '0'..'9' }) displayDate(yyMmDd, birth, currentYear) else yyMmDd

private fun displayDate(yyMmDd: String, birth: Boolean, currentYear: Int): String {
    val yy = yyMmDd.substring(0, 2).toInt()
    val year = if (birth && 2000 + yy > currentYear) 1900 + yy else 2000 + yy
    return "${yyMmDd.substring(4, 6)}/${yyMmDd.substring(2, 4)}/$year"
}

/** The current year, from the clock (a mean year of 365.2425 days is exact enough for a century guess). */
fun currentYear(): Int = 1970 + (Clock.System.now().epochSeconds / 31_556_952L).toInt()
