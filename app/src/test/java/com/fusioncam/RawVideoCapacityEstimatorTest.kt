package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class RawVideoCapacityEstimatorTest {
    @Test
    fun calculatesTheoreticalFpsFromMinimumFrameDuration() {
        assertEquals(30.0, RawVideoCapacityEstimator.maximumFramesPerSecond(33_333_333L), 0.001)
    }

    @Test
    fun unknownOrInvalidFrameDurationProducesZeroFps() {
        assertEquals(0.0, RawVideoCapacityEstimator.maximumFramesPerSecond(0L), 0.0)
        assertEquals(0.0, RawVideoCapacityEstimator.maximumFramesPerSecond(-1L), 0.0)
    }

    @Test
    fun estimatesThirtyFpsSixteenBitRawPayloadBandwidth() {
        assertEquals(
            720_000_000L,
            RawVideoCapacityEstimator.bytesPerSecondAt30Fps(4_000, 3_000)
        )
    }

    @Test
    fun supportsExplicitBytesPerPixelForAlternativePayloadEstimates() {
        assertEquals(30L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(1, 1, 1L))
        assertEquals(120L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(2, 2, 1L))
        assertEquals(60L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(1, 1, 2L))
    }

    @Test
    fun invalidStreamDimensionsAndPixelWidthsProduceZeroBandwidth() {
        assertEquals(0L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(0, 3_000))
        assertEquals(0L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(-1, 3_000))
        assertEquals(0L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(4_000, -1))
        assertEquals(0L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(4_000, 3_000, 0L))
        assertEquals(0L, RawVideoCapacityEstimator.bytesPerSecondAt30Fps(4_000, 3_000, -1L))
    }

    @Test
    fun oversizedStreamEstimateSaturatesInsteadOfOverflowing() {
        assertEquals(
            Long.MAX_VALUE,
            RawVideoCapacityEstimator.bytesPerSecondAt30Fps(Int.MAX_VALUE, Int.MAX_VALUE)
        )
    }

    @Test
    fun oversizedPixelWidthAlsoSaturatesInsteadOfOverflowing() {
        assertEquals(
            Long.MAX_VALUE,
            RawVideoCapacityEstimator.bytesPerSecondAt30Fps(1, 1, Long.MAX_VALUE)
        )
    }
}
