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
