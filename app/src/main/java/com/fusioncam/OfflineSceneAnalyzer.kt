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
        val baseEv = (
            ln(118.0 / average.coerceAtLeast(12.0)) / ln(2.0) * 0.68
        ).coerceIn(-1.0, 1.0)
        val highlightProtection = (highlightFraction * 1.6).coerceAtMost(0.42)
        var targetEv = (baseEv - highlightProtection).coerceIn(-1.0, 1.0)

        // A moving scene in low light is vulnerable to motion blur. Avoid asking
        // auto-exposure for a large positive compensation in that situation.
        if (motionScore >= 0.22) targetEv = targetEv.coerceAtMost(0.35)

        val smoothed = smoothedExposureEv?.let { previousEv ->
            previousEv + (targetEv - previousEv) * 0.28
        } ?: targetEv
        smoothedExposureEv = smoothed

        // Prioritize motion in the scene label so a moving subject is not
        // hidden by the high-contrast signature of a bright subject against
        // a dark background. Highlight protection above still applies.
        val kind = when {
            motionScore >= 0.22 && average < 88.0 ->
                OfflineSceneKind.LOW_LIGHT_MOTION
            motionScore >= 0.22 -> OfflineSceneKind.MOTION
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
