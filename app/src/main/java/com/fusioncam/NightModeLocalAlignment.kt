package com.fusioncam

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Confidence map for local Night Mode motion.
 *
 * Each cell searches for a small translation relative to the already accepted
 * whole-frame alignment. A clear non-zero local residual is treated as motion
 * or parallax and reduces that candidate frame's contribution in the region.
 * The map never warps pixels: uncertain/textureless cells retain neutral
 * confidence and the existing per-pixel checks remain responsible for safety.
 */
internal class NightModeLocalMotionConfidence private constructor(
    private val imageWidth: Int,
    private val imageHeight: Int,
    private val gridWidth: Int,
    private val gridHeight: Int,
    private val values: FloatArray
) {
    /**
     * Fill a reusable output-resolution row. Bilinear interpolation avoids
     * hard confidence seams at block boundaries and keeps the pixel loop cheap.
     */
    fun fillOutputRow(
        outputY: Int,
        outputWidth: Int,
        outputHeight: Int,
        destination: FloatArray
    ) {
        if (outputWidth <= 0 || outputHeight <= 0 || destination.size < outputWidth) return
        if (gridWidth <= 1 && gridHeight <= 1) {
            destination.fill(values.firstOrNull()?.coerceIn(MIN_CONFIDENCE, 1f) ?: 1f, 0, outputWidth)
            return
        }

        // Compute the transform once per output row, not once per pixel.
        val gridYScale = outputToGridScale(outputHeight, imageHeight, gridHeight)
        val gridY = (outputY.coerceIn(0, outputHeight - 1) * gridYScale - 0.5f)
            .coerceIn(0f, (gridHeight - 1).coerceAtLeast(0).toFloat())
        val gridXScale = outputToGridScale(outputWidth, imageWidth, gridWidth)
        val y0 = floor(gridY).toInt().coerceIn(0, gridHeight - 1)
        val y1 = min(gridHeight - 1, y0 + 1)
        val fy = (gridY - y0).coerceIn(0f, 1f)

        for (x in 0 until outputWidth) {
            val gridX = (x * gridXScale - 0.5f)
                .coerceIn(0f, (gridWidth - 1).coerceAtLeast(0).toFloat())
            val x0 = floor(gridX).toInt().coerceIn(0, gridWidth - 1)
            val x1 = min(gridWidth - 1, x0 + 1)
            val fx = (gridX - x0).coerceIn(0f, 1f)
            destination[x] = interpolate(
                values[y0 * gridWidth + x0],
                values[y0 * gridWidth + x1],
                values[y1 * gridWidth + x0],
                values[y1 * gridWidth + x1],
                fx,
                fy
            ).coerceIn(MIN_CONFIDENCE, 1f)
        }
    }

    internal fun confidenceAtForTest(x: Int, y: Int): Float {
        if (imageWidth <= 0 || imageHeight <= 0) return 1f
        val gridX = imageIndexToGridCoordinate(
            x.coerceIn(0, imageWidth - 1).toFloat(), imageWidth, gridWidth
        )
        val gridY = imageIndexToGridCoordinate(
            y.coerceIn(0, imageHeight - 1).toFloat(), imageHeight, gridHeight
        )
        val x0 = floor(gridX).toInt().coerceIn(0, gridWidth - 1)
        val y0 = floor(gridY).toInt().coerceIn(0, gridHeight - 1)
        val x1 = min(gridWidth - 1, x0 + 1)
        val y1 = min(gridHeight - 1, y0 + 1)
        return interpolate(
            values[y0 * gridWidth + x0],
            values[y0 * gridWidth + x1],
            values[y1 * gridWidth + x0],
            values[y1 * gridWidth + x1],
            (gridX - x0).coerceIn(0f, 1f),
            (gridY - y0).coerceIn(0f, 1f)
        ).coerceIn(MIN_CONFIDENCE, 1f)
    }

    private fun outputToGridScale(
        outputExtent: Int,
        imageExtent: Int,
        gridExtent: Int
    ): Float {
        if (outputExtent <= 1 || imageExtent <= 1 || gridExtent <= 1) return 0f
        return (imageExtent - 1).toFloat() / (outputExtent - 1).toFloat() *
            gridExtent.toFloat() / imageExtent.toFloat()
    }

    /**
     * Confidence samples are stored at cell centres, not image boundaries.
     * Grid cell i is centred at (i + 0.5) * imageExtent / gridExtent;
     * convert a pixel-centre index back into that coordinate system and clamp
     * outside the first/last cell centre to avoid stretching edge cells.
     */
    private fun imageIndexToGridCoordinate(
        imageIndex: Float,
        imageExtent: Int,
        gridExtent: Int
    ): Float {
        if (imageExtent <= 0 || gridExtent <= 1) return 0f
        return (
            imageIndex * gridExtent.toFloat() / imageExtent.toFloat() - 0.5f
        ).coerceIn(0f, (gridExtent - 1).toFloat())
    }

    companion object {
        private const val MIN_CONFIDENCE = 0.05f

        internal fun constant(width: Int, height: Int): NightModeLocalMotionConfidence =
            NightModeLocalMotionConfidence(
                imageWidth = width.coerceAtLeast(1),
                imageHeight = height.coerceAtLeast(1),
                gridWidth = 1,
                gridHeight = 1,
                values = floatArrayOf(1f)
            )

        internal fun create(
            width: Int,
            height: Int,
            gridWidth: Int,
            gridHeight: Int,
            values: FloatArray
        ): NightModeLocalMotionConfidence {
            if (width <= 0 || height <= 0 || gridWidth <= 0 || gridHeight <= 0 ||
                values.size != gridWidth * gridHeight
            ) return constant(width, height)
            return NightModeLocalMotionConfidence(
                width, height, gridWidth, gridHeight,
                FloatArray(values.size) { index ->
                    values[index].takeIf { it.isFinite() }?.coerceIn(MIN_CONFIDENCE, 1f) ?: 1f
                }
            )
        }

        private fun interpolate(
            topLeft: Float,
            topRight: Float,
            bottomLeft: Float,
            bottomRight: Float,
            fractionX: Float,
            fractionY: Float
        ): Float {
            val top = topLeft + (topRight - topLeft) * fractionX
            val bottom = bottomLeft + (bottomRight - bottomLeft) * fractionX
            return top + (bottom - top) * fractionY
        }
    }
}

/** Bounded local block matching used only to attenuate regions with clear residual motion. */
internal object NightModeLocalAlignment {
    const val DEFAULT_CELL_SIZE = 48
    const val DEFAULT_SEARCH_RADIUS = 2
    const val DEFAULT_SAMPLE_STRIDE = 3

    private const val MIN_SAMPLE_COUNT = 24
    private const val MAX_ACCEPTED_ERROR = 0.35f
    private const val MIN_BEST_SECOND_GAP = 0.0015f
    private const val MIN_MEAN_LUMA = 1f
    private const val EXCLUDED_NEIGHBOUR_RADIUS = 1
    private const val MOTION_DEAD_ZONE = 0.45f
    private const val MOTION_FALLOFF = 0.55f
    private const val MIN_CONFIDENCE = 0.05f

    /**
     * Estimate local displacement relative to the global translation. A
     * reliable residual shift is converted to a soft temporal confidence:
     * near-zero residuals keep full influence; moving/parallax regions are
     * progressively suppressed. Flat or ambiguous patches remain neutral.
     */
    fun estimateMotionConfidence(
        reference: ByteArray,
        candidate: ByteArray,
        width: Int,
        height: Int,
        globalOffsetX: Float,
        globalOffsetY: Float,
        cellSize: Int = DEFAULT_CELL_SIZE,
        searchRadius: Int = DEFAULT_SEARCH_RADIUS,
        sampleStride: Int = DEFAULT_SAMPLE_STRIDE
    ): NightModeLocalMotionConfidence {
        if (width <= 0 || height <= 0 || cellSize < 16 || searchRadius < 1 ||
            sampleStride <= 0 || !globalOffsetX.isFinite() || !globalOffsetY.isFinite()
        ) return NightModeLocalMotionConfidence.constant(width, height)

        val requiredBytes = width.toLong() * height.toLong()
        if (requiredBytes > reference.size || requiredBytes > candidate.size ||
            width <= (ceil(abs(globalOffsetX).toDouble()).toInt() + searchRadius * 2 + 4) ||
            height <= (ceil(abs(globalOffsetY).toDouble()).toInt() + searchRadius * 2 + 4)
        ) return NightModeLocalMotionConfidence.constant(width, height)

        val gridWidth = ceil(width.toDouble() / cellSize).toInt().coerceAtLeast(1)
        val gridHeight = ceil(height.toDouble() / cellSize).toInt().coerceAtLeast(1)
        val confidence = FloatArray(gridWidth * gridHeight) { 1f }
        val patchRadius = max(8, min(20, cellSize / 3))
        val borderX = ceil(abs(globalOffsetX).toDouble()).toInt() + searchRadius + 2
        val borderY = ceil(abs(globalOffsetY).toDouble()).toInt() + searchRadius + 2

        for (gridY in 0 until gridHeight) {
            val centreY = (((gridY + 0.5f) * height) / gridHeight).roundToInt()
                .coerceIn(0, height - 1)
            for (gridX in 0 until gridWidth) {
                val centreX = (((gridX + 0.5f) * width) / gridWidth).roundToInt()
                    .coerceIn(0, width - 1)
                val left = max(borderX, centreX - patchRadius)
                val right = min(width - borderX - 1, centreX + patchRadius)
                val top = max(borderY, centreY - patchRadius)
                val bottom = min(height - borderY - 1, centreY + patchRadius)
                if (left > right || top > bottom) continue

                val result = estimatePatchResidual(
                    reference, candidate, width, height,
                    left, top, right, bottom,
                    globalOffsetX, globalOffsetY,
                    searchRadius, sampleStride
                ) ?: continue
                if (!result.reliable) continue

                val magnitude = sqrt(result.offsetX * result.offsetX + result.offsetY * result.offsetY)
                if (!magnitude.isFinite()) continue
                val excess = max(0f, magnitude - MOTION_DEAD_ZONE)
                val normalized = excess / MOTION_FALLOFF
                confidence[gridY * gridWidth + gridX] =
                    (1f / (1f + normalized * normalized)).coerceIn(MIN_CONFIDENCE, 1f)
            }
        }

        return NightModeLocalMotionConfidence.create(
            width, height, gridWidth, gridHeight, confidence
        )
    }

    private data class PatchResult(
        val offsetX: Float,
        val offsetY: Float,
        val reliable: Boolean
    )

    private fun estimatePatchResidual(
        reference: ByteArray,
        candidate: ByteArray,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        globalOffsetX: Float,
        globalOffsetY: Float,
        searchRadius: Int,
        sampleStride: Int
    ): PatchResult? {
        var referenceSum = 0L
        var sampleCount = 0
        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                referenceSum += unsigned(reference[y * width + x])
                sampleCount++
                x += sampleStride
            }
            y += sampleStride
        }
        if (sampleCount < MIN_SAMPLE_COUNT) return null
        val referenceMean = referenceSum.toFloat() / sampleCount
        if (!referenceMean.isFinite() || referenceMean < MIN_MEAN_LUMA) return null

        val side = searchRadius * 2 + 1
        val errors = FloatArray(side * side) { Float.POSITIVE_INFINITY }
        var bestIndex = -1
        var bestError = Float.POSITIVE_INFINITY

        for (dy in -searchRadius..searchRadius) {
            for (dx in -searchRadius..searchRadius) {
                var candidateSum = 0f
                y = top
                while (y <= bottom) {
                    var x = left
                    while (x <= right) {
                        val sample = sampleBilinearLuma(
                            candidate, width, height,
                            x + globalOffsetX + dx,
                            y + globalOffsetY + dy
                        ) ?: return null
                        candidateSum += sample
                        x += sampleStride
                    }
                    y += sampleStride
                }
                val candidateMean = candidateSum / sampleCount
                if (!candidateMean.isFinite() || candidateMean < MIN_MEAN_LUMA) continue

                var error = 0f
                y = top
                while (y <= bottom) {
                    var x = left
                    while (x <= right) {
                        val sample = sampleBilinearLuma(
                            candidate, width, height,
                            x + globalOffsetX + dx,
                            y + globalOffsetY + dy
                        ) ?: return null
                        val referenceNormalized =
                            unsigned(reference[y * width + x]) / referenceMean
                        val candidateNormalized = sample / candidateMean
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

        if (bestIndex < 0) return null
        val bestDx = bestIndex % side - searchRadius
        val bestDy = bestIndex / side - searchRadius
        val bestGridX = bestDx + searchRadius
        val bestGridY = bestDy + searchRadius
        val subpixelX = if (bestGridX in 1 until side - 1) {
            refineSubpixelOffset(
                errors[bestGridY * side + bestGridX - 1],
                errors[bestGridY * side + bestGridX],
                errors[bestGridY * side + bestGridX + 1]
            )
        } else 0f
        val subpixelY = if (bestGridY in 1 until side - 1) {
            refineSubpixelOffset(
                errors[(bestGridY - 1) * side + bestGridX],
                errors[bestGridY * side + bestGridX],
                errors[(bestGridY + 1) * side + bestGridX]
            )
        } else 0f

        var secondBest = Float.POSITIVE_INFINITY
        for (dy in -searchRadius..searchRadius) {
            for (dx in -searchRadius..searchRadius) {
                if (abs(dx - bestDx) <= EXCLUDED_NEIGHBOUR_RADIUS &&
                    abs(dy - bestDy) <= EXCLUDED_NEIGHBOUR_RADIUS
                ) continue
                val error = errors[(dy + searchRadius) * side + dx + searchRadius]
                if (error < secondBest) secondBest = error
            }
        }

        val reliable = bestError <= MAX_ACCEPTED_ERROR &&
            secondBest.isFinite() &&
            secondBest - bestError >= MIN_BEST_SECOND_GAP
        return PatchResult(
            offsetX = if (reliable) bestDx + subpixelX else 0f,
            offsetY = if (reliable) bestDy + subpixelY else 0f,
            reliable = reliable
        )
    }

    private fun sampleBilinearLuma(
        pixels: ByteArray,
        width: Int,
        height: Int,
        x: Float,
        y: Float
    ): Float? {
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f ||
            x >= width - 1f || y >= height - 1f
        ) return null
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fractionX = x - x0
        val fractionY = y - y0
        val topLeft = unsigned(pixels[y0 * width + x0]).toFloat()
        val topRight = unsigned(pixels[y0 * width + x0 + 1]).toFloat()
        val bottomLeft = unsigned(pixels[(y0 + 1) * width + x0]).toFloat()
        val bottomRight = unsigned(pixels[(y0 + 1) * width + x0 + 1]).toFloat()
        val top = topLeft + (topRight - topLeft) * fractionX
        val bottom = bottomLeft + (bottomRight - bottomLeft) * fractionX
        return top + (bottom - top) * fractionY
    }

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

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff
}
