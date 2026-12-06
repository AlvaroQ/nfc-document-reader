package io.github.alvaroq.nfcdocumentreader.gmrtd

import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.ios.IosDocumentConnector
import io.github.alvaroq.nfcdocumentreader.ios.IosPolling

/**
 * A [DocumentReader] that uses the gmrtd engine and the system NFC sheet.
 * See [IosDocumentConnector] for what the application must declare.
 */
@OptIn(EngineApi::class)
public fun GmrtdDocumentReader(polling: IosPolling = IosPolling.ISO14443): DocumentReader =
    DocumentReader(IosDocumentConnector(polling), GmrtdEngine())
