package com.fusioncam

/**
 * Converts monotonic Camera2 sensor timestamps into a zero-based video
 * presentation timeline. Gaps are preserved; duplicate or regressing
 * timestamps are rejected rather than silently producing invalid PTS order.
 *
 * The result is microseconds, as commonly required by media muxers/encoders.
 */
internal class RawVideoTimestampClock {
    private var firstSensorTimestampNs: Long? = null
    private var lastSensorTimestampNs: Long? = null
    private var lastPresentationTimeUs: Long? = null

    @Synchronized
    fun toPresentationTimeUs(sensorTimestampNs: Long): Long? {
        if (sensorTimestampNs <= 0L) return null
        val previous = lastSensorTimestampNs
        if (previous != null && sensorTimestampNs <= previous) return null

        val first = firstSensorTimestampNs ?: sensorTimestampNs.also {
            firstSensorTimestampNs = it
        }
        val elapsedNs = sensorTimestampNs - first
        if (elapsedNs < 0L) return null
        val presentationUs = elapsedNs / 1_000L
        val previousPts = lastPresentationTimeUs
        if (previousPts != null && presentationUs <= previousPts) return null

        lastSensorTimestampNs = sensorTimestampNs
        lastPresentationTimeUs = presentationUs
        return presentationUs
    }

    @Synchronized
    fun reset() {
        firstSensorTimestampNs = null
        lastSensorTimestampNs = null
        lastPresentationTimeUs = null
    }

    @Synchronized
    fun lastPresentationTimeUs(): Long? = lastPresentationTimeUs
}
