package com.fusioncam

import java.util.Locale

/**
 * Formats read-only values returned by Camera2 capture results.
 *
 * These values describe the automatic exposure the sensor actually used.
 * They do not imply that the app can request or control those values.
 */
internal object CameraSensorReadout {
    fun format(
        iso: Int?,
        exposureTimeNs: Long?,
        captureCadenceFps: Double? = null
    ): String {
        val parts = buildList {
            iso?.takeIf { it > 0 }?.let { add("ISO $it") }
            formatShutterSpeed(exposureTimeNs)?.let { add(it) }
            captureCadenceFps
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { add("FRAME CADENCE ~${String.format(Locale.US, "%.1f", it)} FPS") }
        }
        return if (parts.isEmpty()) {
            "SENSOR READOUT · NOT REPORTED"
        } else {
            "SENSOR READOUT · ${parts.joinToString(" · ")}"
        }
    }

    internal fun formatShutterSpeed(exposureTimeNs: Long?): String? {
        if (exposureTimeNs == null || exposureTimeNs <= 0L) return null
        return if (exposureTimeNs < 500_000_000L) {
            val denominator = Math.round(1_000_000_000.0 / exposureTimeNs)
                .coerceAtLeast(1L)
            "1/$denominator s"
        } else {
            String.format(Locale.US, "%.2f s", exposureTimeNs / 1_000_000_000.0)
        }
    }
}
