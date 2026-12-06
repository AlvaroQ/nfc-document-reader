package io.github.alvaroq.nfcdocumentreader.photo

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The size a picture declares is checked before any memory is reserved for it. */
class PixelLimitTest {
    @Test
    fun aPictureUpToTheLimitIsDecoded() {
        assertTrue(withinPixelLimit(480, 640, maxPixels = DEFAULT_MAX_FACE_IMAGE_PIXELS))
        assertTrue(withinPixelLimit(2000, 2000, maxPixels = 4_000_000))
        assertTrue(withinPixelLimit(1, 1, maxPixels = 1))
    }

    @Test
    fun aPictureAboveTheLimitIsNotDecoded() {
        assertFalse(withinPixelLimit(2001, 2000, maxPixels = 4_000_000))
        assertFalse(withinPixelLimit(30_000, 30_000, maxPixels = DEFAULT_MAX_FACE_IMAGE_PIXELS))
    }

    @Test
    fun aSizeWhoseProductOverflowsIsNotDecoded() {
        // 65536 x 65536 is 0 in 32-bit arithmetic.
        assertFalse(withinPixelLimit(65_536, 65_536, maxPixels = DEFAULT_MAX_FACE_IMAGE_PIXELS))
        assertFalse(withinPixelLimit(Int.MAX_VALUE, Int.MAX_VALUE, maxPixels = Int.MAX_VALUE))
    }

    @Test
    fun aSizeThatIsNotASizeIsNotDecoded() {
        assertFalse(withinPixelLimit(0, 640, maxPixels = DEFAULT_MAX_FACE_IMAGE_PIXELS))
        assertFalse(withinPixelLimit(480, -1, maxPixels = DEFAULT_MAX_FACE_IMAGE_PIXELS))
        assertFalse(withinPixelLimit(480, 640, maxPixels = 0))
    }
}
