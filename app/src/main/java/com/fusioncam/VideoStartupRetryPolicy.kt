package com.fusioncam

/**
 * Limits automatic video recovery to a single retry for transient failures
 * that happen before CameraX confirms recording has actually started.
 */
internal object VideoStartupRetryPolicy {
    fun shouldRetry(
        recordingStarted: Boolean,
        stopRequested: Boolean,
        retryAlreadyAttempted: Boolean,
        recoverableStartupFailure: Boolean
    ): Boolean {
        return !recordingStarted &&
            !stopRequested &&
            !retryAlreadyAttempted &&
            recoverableStartupFailure
    }
}
