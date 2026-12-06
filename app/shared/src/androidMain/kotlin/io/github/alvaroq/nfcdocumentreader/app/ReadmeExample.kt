@file:Suppress("unused", "UNUSED_VARIABLE", "UNUSED_VALUE")

package io.github.alvaroq.nfcdocumentreader.app

import android.app.Activity
import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadOptions
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import io.github.alvaroq.nfcdocumentreader.gmrtd.GmrtdDocumentReader
import io.github.alvaroq.nfcdocumentreader.photo.decodeBitmap

/**
 * The Kotlin example of the repository README ("Use (Android)"), as it is
 * written there, inside a function. It is never called: it is here so that
 * the build breaks when the example and the library drift apart. Keep it in
 * step with the README.
 */
internal suspend fun readmeAndroidExample(
    activity: Activity,
    documentNumber: String,
    dateOfBirth: String,
    dateOfExpiry: String,
    cscaCertificatesInDer: List<ByteArray>,
) {
    // Once per activity: the reader owns the NFC reader mode of that activity.
    val reader = GmrtdDocumentReader(activity)   // or JmrtdDocumentReader(activity)

    // Optional: keep listening while the screen is visible, so a document placed
    // early is used. Close the handle when the screen goes away.
    val listening = reader.keepListening()

    // One tap is one attempt. An attempt runs once.
    val attempt = reader.newAttempt(
        AccessCredential.MrzKey(documentNumber, dateOfBirth, dateOfExpiry), // dates as yyMMdd
        ReadOptions { trustAnchors = TrustAnchors.Certificates(cscaCertificatesInDer) },
    )

    when (val outcome = attempt.run { progress -> /* show it */ }) {
        is ReadOutcome.Success -> {
            val document = outcome.result
            document.mrz              // parsed DG1
            document.faceImage        // bytes as stored in the chip, with their format
            document.verification     // the four checks above
            if (document.verification.isAuthentic()) { /* the four passed */ }
            // Needs nfc-document-reader-photo. Off the main thread; null when not decodable or too large.
            document.faceImage?.decodeBitmap()
        }
        is ReadOutcome.Failure -> when (outcome.error) {
            ReadError.CredentialRejected -> { /* wrong key: ask for it again, do not retry it */ }
            ReadError.ConnectionLost -> { /* the document moved */ }
            else -> { /* see ReadError */ }
        }
    }
}
