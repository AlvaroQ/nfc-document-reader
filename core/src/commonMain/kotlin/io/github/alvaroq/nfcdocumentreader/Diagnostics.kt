package io.github.alvaroq.nfcdocumentreader

/** Receives the trace of an attempt. Called from the thread doing the read; keep it fast. */
public fun interface DiagnosticsSink {
    public fun onEvent(event: DiagnosticEvent)
}

/** Steps a trace can report. None carries document data. */
public enum class DiagnosticStep {
    ATTEMPT_STARTED,
    DOCUMENT_DETECTED,
    PACE_STARTED,
    PACE_SUCCEEDED,
    PACE_FAILED,
    BAC_STARTED,
    BAC_SUCCEEDED,
    BAC_FAILED,
    FILE_READ,
    CHIP_AUTHENTICATION,
    ACTIVE_AUTHENTICATION,
    PASSIVE_AUTHENTICATION,
    EXTENDED_LENGTH_FALLBACK,
    RETRY,
    ATTEMPT_FINISHED,
}

public sealed class DiagnosticEvent {
    /**
     * A step without personal data: [detail] is a status word, a file name,
     * an algorithm identifier, an exception class name or an error name.
     */
    public class Step(public val step: DiagnosticStep, public val detail: String? = null) : DiagnosticEvent() {
        override fun toString(): String = if (detail == null) step.name else "${step.name} $detail"
    }

    /**
     * One command and its response, only with [ReadOptions.traceApdus].
     * CONTAINS PERSONAL DATA. [toString] prints the lengths only.
     */
    public class Apdu(public val command: ByteArray, public val response: ByteArray) : DiagnosticEvent() {
        override fun toString(): String = "APDU command=${command.size}B response=${response.size}B"
    }
}
