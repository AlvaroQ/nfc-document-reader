package io.github.alvaroq.nfcdocumentreader.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * The documents a platform reader detected while listening, so an attempt
 * can use one placed on the phone before it started: Android reports a
 * document only once while it stays in the field.
 *
 * [offer] runs on the NFC thread; [next] is one attempt's wait. Each arrival
 * carries a sequence number, so one offered between checking the last
 * document and starting to wait is never missed. Holds a platform handle
 * only (no document data); [clear] drops it.
 */
@EngineApi
public class DocumentArrivals<T : Any> {
    /** [document] is `null` before the first arrival and after [clear]; [sequence] only grows. */
    private class Arrival<T>(val document: T?, val sequence: Long)

    private val latest = MutableStateFlow(Arrival<T>(null, 0))

    public fun offer(document: T) {
        latest.update { Arrival(document, it.sequence + 1) }
    }

    /**
     * The last document if [stillPresent] says it is still on the phone,
     * otherwise the next one detected. A new arrival is used as is: it was
     * just detected.
     */
    public suspend fun next(stillPresent: suspend (T) -> Boolean): T {
        val last = latest.value
        last.document?.let { if (stillPresent(it)) return it }
        return latest.first { it.sequence > last.sequence && it.document != null }.document!!
    }

    public fun clear() {
        latest.update { Arrival(null, it.sequence) }
    }
}
