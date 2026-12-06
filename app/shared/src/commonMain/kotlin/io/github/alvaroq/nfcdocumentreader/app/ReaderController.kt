package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.ui.graphics.ImageBitmap
import io.github.alvaroq.nfcdocumentreader.DiagnosticEvent
import io.github.alvaroq.nfcdocumentreader.DiagnosticsSink
import io.github.alvaroq.nfcdocumentreader.ReadAttempt
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadOptions
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.ReadProgress
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import io.github.alvaroq.nfcdocumentreader.VerificationReport
import io.github.alvaroq.nfcdocumentreader.engine.ListeningHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/** What the screen shows after a successful read. Held in memory only. */
class ReadView(
    val holder: List<String>,
    val checks: List<CheckLine>,
    val authenticity: List<String>,
    val access: String,
    val photo: ImageBitmap?,
    val testedDocumentsLine: String,
    val steps: List<String>,
    /** The four results, for the stamps and the verdict. */
    val report: VerificationReport,
    val millis: Long,
)

class ReaderState(
    val choice: ReaderChoice,
    val status: String = "",
    internal val running: ReadAttempt? = null,
    val view: ReadView? = null,
    /** Where the read in progress is on the route; null when no read runs. */
    val station: Station? = null,
    /** The short labels of the steps of the read in progress, as they arrive. */
    val liveSteps: List<String> = emptyList(),
    /** Why the last attempt produced no document; null after a result or before any attempt. */
    val failure: ReadError? = null,
    /** A demo read in progress (demo mode only); it counts as busy like a real read. */
    internal val demo: Job? = null,
    /** True from a demo read until the screen goes back to the key: only the fictional specimen is on screen. */
    val showingDemo: Boolean = false,
) {
    val busy: Boolean get() = running != null || demo != null
    internal fun copy(
        status: String = this.status,
        running: ReadAttempt? = this.running,
        view: ReadView? = this.view,
        choice: ReaderChoice = this.choice,
        station: Station? = this.station,
        liveSteps: List<String> = this.liveSteps,
        failure: ReadError? = this.failure,
        demo: Job? = this.demo,
        showingDemo: Boolean = this.showingDemo,
    ) = ReaderState(choice, status, running, view, station, liveSteps, failure, demo, showingDemo)
}

/**
 * Runs one read at a time and publishes what the screen shows. Everything
 * read stays in [state], in memory: nothing is logged, stored or sent.
 * Every function but the work it launches is meant for the main thread.
 */
class ReaderController internal constructor(private val platform: ReaderPlatform, dispatcher: CoroutineDispatcher) {
    constructor(platform: ReaderPlatform) : this(platform, Dispatchers.Default)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutableState = MutableStateFlow(ReaderState(platform.choices.first()))
    private var listening: ListeningHandle? = null
    private var foreground = false

    val state: StateFlow<ReaderState> get() = mutableState
    val choices: List<ReaderChoice> get() = platform.choices
    val choicesNote: String? get() = platform.choicesNote

    /** The screen is visible: keep the chosen engine listening, so a document placed early is used. */
    fun onForeground() {
        foreground = true
        listen()
    }

    /** The screen goes away: a read in progress is cancelled and the listening stops. */
    fun onBackground() {
        foreground = false
        mutableState.value.running?.cancel()
        listening?.close()
        listening = null
    }

    /** Ends the controller for good. */
    fun close() {
        onBackground()
        scope.cancel()
    }

    fun select(choice: ReaderChoice) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(choice = choice) }
        if (foreground) listen()
    }

    /** Starts one attempt from [form], or cancels the one in progress. A failure is shown and never retried here. */
    fun readOrCancel(form: KeyForm) {
        mutableState.value.demo?.let {
            it.cancel()
            mutableState.update { s -> s.copy(demo = null, showingDemo = demoSession, station = null, failure = ReadError.Cancelled, status = failureMessage(ReadError.Cancelled)) }
            return
        }
        mutableState.value.running?.let {
            it.cancel()
            return
        }
        val credential = form.credential()
        if (credential == null) {
            mutableState.update { it.copy(status = KEY_HINT, failure = null) }
            return
        }
        val choice = mutableState.value.choice
        val reader = platform.reader(choice)
        val anchors = platform.trustAnchors()
        // Steps only (no APDU trace): they carry no holder data and stay on screen.
        val steps = MutableStateFlow(emptyList<String>())
        // Set right after the attempt exists; the sink runs only once the attempt runs.
        var current: ReadAttempt? = null
        val attempt = reader.newAttempt(
            credential,
            ReadOptions {
                if (anchors.isNotEmpty()) trustAnchors = TrustAnchors.Certificates(anchors)
                diagnostics = DiagnosticsSink { event ->
                    if (event is DiagnosticEvent.Step) {
                        steps.update { it + event.toString() }
                        stepLabel(event)?.let { label ->
                            mutableState.update { if (it.running === current && current != null) it.copy(liveSteps = it.liveSteps + label) else it }
                        }
                    }
                }
            },
        )
        current = attempt
        mutableState.update {
            it.copy(
                running = attempt, view = null, failure = null, liveSteps = emptyList(),
                station = stationOf(ReadProgress.WAITING_FOR_DOCUMENT),
                status = progressText(ReadProgress.WAITING_FOR_DOCUMENT),
            )
        }
        scope.launch {
            var detected: TimeSource.Monotonic.ValueTimeMark? = null
            val outcome = try {
                attempt.run { progress ->
                    if (progress != ReadProgress.WAITING_FOR_DOCUMENT && detected == null) detected = TimeSource.Monotonic.markNow()
                    // A progress that arrives after the outcome must not replace it.
                    mutableState.update { if (it.running === attempt) it.copy(status = progressText(progress), station = stationOf(progress)) else it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The class name only: a message could carry document data.
                ReadOutcome.Failure(ReadError.Unexpected(e::class.simpleName ?: "Exception"))
            }
            val millis = detected?.elapsedNow()?.inWholeMilliseconds ?: 0L
            when (outcome) {
                is ReadOutcome.Success -> {
                    val result = outcome.result
                    // Off the main thread, and only as the platform documents it.
                    val photo = result.faceImage?.let { face ->
                        try {
                            platform.decodePhoto(face)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val view = ReadView(
                        holder = holderLines(result.mrz),
                        checks = result.verification.checkLines(),
                        authenticity = result.verification.authenticityLines(),
                        access = accessLine(result),
                        photo = photo,
                        testedDocumentsLine = testedDocumentsLine(reader.engineName, result, photo != null, millis),
                        steps = steps.value,
                        report = result.verification,
                        millis = millis,
                    )
                    mutableState.update { it.copy(running = null, status = "Read in $millis ms", view = view, station = null) }
                }
                is ReadOutcome.Failure ->
                    mutableState.update { it.copy(running = null, status = failureMessage(outcome.error), failure = outcome.error, station = null) }
            }
        }
    }

    /**
     * Plays a scripted read with the fictional specimen (see [demoScript]), through the same state as a real
     * read, so promotional captures show the real screens without a real document. NFC is not used.
     */
    fun playDemo(ending: DemoEnding) {
        if (mutableState.value.busy) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            demoScript(ending).forEach { beat ->
                delay(beat.delayMillis)
                mutableState.update { it.copy(station = beat.station, liveSteps = beat.label?.let { l -> it.liveSteps + l } ?: it.liveSteps) }
            }
            val outcome = demoOutcome(ending)
            val result = outcome.result
            mutableState.update { state ->
                if (result == null) {
                    state.copy(demo = null, station = null, failure = outcome.error, status = outcome.error?.let(::failureMessage) ?: "")
                } else {
                    val view = ReadView(
                        holder = holderLines(result.mrz),
                        checks = result.verification.checkLines(),
                        authenticity = result.verification.authenticityLines(),
                        access = accessLine(result),
                        photo = null,
                        testedDocumentsLine = testedDocumentsLine("demo", result, false, outcome.millis),
                        steps = state.liveSteps,
                        report = result.verification,
                        millis = outcome.millis,
                    )
                    state.copy(demo = null, station = null, view = view, status = "Read in ${outcome.millis} ms")
                }
            }
        }
        mutableState.update {
            it.copy(
                demo = job, showingDemo = true, view = null, failure = null, liveSteps = emptyList(),
                station = Station.DOCUMENT, status = progressText(ReadProgress.WAITING_FOR_DOCUMENT),
            )
        }
        job.start()
    }

    private var demoSession = false

    /**
     * An automatic demo session for promotional captures: the specimen stays the only content, so the screen
     * counts as showing a demo until the app ends, the key screen included.
     */
    fun beginDemoSession() {
        demoSession = true
        mutableState.update { it.copy(showingDemo = true) }
    }

    /** Back to the key: the result or the error on screen is dropped from memory. Ignored while a read runs. */
    fun dismiss() {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(view = null, failure = null, liveSteps = emptyList(), showingDemo = demoSession) }
    }

    private fun listen() {
        listening?.close()
        val reader = platform.reader(mutableState.value.choice)
        listening = reader.keepListening()
        if (!mutableState.value.busy) {
            val text = availabilityText(reader.engineName, reader.availability, platform.trustAnchors().size)
            mutableState.update { it.copy(status = text) }
        }
    }
}
