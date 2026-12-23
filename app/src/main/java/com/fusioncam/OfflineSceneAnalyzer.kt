package com.fusioncam

import kotlin.math.ln

/**
 * A small, deterministic scene meter for the on-device camera director.
 *
 * It deliberately uses only sampled preview luminance. It has no network,
 * cloud, model-download, or analytics dependency and is cheap enough to run
 * continuously on mid-range hardware.
 */
internal class OfflineSceneAnalyzer {
    private companion object {
        const val GRID_COLUMNS = 24
        const val GRID_ROWS = 18
    }

    private var previousSamples: ByteArray? = null
    private var smoothedExposureEv: Double? = null

    @Synchronized
    fun reset() {
        previousSamples = null
        smoothedExposureEv = null
    }

    @Synchronized
    fun analyze(samples: ByteArray): OfflineSceneReading {
        require(samples.isNotEmpty()) { "At least one luminance sample is required." }

        var total = 0L
        var shadows = 0
        var highlights = 0
        for (sample in samples) {
            val value = sample.toInt() and 0xFF
            total += value
            if (value <= 40) shadows++
            if (value >= 232) highlights++
        }

        val average = total.toDouble() / samples.size
        val shadowFraction = shadows.toDouble() / samples.size
        val highlightFraction = highlights.toDouble() / samples.size

        // The live preview sampler supplies a 24x18 grid. Compare its central
        // subject region with the surrounding frame to identify backlighting:
        // a dark subject against a substantially brighter background.
        val centerLuminance: Double?
        val edgeLuminance: Double?
        if (samples.size == GRID_COLUMNS * GRID_ROWS) {
            var centerTotal = 0L
            var centerCount = 0
            var edgeTotal = 0L
            var edgeCount = 0
            for (index in samples.indices) {
                val column = index % GRID_COLUMNS
                val row = index / GRID_COLUMNS
                val value = samples[index].toInt() and 0xFF
                if (column in 7..16 && row in 5..12) {
                    centerTotal += value
                    centerCount++
                } else {
                    edgeTotal += value
                    edgeCount++
                }
            }
            centerLuminance = centerTotal.toDouble() / centerCount
            edgeLuminance = edgeTotal.toDouble() / edgeCount
        } else {
            centerLuminance = null
            edgeLuminance = null
        }
        val isBacklit = centerLuminance != null && edgeLuminance != null &&
            centerLuminance < 105.0 &&
            edgeLuminance > 125.0 &&
            edgeLuminance - centerLuminance >= 38.0

        val previous = previousSamples
        val motionScore = if (previous == null || previous.size != samples.size) {
            0.0
        } else {
            // First estimate the frame-wide brightness shift. Auto-exposure,
            // a passing cloud, or light flicker can change most pixels without
            // any subject movement, so remove that common-mode change before
            // measuring local frame-to-frame differences.
            var totalLuminanceDelta = 0L
            for (index in samples.indices) {
                totalLuminanceDelta +=
                    (samples[index].toInt() and 0xFF) -
                    (previous[index].toInt() and 0xFF)
            }
            val globalLuminanceDelta =
                totalLuminanceDelta.toDouble() / samples.size

            var localDifference = 0.0
            for (index in samples.indices) {
                val delta =
                    (samples[index].toInt() and 0xFF) -
                    (previous[index].toInt() and 0xFF)
                localDifference += kotlin.math.abs(delta - globalLuminanceDelta)
            }
            (localDifference / samples.size / 255.0).coerceIn(0.0, 1.0)
        }
        previousSamples = samples.copyOf()

        // Meter toward a midtone target, but keep the recommendation bounded.
        // Highlight clipping takes priority over lifting deep shadows.
        // For a backlit composition, meter the central subject instead of
        // letting a bright perimeter dominate the whole-frame average.
        val meteringLuminance = if (isBacklit) centerLuminance!! else average
        val baseEv = (
            ln(118.0 / meteringLuminance.coerceAtLeast(12.0)) / ln(2.0) * 0.68
        ).coerceIn(-1.0, 1.0)
        val highlightProtection = (highlightFraction * 1.6).coerceAtMost(0.42)
        var targetEv = (baseEv - highlightProtection).coerceIn(-1.0, 1.0)

        // A moving scene in low light is vulnerable to motion blur. Avoid asking
        // auto-exposure for a large positive compensation in that situation.
        if (motionScore >= 0.22) targetEv = targetEv.coerceAtMost(0.35)

        // Follow meaningful motion a little faster so the director does not
        // keep applying a stale exposure recommendation as the subject moves.
        // Static scenes retain the gentler filter to avoid visible exposure pumping.
        val smoothingFactor = if (motionScore >= 0.22) 0.42 else 0.28
        val smoothed = smoothedExposureEv?.let { previousEv ->
            previousEv + (targetEv - previousEv) * smoothingFactor
        } ?: targetEv
        smoothedExposureEv = smoothed

        // Prioritize motion in the scene label so a moving subject is not
        // hidden by the high-contrast signature of a bright subject against
        // a dark background. Highlight protection above still applies.
        val kind = when {
            motionScore >= 0.22 && average < 88.0 ->
                OfflineSceneKind.LOW_LIGHT_MOTION
            motionScore >= 0.22 -> OfflineSceneKind.MOTION
            isBacklit -> OfflineSceneKind.BACKLIT
            shadowFraction >= 0.18 && highlightFraction >= 0.04 ->
                OfflineSceneKind.HIGH_CONTRAST
            average < 65.0 -> OfflineSceneKind.LOW_LIGHT
            average > 185.0 -> OfflineSceneKind.BRIGHT
            else -> OfflineSceneKind.BALANCED
        }

        return OfflineSceneReading(
            averageLuminance = average,
            shadowFraction = shadowFraction,
            highlightFraction = highlightFraction,
            motionScore = motionScore,
            recommendedExposureEv = smoothed.toFloat(),
            sceneKind = kind
        )
    }
}

internal enum class OfflineSceneKind(val label: String) {
    LOW_LIGHT("LOW LIGHT"),
    LOW_LIGHT_MOTION("LOW LIGHT + MOTION"),
    HIGH_CONTRAST("HIGH CONTRAST"),
    BACKLIT("BACKLIT SUBJECT"),
    BRIGHT("BRIGHT"),
    MOTION("MOTION"),
    BALANCED("BALANCED")
}

internal data class OfflineSceneReading(
    val averageLuminance: Double,
    val shadowFraction: Double,
    val highlightFraction: Double,
    val motionScore: Double,
    val recommendedExposureEv: Float,
    val sceneKind: OfflineSceneKind
)
