package io.github.alvaroq.nfcdocumentreader.gmrtd

import android.app.Activity
import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.android.AndroidDocumentConnector
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi

/**
 * A [DocumentReader] for [activity] that uses the gmrtd engine. Create it
 * once per activity (it owns the NFC reader mode of that activity).
 */
@OptIn(EngineApi::class)
public fun GmrtdDocumentReader(activity: Activity): DocumentReader =
    DocumentReader(AndroidDocumentConnector(activity), GmrtdEngine())
