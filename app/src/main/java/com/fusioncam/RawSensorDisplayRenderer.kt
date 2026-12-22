package com.fusioncam

/**
 * Converts linear camera RGB into display-referred 8-bit sRGB pixels.
 *
 * Exposure and optional per-frame white-balance/colour correction are applied
 * in linear light, an ACES-style fitted curve rolls highlights off, and the
 * sRGB transfer function encodes the result. The optional colour transform is
 * fused into this output pass to avoid a second full-frame FloatArray.
 */
internal object RawSensorDisplayRenderer {
    fun renderArgb(
        image: RawSensorDemosaicer.RgbImage,
        exposureCompensationEv: Float = 0f,
        metadata: RawCaptureMetadata? = null
    ): IntArray {
        require(exposureCompensationEv.isFinite()) {
            "Exposure compensation must be finite."
        }
        val exposureScale = Math.pow(2.0, exposureCompensationEv.toDouble()).toFloat()
        require(exposureScale.isFinite() && exposureScale > 0f) {
            "Exposure compensation is outside the supported numeric range."
        }

        val transform = RawSensorLinearColorPipeline.transformFor(metadata)
        val matrix = transform?.matrix
        val redScale = transform?.redScale ?: 1f
        val blueScale = transform?.blueScale ?: 1f
        val output = IntArray(image.width * image.height)
        var source = 0
        for (pixel in output.indices) {
            val sourceRed = image.pixels[source] * redScale
            val sourceGreen = image.pixels[source + 1]
            val sourceBlue = image.pixels[source + 2] * blueScale
            val red: Float
            val green: Float
            val blue: Float
            if (matrix == null) {
                red = sourceRed
                green = sourceGreen
                blue = sourceBlue
            } else {
                red = matrix[0] * sourceRed + matrix[1] * sourceGreen + matrix[2] * sourceBlue
                green = matrix[3] * sourceRed + matrix[4] * sourceGreen + matrix[5] * sourceBlue
                blue = matrix[6] * sourceRed + matrix[7] * sourceGreen + matrix[8] * sourceBlue
            }
            val encodedRed = encode(red * exposureScale)
            val encodedGreen = encode(green * exposureScale)
            val encodedBlue = encode(blue * exposureScale)
            output[pixel] = (0xFF shl 24) or
                (encodedRed shl 16) or
                (encodedGreen shl 8) or encodedBlue
            source += 3
        }
        return output
    }

    /**
     * Renders directly from the demosaicer's reusable RGB row buffer. Peak
     * processing memory is reduced by avoiding a full-frame 12-byte/pixel
     * FloatArray; only the final ARGB image and small row caches remain.
     */
    fun renderArgb(
        demosaicer: RawSensorDemosaicer,
        exposureCompensationEv: Float = 0f,
        metadata: RawCaptureMetadata? = null
    ): IntArray {
        require(exposureCompensationEv.isFinite()) {
            "Exposure compensation must be finite."
        }
        val exposureScale = Math.pow(2.0, exposureCompensationEv.toDouble()).toFloat()
        require(exposureScale.isFinite() && exposureScale > 0f) {
            "Exposure compensation is outside the supported numeric range."
        }
        val width = demosaicerWidth(demosaicer)
        val height = demosaicerHeight(demosaicer)
        val pixelCount = width.toLong() * height.toLong()
        require(width > 0 && height > 0 && pixelCount <= Int.MAX_VALUE) {
            "Rendered image is too large for a single JVM pixel array."
        }
        val output = IntArray(pixelCount.toInt())
        val transform = RawSensorLinearColorPipeline.transformFor(metadata)
        val matrix = transform?.matrix
        val redScale = transform?.redScale ?: 1f
        val blueScale = transform?.blueScale ?: 1f

        demosaicer.forEachRgbRow { y, row ->
            var source = 0
            val outputOffset = y * width
            for (x in 0 until width) {
                val sourceRed = row[source] * redScale
                val sourceGreen = row[source + 1]
                val sourceBlue = row[source + 2] * blueScale
                val red: Float
                val green: Float
                val blue: Float
                if (matrix == null) {
                    red = sourceRed
                    green = sourceGreen
                    blue = sourceBlue
                } else {
                    red = matrix[0] * sourceRed + matrix[1] * sourceGreen + matrix[2] * sourceBlue
                    green = matrix[3] * sourceRed + matrix[4] * sourceGreen + matrix[5] * sourceBlue
                    blue = matrix[6] * sourceRed + matrix[7] * sourceGreen + matrix[8] * sourceBlue
                }
                output[outputOffset + x] = (0xFF shl 24) or
                    (encode(red * exposureScale) shl 16) or
                    (encode(green * exposureScale) shl 8) or
                    encode(blue * exposureScale)
                source += 3
            }
        }
        return output
    }

    /** Compact display image for previews and shareable developed JPEGs. */
    data class RenderedImage(
        val width: Int,
        val height: Int,
        val pixels: IntArray
    ) {
        init {
            require(width > 0 && height > 0)
            require(width.toLong() * height.toLong() == pixels.size.toLong())
        }
    }

    /**
     * Renders a bounded-size image directly from streamed demosaic rows.
     *
     * Unlike rendering full resolution and then scaling a Bitmap, this
     * allocates only the final thumbnail pixel array. The source still passes
     * through the same per-frame white balance, colour matrix, exposure and
     * tone curve as the full-resolution renderer.
     */
    fun renderThumbnail(
        demosaicer: RawSensorDemosaicer,
        maxDimension: Int = 2048,
        exposureCompensationEv: Float = 0f,
        metadata: RawCaptureMetadata? = null
    ): RenderedImage {
        require(maxDimension > 0) { "Thumbnail maximum dimension must be positive." }
        require(exposureCompensationEv.isFinite()) {
            "Exposure compensation must be finite."
        }
        val exposureScale = Math.pow(2.0, exposureCompensationEv.toDouble()).toFloat()
        require(exposureScale.isFinite() && exposureScale > 0f) {
            "Exposure compensation is outside the supported numeric range."
        }

        val sourceWidth = demosaicerWidth(demosaicer)
        val sourceHeight = demosaicerHeight(demosaicer)
        require(sourceWidth > 0 && sourceHeight > 0) {
            "RAW source dimensions are missing."
        }
        val scale = minOf(
            1.0,
            maxDimension.toDouble() / maxOf(sourceWidth, sourceHeight).toDouble()
        )
        val outputWidth = (sourceWidth * scale).toInt().coerceAtLeast(1)
        val outputHeight = (sourceHeight * scale).toInt().coerceAtLeast(1)
        val outputPixelCount = outputWidth.toLong() * outputHeight.toLong()
        require(outputPixelCount <= Int.MAX_VALUE) {
            "RAW thumbnail is too large for a single JVM pixel array."
        }
        val output = IntArray(outputPixelCount.toInt())

        val transform = RawSensorLinearColorPipeline.transformFor(metadata)
        val matrix = transform?.matrix
        val redScale = transform?.redScale ?: 1f
        val blueScale = transform?.blueScale ?: 1f

        // Average source pixels in linear light instead of selecting one
        // nearest neighbour. This reduces aliasing and colour moire in small
        // previews while keeping memory bounded to one output-row accumulator.
        val accumulatedRgb = FloatArray(outputWidth * 3)
        var outputRow = 0
        var accumulatedSourceRows = 0

        demosaicer.forEachRgbRow { y, row ->
            val targetY = (y.toLong() * outputHeight.toLong() /
                sourceHeight.toLong()).toInt()
            check(targetY == outputRow) {
                "RAW thumbnail source rows arrived outside output-row order."
            }

            for (x in 0 until outputWidth) {
                val sourceStart = (x.toLong() * sourceWidth.toLong() /
                    outputWidth.toLong()).toInt()
                val sourceEnd = ((x + 1L) * sourceWidth.toLong() /
                    outputWidth.toLong()).toInt()
                val sampleCount = sourceEnd - sourceStart
                check(sampleCount > 0) {
                    "RAW thumbnail mapping produced an empty horizontal source range."
                }
                var redSum = 0f
                var greenSum = 0f
                var blueSum = 0f
                for (sourceX in sourceStart until sourceEnd) {
                    val sourceOffset = sourceX * 3
                    redSum += row[sourceOffset]
                    greenSum += row[sourceOffset + 1]
                    blueSum += row[sourceOffset + 2]
                }
                val inverseCount = 1f / sampleCount.toFloat()
                val destinationOffset = x * 3
                accumulatedRgb[destinationOffset] += redSum * inverseCount
                accumulatedRgb[destinationOffset + 1] += greenSum * inverseCount
                accumulatedRgb[destinationOffset + 2] += blueSum * inverseCount
            }
            accumulatedSourceRows++

            val nextTargetY = if (y + 1 >= sourceHeight) {
                outputHeight
            } else {
                ((y + 1L) * outputHeight.toLong() /
                    sourceHeight.toLong()).toInt()
            }
            if (nextTargetY != targetY) {
                val inverseRows = 1f / accumulatedSourceRows.toFloat()
                var destinationOffset = outputRow * outputWidth
                for (x in 0 until outputWidth) {
                    val sourceOffset = x * 3
                    val sourceRed = accumulatedRgb[sourceOffset] * inverseRows * redScale
                    val sourceGreen = accumulatedRgb[sourceOffset + 1] * inverseRows
                    val sourceBlue = accumulatedRgb[sourceOffset + 2] * inverseRows * blueScale
                    val red: Float
                    val green: Float
                    val blue: Float
                    if (matrix == null) {
                        red = sourceRed
                        green = sourceGreen
                        blue = sourceBlue
                    } else {
                        red = matrix[0] * sourceRed + matrix[1] * sourceGreen + matrix[2] * sourceBlue
                        green = matrix[3] * sourceRed + matrix[4] * sourceGreen + matrix[5] * sourceBlue
                        blue = matrix[6] * sourceRed + matrix[7] * sourceGreen + matrix[8] * sourceBlue
                    }
                    output[destinationOffset++] = (0xFF shl 24) or
                        (encode(red * exposureScale) shl 16) or
                        (encode(green * exposureScale) shl 8) or
                        encode(blue * exposureScale)
                }
                outputRow++
                accumulatedRgb.fill(0f)
                accumulatedSourceRows = 0
            }
        }
        check(outputRow == outputHeight && accumulatedSourceRows == 0) {
            "RAW thumbnail renderer did not produce every requested output row."
        }
        return RenderedImage(outputWidth, outputHeight, output)
    }

    private fun demosaicerWidth(demosaicer: RawSensorDemosaicer): Int =
        demosaicer.imageWidth

    private fun demosaicerHeight(demosaicer: RawSensorDemosaicer): Int =
        demosaicer.imageHeight

    private fun encode(linear: Float): Int {
        // Sensor data can contain invalid samples after a damaged or unusual
        // RAW buffer. Keep them deterministic: NaN/negative values become
        // black, while positive infinity saturates to white.
        if (linear.isNaN() || linear <= 0f) return 0
        if (linear == Float.POSITIVE_INFINITY) return 255
        // Large finite values are already far beyond the tone curve's
        // shoulder. Saturate before the ACES polynomial can overflow to
        // Infinity/Infinity (NaN), which would incorrectly render as black.
        if (linear >= 1_000_000f) return 255
        val mapped = acesFitted(linear)
        val srgb = if (mapped <= 0.0031308f) {
            12.92f * mapped
        } else {
            1.055f * Math.pow(mapped.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
        }
        return (srgb.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    }

    /** ACES fitted tone scale; input/output are normalized linear values. */
    private fun acesFitted(value: Float): Float {
        val numerator = value * (2.51f * value + 0.03f)
        val denominator = value * (2.43f * value + 0.59f) + 0.14f
        return if (denominator > 0f) (numerator / denominator).coerceIn(0f, 1f) else 0f
    }
}
