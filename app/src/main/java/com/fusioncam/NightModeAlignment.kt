package com.fusioncam

import kotlin.math.abs
import kotlin.math.max

/** Global translation estimate for small, already-downscaled Night Mode frames. */
internal data class NightModeAlignmentResult(
    /** Candidate coordinate sampled for each reference coordinate. */
    val offsetX: Int,
    val offsetY: Int,
    val bestError: Float,
    val secondBestError: Float,
    val reliable: Boolean
)

/**
 * Exposure-normalized global translation search for Night Mode burst thumbnails.
 *
 * This estimates translation only. It does not correct rotation, perspective,
 * rolling shutter or local parallax. Ambiguous/low-texture frames return an
 * unreliable zero shift; the file processor excludes those individual frames
 * and fuses only when at least three reliable frames remain.
 */
internal object NightModeAlignment {
    const val DEFAULT_SEARCH_RADIUS = 7
    const val DEFAULT_SAMPLE_STRIDE = 4

    private const val MIN_SAMPLE_COUNT = 24
    private const val MAX_ACCEPTED_ERROR = 0.35f
    private const val MIN_BEST_SECOND_GAP = 0.0015f
    private const val MIN_MEAN_LUMA = 1f
    private const val EXCLUDED_NEIGHBOUR_RADIUS = 1

    /**
     * Keep the reference frame and only candidates with an unambiguous
     * translation estimate. One bad/moving frame should not discard a usable
     * burst, but fusion still requires the reference plus two aligned frames.
     */
    fun selectFramesWithReliableAlignment(reliableFrames: List<Boolean>): List<Int>? {
        if (reliableFrames.size !in NightModeMath.MIN_FRAME_COUNT..NightModeMath.MAX_FRAME_COUNT ||
            !reliableFrames.first()
        ) return null

        val selected = reliableFrames.indices.filter { reliableFrames[it] }
        return selected.takeIf { it.size >= NightModeMath.MIN_FRAME_COUNT }
    }

    fun estimateTranslation(
        reference: ByteArray,
        candidate: ByteArray,
        width: Int,
        height: Int,
        searchRadius: Int = DEFAULT_SEARCH_RADIUS,
        sampleStride: Int = DEFAULT_SAMPLE_STRIDE
    ): NightModeAlignmentResult {
        val invalid = unreliableResult()
        if (width <= 0 || height <= 0 || searchRadius < 0 ||
            sampleStride <= 0 || searchRadius * 2 >= width ||
            searchRadius * 2 >= height
        ) return invalid

        val requiredBytes = width.toLong() * height.toLong()
        if (requiredBytes > reference.size || requiredBytes > candidate.size) return invalid

        val firstX = searchRadius
        val firstY = searchRadius
        val endX = width - searchRadius
        val endY = height - searchRadius

        var referenceSum = 0L
        var sampleCount = 0
        var y = firstY
        while (y < endY) {
            var x = firstX
            while (x < endX) {
                referenceSum += unsigned(reference[y * width + x])
                sampleCount++
                x += sampleStride
            }
            y += sampleStride
        }
        if (sampleCount < MIN_SAMPLE_COUNT) return invalid
        val referenceMean = referenceSum.toFloat() / sampleCount
        if (!referenceMean.isFinite() || referenceMean < MIN_MEAN_LUMA) return invalid

        val side = searchRadius * 2 + 1
        val errors = FloatArray(side * side) { Float.POSITIVE_INFINITY }
        var bestIndex = -1
        var bestError = Float.POSITIVE_INFINITY

        for (dy in -searchRadius..searchRadius) {
            for (dx in -searchRadius..searchRadius) {
                var candidateSum = 0L
                y = firstY
                while (y < endY) {
                    var x = firstX
                    while (x < endX) {
                        candidateSum += unsigned(candidate[(y + dy) * width + x + dx])
                        x += sampleStride
                    }
                    y += sampleStride
                }
                val candidateMean = candidateSum.toFloat() / sampleCount
                if (!candidateMean.isFinite() || candidateMean < MIN_MEAN_LUMA) continue

                var error = 0f
                y = firstY
                while (y < endY) {
                    var x = firstX
                    while (x < endX) {
                        val referenceNormalized =
                            unsigned(reference[y * width + x]) / referenceMean
                        val candidateNormalized =
                            unsigned(candidate[(y + dy) * width + x + dx]) / candidateMean
                        error += abs(referenceNormalized - candidateNormalized)
                        x += sampleStride
                    }
                    y += sampleStride
                }
                error /= sampleCount
                if (!error.isFinite()) continue

                val index = (dy + searchRadius) * side + (dx + searchRadius)
                errors[index] = error
                if (error < bestError) {
                    bestError = error
                    bestIndex = index
                }
            }
        }

        if (bestIndex < 0) return invalid
        val bestDx = bestIndex % side - searchRadius
        val bestDy = bestIndex / side - searchRadius
        var secondBestError = Float.POSITIVE_INFINITY

        // Adjacent offsets often have near-identical scores for a true shift.
        // Compare against the next distinct peak, not the immediately adjacent
        // samples, when deciding whether the translation is ambiguous.
        for (dy in -searchRadius..searchRadius) {
            for (dx in -searchRadius..searchRadius) {
                if (abs(dx - bestDx) <= EXCLUDED_NEIGHBOUR_RADIUS &&
                    abs(dy - bestDy) <= EXCLUDED_NEIGHBOUR_RADIUS
                ) continue
                val index = (dy + searchRadius) * side + (dx + searchRadius)
                if (errors[index] < secondBestError) secondBestError = errors[index]
            }
        }

        val reliable = bestError <= MAX_ACCEPTED_ERROR &&
            secondBestError.isFinite() &&
            secondBestError - bestError >= MIN_BEST_SECOND_GAP
        return NightModeAlignmentResult(
            offsetX = if (reliable) bestDx else 0,
            offsetY = if (reliable) bestDy else 0,
            bestError = bestError,
            secondBestError = secondBestError,
            reliable = reliable
        )
    }

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    private fun unreliableResult() = NightModeAlignmentResult(
        offsetX = 0,
        offsetY = 0,
        bestError = Float.POSITIVE_INFINITY,
        secondBestError = Float.POSITIVE_INFINITY,
        reliable = false
    )
}
