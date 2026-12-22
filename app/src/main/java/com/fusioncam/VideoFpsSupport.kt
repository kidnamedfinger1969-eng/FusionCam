package com.fusioncam

/** A fixed Camera2 auto-exposure frame-rate range. */
internal data class VideoFpsRange(
    val lower: Int,
    val upper: Int
)

internal object VideoFpsSupport {
    /** Standard frame rates supported by the current non-high-speed recorder. */
    val STANDARD_FIXED_FRAME_RATES = listOf(24, 25, 30, 50, 60)

    /**
     * Keeps only standard rates explicitly advertised as fixed AE ranges and
     * within the selected MediaRecorder stream's minimum frame duration.
     *
     * Unknown stream timing is not treated as evidence that manual FPS is safe.
     */
    fun availableStandardFrameRates(
        advertisedRanges: List<VideoFpsRange>,
        minimumFrameDurationNs: Long,
        candidates: List<Int> = STANDARD_FIXED_FRAME_RATES
    ): List<Int> {
        if (minimumFrameDurationNs <= 0L) return emptyList()

        val maximumStreamFps = (1_000_000_000L / minimumFrameDurationNs)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val fixedAdvertisedRates = advertisedRanges
            .filter { it.lower > 0 && it.lower == it.upper }
            .map { it.lower }
            .toSet()

        return candidates.distinct().filter { fps ->
            fps in STANDARD_FIXED_FRAME_RATES &&
                fps in fixedAdvertisedRates &&
                fps <= maximumStreamFps
        }
    }
}
