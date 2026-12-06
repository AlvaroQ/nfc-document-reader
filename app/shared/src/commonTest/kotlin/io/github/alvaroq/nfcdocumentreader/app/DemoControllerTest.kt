package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.ui.graphics.ImageBitmap
import io.github.alvaroq.nfcdocumentreader.DocumentReader
import io.github.alvaroq.nfcdocumentreader.FaceImage
import io.github.alvaroq.nfcdocumentreader.ReadError
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A demo read goes through the same state as a real read, and never asks the platform for a reader. */
class DemoControllerTest {
    private object NoNfc : ReaderPlatform {
        override val choices = listOf(ReaderChoice("demo", "demo"))
        override val choicesNote: String? = null
        override fun reader(choice: ReaderChoice): DocumentReader = error("a demo must not use NFC")
        override fun trustAnchors(): List<ByteArray> = emptyList()
        override fun decodePhoto(image: FaceImage): ImageBitmap? = null
    }

    @Test
    fun aDemoReadShowsTheRouteThenTheResultAndIsMarkedAsDemoUntilDismissed() = runTest {
        val controller = ReaderController(NoNfc, StandardTestDispatcher(testScheduler))
        controller.playDemo(DemoEnding.PARTIAL)
        assertTrue(controller.state.value.busy)
        assertTrue(controller.state.value.showingDemo)
        advanceTimeBy(2_500)
        assertEquals(Station.OPEN, controller.state.value.station)
        assertTrue("PACE started" in controller.state.value.liveSteps)
        advanceUntilIdle()
        val state = controller.state.value
        assertFalse(state.busy)
        assertEquals(Verdict.PARTIAL, state.view!!.report.verdict())
        assertTrue(state.showingDemo)
        controller.dismiss()
        assertFalse(controller.state.value.showingDemo)
        assertNull(controller.state.value.view)
        controller.close()
    }

    @Test
    fun cancellingADemoEndsItAsCancelled() = runTest {
        val controller = ReaderController(NoNfc, StandardTestDispatcher(testScheduler))
        controller.playDemo(DemoEnding.AUTHENTIC)
        advanceTimeBy(1_000)
        controller.readOrCancel(KeyForm())
        advanceUntilIdle()
        val state = controller.state.value
        assertFalse(state.busy)
        assertFalse(state.showingDemo)
        assertEquals(ReadError.Cancelled, state.failure)
        assertNull(state.view)
        controller.close()
    }
}
