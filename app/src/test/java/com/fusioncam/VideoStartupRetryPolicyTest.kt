package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoStartupRetryPolicyTest {
    @Test
    fun retriesRecoverableFailureBeforeFirstStartEvenInAutomaticBitrateMode() {
        assertTrue(
            VideoStartupRetryPolicy.shouldRetry(
                recordingStarted = false,
                stopRequested = false,
                retryAlreadyAttempted = false,
                recoverableStartupFailure = true
            )
        )
    }

    @Test
    fun doesNotRetryAfterRecordingHasActuallyStarted() {
        assertFalse(
            VideoStartupRetryPolicy.shouldRetry(
                recordingStarted = true,
                stopRequested = false,
                retryAlreadyAttempted = false,
                recoverableStartupFailure = true
            )
        )
    }

    @Test
    fun doesNotRetryWhenUserRequestedStop() {
        assertFalse(
            VideoStartupRetryPolicy.shouldRetry(
                recordingStarted = false,
                stopRequested = true,
                retryAlreadyAttempted = false,
                recoverableStartupFailure = true
            )
        )
    }

    @Test
    fun allowsOnlyOneAutomaticRetry() {
        assertFalse(
            VideoStartupRetryPolicy.shouldRetry(
                recordingStarted = false,
                stopRequested = false,
                retryAlreadyAttempted = true,
                recoverableStartupFailure = true
            )
        )
    }

    @Test
    fun doesNotRetryStorageOrOutputFailures() {
        assertFalse(
            VideoStartupRetryPolicy.shouldRetry(
                recordingStarted = false,
                stopRequested = false,
                retryAlreadyAttempted = false,
                recoverableStartupFailure = false
            )
        )
    }
}
