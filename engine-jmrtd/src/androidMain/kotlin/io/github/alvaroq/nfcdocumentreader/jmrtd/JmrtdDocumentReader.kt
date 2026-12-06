package io.github.alvaroq.nfcdocumentreader.jmrtd

import android.app.Activity
import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.android.AndroidDocumentConnector
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi

/**
 * A [DocumentReader] for [activity] that uses the JMRTD engine. Create it
 * once per activity (it owns the NFC reader mode of that activity).
 */
@OptIn(EngineApi::class)
public fun JmrtdDocumentReader(activity: Activity): DocumentReader =
    DocumentReader(AndroidDocumentConnector(activity), JmrtdEngine())
