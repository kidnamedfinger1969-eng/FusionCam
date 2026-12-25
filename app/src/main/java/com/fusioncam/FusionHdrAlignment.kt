package com.fusioncam

import kotlin.math.abs
import kotlin.math.max

/**
 * Global translation search for the low-resolution Fusion HDR thumbnails.
 * Values are linear luminance samples in the 0..1 range, prepared once from
 * each Bitmap so the search loop never calls Android's per-pixel Bitmap API.
 */
internal data class FusionHdrAlignmentResult(
    val offsetX: Float,
    val offsetY: Float,
    val bestError: Float,
    val secondBestError: Float,
    val reliable: Boolean
)

internal object FusionHdrAlignment {
    const val DEFAULT_SEARCH_RADIUS = 7

    fun estimateTranslation(
        reference: FloatArray,
        candidate: FloatArray,
        width: Int,
        height: Int,
        searchRadius: Int = DEFAULT_SEARCH_RADIUS,
        sampleStride: Int = max(8, max(width, height) / 120)
    ): FusionHdrAlignmentResult {
        val invalid = unreliableResult()
        if (width <= 0 || height <= 0 || searchRadius < 0 ||
            sampleStride <= 0 || searchRadius * 2 >= width ||
            searchRadius * 2 >= height
        ) return invalid

        val requiredSamples = width.toLong() * height.toLong()
        if (requiredSamples > reference.size || requiredSamples > candidate.size) return invalid

        val margin = searchRadius + sampleStride
        if (margin * 2 >= width || margin * 2 >= height) return invalid

        var referenceMean = 0f
        var sampleCount = 0
        var y = margin
        while (y < height - margin) {
            var x = margin
            while (x < width - margin) {
                val referenceLuma = reference[y * width + x]
                if (!referenceLuma.isFinite() || referenceLuma !in 0f..1f) return invalid
                referenceMean += referenceLuma
                sampleCount++
                x += sampleStride
            }
            y += sampleStride
        }
        if (sampleCount == 0) return invalid
        referenceMean /= sampleCount
        if (!referenceMean.isFinite() || referenceMean < 0.01f) return invalid

        var bestIndex = -1
        var bestError = Float.POSITIVE_INFINITY
        val side = searchRadius * 2 + 1
        val alignmentErrors = FloatArray(side * side) { Float.POSITIVE_INFINITY }

        for (dy in -searchRadius..searchRadius) {
            for (dx in -searchRadius..searchRadius) {
                var candidateMean = 0f
                y = margin
                while (y < height - margin) {
                    var x = margin
                    while (x < width - margin) {
                        val candidateLuma = candidate[(y + dy) * width + x + dx]
                        if (!candidateLuma.isFinite() || candidateLuma !in 0f..1f) return invalid
                        candidateMean += candidateLuma
                        x += sampleStride
                    }
                    y += sampleStride
                }
                candidateMean /= sampleCount
                if (!candidateMean.isFinite() || candidateMean < 0.01f) continue

                var error = 0f
                y = margin
                while (y < height - margin) {
                    var x = margin
                    while (x < width - margin) {
                        val referenceNormalized =
                            reference[y * width + x] / referenceMean
                        val candidateNormalized =
                            candidate[(y + dy) * width + x + dx] / candidateMean
                        error += abs(referenceNormalized - candidateNormalized)
                        x += sampleStride
                    }
                    y += sampleStride
                }
                error /= sampleCount
                if (!error.isFinite()) continue

                val index = (dy + searchRadius) * side + (dx + searchRadius)
                alignmentErrors[index] = error
                if (error < bestError) {
                    bestError = error
                    bestIndex = index
                }
            }
        }

        if (bestIndex < 0) return invalid
        val bestDx = bestIndex % side - searchRadius
        val bestDy = bestIndex / side - searchRadius
        val bestGridX = bestDx + searchRadius
        val bestGridY = bestDy + searchRadius
        val horizontalRefinement = if (bestGridX in 1 until side - 1) {
            refineSubpixelOffset(
                alignmentErrors[bestGridY * side + bestGridX - 1],
                alignmentErrors[bestGridY * side + bestGridX],
                alignmentErrors[bestGridY * side + bestGridX + 1]
            )
        } else 0f
        val verticalRefinement = if (bestGridY in 1 until side - 1) {
            refineSubpixelOffset(
                alignmentErrors[(bestGridY - 1) * side + bestGridX],
                alignmentErrors[bestGridY * side + bestGridX],
                alignmentErrors[(bestGridY + 1) * side + bestGridX]
            )
        } else 0f
        val secondBestError = FusionHdrMath.secondBestDistinctAlignmentError(
            alignmentErrors,
            side,
            bestIndex
        )
        val reliable = FusionHdrMath.isAlignmentReliable(bestError, secondBestError)
        return FusionHdrAlignmentResult(
            offsetX = if (reliable) bestDx + horizontalRefinement else 0f,
            offsetY = if (reliable) bestDy + verticalRefinement else 0f,
            bestError = bestError,
            secondBestError = secondBestError,
            reliable = reliable
        )
    }

    /** Fits a bounded parabola around the best integer correlation peak. */
    private fun refineSubpixelOffset(
        previousError: Float,
        centreError: Float,
        nextError: Float
    ): Float {
        if (!previousError.isFinite() || !centreError.isFinite() || !nextError.isFinite()) {
            return 0f
        }
        val curvature = previousError - 2f * centreError + nextError
        if (!curvature.isFinite() || curvature <= 0.000001f) return 0f
        val offset = 0.5f * (previousError - nextError) / curvature
        return offset.takeIf { it.isFinite() && it in -0.5f..0.5f } ?: 0f
    }

    private fun unreliableResult() = FusionHdrAlignmentResult(
        offsetX = 0f,
        offsetY = 0f,
        bestError = Float.POSITIVE_INFINITY,
        secondBestError = Float.POSITIVE_INFINITY,
        reliable = false
    )
}
