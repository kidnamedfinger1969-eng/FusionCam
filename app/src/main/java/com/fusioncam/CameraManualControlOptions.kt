package com.fusioncam

/**
 * Camera2 manual-control choices filtered to the active sensor's advertised
 * ranges. Keeps the Pro Camera pickers usable without offering unsupported
 * preset values, while retaining the exact endpoints on unusual sensors.
 */
internal object CameraManualControlOptions {
    private val isoPresets = intArrayOf(
        50, 64, 80, 100, 125, 160, 200, 250, 320, 400,
        500, 640, 800, 1000, 1250, 1600, 2000, 2500,
        3200, 4000, 5000, 6400, 8000, 10000, 12800,
        16000, 20000, 25600, 32000, 51200, 102400
    )

    private val shutterPresetsNs = longArrayOf(
        125_000L, 250_000L, 500_000L,
        1_000_000L, 2_000_000L, 4_000_000L,
        8_000_000L, 16_666_667L, 33_333_333L,
        66_666_667L, 125_000_000L, 250_000_000L,
        500_000_000L, 1_000_000_000L, 2_000_000_000L,
        5_000_000_000L, 10_000_000_000L, 30_000_000_000L
    )

    fun isoValues(lower: Int, upper: Int): IntArray {
        require(lower > 0 && upper >= lower) { "Invalid camera ISO range." }
        val presets = isoPresets.filter { it in lower..upper }.toIntArray()
        return when {
            presets.isNotEmpty() -> presets
            lower == upper -> intArrayOf(lower)
            else -> intArrayOf(lower, upper)
        }
    }

    fun exposureTimesNs(lower: Long, upper: Long): LongArray {
        require(lower > 0L && upper >= lower) { "Invalid camera exposure-time range." }
        val presets = shutterPresetsNs.filter { it in lower..upper }.toLongArray()
        return when {
            presets.isNotEmpty() -> presets
            lower == upper -> longArrayOf(lower)
            else -> longArrayOf(lower, upper)
        }
    }
}
