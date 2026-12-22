package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFpsSupportTest {
    @Test
    fun exposesOnlyFixedAdvertisedRates() {
        val rates = VideoFpsSupport.availableStandardFrameRates(
            advertisedRanges = listOf(
                VideoFpsRange(15, 30),
                VideoFpsRange(24, 24),
                VideoFpsRange(25, 25),
                VideoFpsRange(30, 30),
                VideoFpsRange(60, 60)
            ),
            minimumFrameDurationNs = 16_666_666L
        )

        assertEquals(listOf(24, 25, 30, 60), rates)
    }

    @Test
    fun selectedStreamTimingLimitsAvailableRates() {
        val rates = VideoFpsSupport.availableStandardFrameRates(
            advertisedRanges = listOf(
                VideoFpsRange(24, 24),
                VideoFpsRange(30, 30),
                VideoFpsRange(50, 50),
                VideoFpsRange(60, 60)
            ),
            minimumFrameDurationNs = 33_333_333L
        )

        assertEquals(listOf(24, 30), rates)
    }

    @Test
    fun unknownStreamTimingOffersNoManualRates() {
        assertEquals(
            emptyList<Int>(),
            VideoFpsSupport.availableStandardFrameRates(
                advertisedRanges = listOf(VideoFpsRange(30, 30), VideoFpsRange(60, 60)),
                minimumFrameDurationNs = 0L
            )
        )
    }

    @Test
    fun neverOffers120FpsInTheStandardRecorderPath() {
        assertEquals(
            listOf(30, 60),
            VideoFpsSupport.availableStandardFrameRates(
                advertisedRanges = listOf(
                    VideoFpsRange(30, 30),
                    VideoFpsRange(60, 60),
                    VideoFpsRange(120, 120)
                ),
                minimumFrameDurationNs = 8_333_333L
            )
        )
    }

    @Test
    fun rejectsInvalidRangesAndDeduplicatesCandidates() {
        assertEquals(
            listOf(30),
            VideoFpsSupport.availableStandardFrameRates(
                advertisedRanges = listOf(
                    VideoFpsRange(0, 0),
                    VideoFpsRange(60, 30),
                    VideoFpsRange(30, 30),
                    VideoFpsRange(30, 30)
                ),
                minimumFrameDurationNs = 16_666_666L,
                candidates = listOf(30, 30, 120, -1)
            )
        )
    }
}
