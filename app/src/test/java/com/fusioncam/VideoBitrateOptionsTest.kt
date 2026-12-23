package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoBitrateOptionsTest {
    @Test
    fun automaticModeLeavesBitrateToCameraX() {
        assertEquals(0, VideoBitrateOptions.targetBitrate(20_000_000, 0))
    }

    @Test
    fun highPresetUsesTwentyFivePercentAboveQualityBaseline() {
        assertEquals(25_000_000, VideoBitrateOptions.targetBitrate(20_000_000, 1))
        assertEquals(15_000_000, VideoBitrateOptions.targetBitrate(12_000_000, 1))
    }

    @Test
    fun maximumPresetUsesSixtyPercentAboveQualityBaseline() {
        assertEquals(32_000_000, VideoBitrateOptions.targetBitrate(20_000_000, 2))
        assertEquals(19_200_000, VideoBitrateOptions.targetBitrate(12_000_000, 2))
    }

    @Test
    fun invalidBaseOrUnknownModeFallsBackToAutomatic() {
        assertEquals(0, VideoBitrateOptions.targetBitrate(0, 1))
        assertEquals(0, VideoBitrateOptions.targetBitrate(-1, 2))
        assertEquals(0, VideoBitrateOptions.targetBitrate(10_000_000, 99))
    }

    @Test
    fun retriesEncoderStartupFailureWithAutomaticBitrate() {
        assertEquals(
            true,
            VideoBitrateOptions.shouldRetryWithAutomatic(
                recordingStarted = false,
                stopRequested = false,
                selectedMode = 1,
                encoderFailure = true
            )
        )
        assertEquals(
            true,
            VideoBitrateOptions.shouldRetryWithAutomatic(
                recordingStarted = false,
                stopRequested = false,
                selectedMode = 2,
                encoderFailure = true
            )
        )
    }

    @Test
    fun doesNotRetryAfterRecordingHasStartedOrUserStopped() {
        assertEquals(
            false,
            VideoBitrateOptions.shouldRetryWithAutomatic(
                recordingStarted = true,
                stopRequested = false,
                selectedMode = 2,
                encoderFailure = true
            )
        )
        assertEquals(
            false,
            VideoBitrateOptions.shouldRetryWithAutomatic(
                recordingStarted = false,
                stopRequested = true,
                selectedMode = 2,
                encoderFailure = true
            )
        )
    }

    @Test
    fun doesNotRetryStorageOrOutputErrorsOrWhenAlreadyAutomatic() {
        assertEquals(
            false,
            VideoBitrateOptions.shouldRetryWithAutomatic(
                recordingStarted = false,
                stopRequested = false,
                selectedMode = 1,
                encoderFailure = false
            )
        )
        assertEquals(
            false,
            VideoBitrateOptions.shouldRetryWithAutomatic(
                recordingStarted = false,
                stopRequested = false,
                selectedMode = 0,
                encoderFailure = true
            )
        )
    }

    @Test
    fun veryLargeTargetSaturatesInsteadOfOverflowing() {
        assertEquals(Int.MAX_VALUE, VideoBitrateOptions.targetBitrate(Int.MAX_VALUE, 2))
    }
}
