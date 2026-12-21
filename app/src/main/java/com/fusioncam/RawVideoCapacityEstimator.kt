package com.fusioncam

/**
 * Conservative arithmetic helpers for estimating Camera2 RAW stream capacity.
 *
 * These estimates describe advertised stream metadata only. They are not a
 * measured recording rate, a guarantee of preview coexistence, or proof that
 * a RAW video encoder is available.
 */
internal object RawVideoCapacityEstimator {
    private const val NANOS_PER_SECOND = 1_000_000_000.0
    private const val DEFAULT_BYTES_PER_PIXEL = 2L
    private const val DEFAULT_FRAMES_PER_SECOND = 30L

    fun maximumFramesPerSecond(minimumFrameDurationNs: Long): Double =
        if (minimumFrameDurationNs > 0L) {
            NANOS_PER_SECOND / minimumFrameDurationNs.toDouble()
        } else {
            0.0
        }

    /**
     * Estimates uncompressed frame payload bandwidth. Saturates rather than
     * overflowing if an implausibly large stream description is supplied.
     */
    fun bytesPerSecondAt30Fps(
        width: Int,
        height: Int,
        bytesPerPixel: Long = DEFAULT_BYTES_PER_PIXEL
    ): Long {
        if (width <= 0 || height <= 0 || bytesPerPixel <= 0L) return 0L
        return saturatedMultiply(
            saturatedMultiply(
                saturatedMultiply(width.toLong(), height.toLong()),
                bytesPerPixel
            ),
            DEFAULT_FRAMES_PER_SECOND
        )
    }

    private fun saturatedMultiply(left: Long, right: Long): Long =
        try {
            Math.multiplyExact(left, right)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
}
