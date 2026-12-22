package com.fusioncam

/**
 * Converts linear camera RGB into display-referred 8-bit sRGB pixels.
 *
 * This is a deliberately small final-stage renderer: exposure is applied in
 * linear light, an ACES-style fitted curve rolls highlights off, and the
 * sRGB transfer function encodes the result. It does not claim to reproduce
 * Samsung's proprietary image pipeline or replace sensor-specific tuning.
 */
internal object RawSensorDisplayRenderer {
    fun renderArgb(
        image: RawSensorDemosaicer.RgbImage,
        exposureCompensationEv: Float = 0f
    ): IntArray {
        require(exposureCompensationEv.isFinite()) {
            "Exposure compensation must be finite."
        }
        val exposureScale = Math.pow(2.0, exposureCompensationEv.toDouble()).toFloat()
        require(exposureScale.isFinite() && exposureScale > 0f) {
            "Exposure compensation is outside the supported numeric range."
        }

        val output = IntArray(image.width * image.height)
        var source = 0
        for (pixel in output.indices) {
            val red = encode(image.pixels[source] * exposureScale)
            val green = encode(image.pixels[source + 1] * exposureScale)
            val blue = encode(image.pixels[source + 2] * exposureScale)
            output[pixel] = (0xFF shl 24) or
                (red shl 16) or
                (green shl 8) or blue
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
