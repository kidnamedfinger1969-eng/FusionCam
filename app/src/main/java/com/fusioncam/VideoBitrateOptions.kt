package com.fusioncam

/**
 * Converts the selected recording quality and bitrate preset into a CameraX
 * target bitrate. A zero result leaves bitrate selection to CameraX.
 */
internal object VideoBitrateOptions {
    fun targetBitrate(baseBitrate: Int, mode: Int): Int {
        if (baseBitrate <= 0) return 0
        val multiplier = when (mode) {
            1 -> 1.25
            2 -> 1.60
            else -> return 0
        }
        return (baseBitrate.toDouble() * multiplier)
            .coerceAtMost(Int.MAX_VALUE.toDouble())
            .toInt()
            .coerceAtLeast(1)
    }

    /**
     * Retry an encoder-related startup failure once with CameraX's automatic
     * bitrate. Never restart a recording after frames have started or after a
     * user/lifecycle stop request; selectedMode becomes AUTO before retry.
     */
    fun shouldRetryWithAutomatic(
        recordingStarted: Boolean,
        stopRequested: Boolean,
        selectedMode: Int,
        encoderFailure: Boolean
    ): Boolean {
        return !recordingStarted && !stopRequested &&
            selectedMode in 1..2 && encoderFailure
    }
}
