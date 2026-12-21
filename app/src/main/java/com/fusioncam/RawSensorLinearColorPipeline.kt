package com.fusioncam

/**
 * Fuses per-frame white balance and colour correction into one linear-RGB pass.
 *
 * Applying the two stages separately creates two additional full-frame FloatArrays.
 * This fused stage preserves their order and validation/fallback behaviour while
 * allocating at most one corrected image.
 */
internal object RawSensorLinearColorPipeline {
    fun applyIfAvailable(
        image: RawSensorDemosaicer.RgbImage,
        metadata: RawCaptureMetadata?
    ): RawSensorDemosaicer.RgbImage {
        val gains = metadata?.colorCorrectionGains?.takeIf(::hasUsableGains)
        val transform = metadata?.colorCorrectionTransform
            ?.takeIf { it.size == 9 && it.all(Float::isFinite) }
        if (gains == null && transform == null) return image

        val greenGain = gains?.let { it[1] * 0.5f + it[2] * 0.5f } ?: 1f
        val redScale = gains?.let { it[0] / greenGain } ?: 1f
        val blueScale = gains?.let { it[3] / greenGain } ?: 1f
        val matrix = transform
        val output = FloatArray(image.pixels.size)
        var index = 0
        while (index < image.pixels.size) {
            // Keep the same operation order as the standalone stages:
            // white balance first, then the row-major 3x3 colour transform.
            val red = image.pixels[index] * redScale
            val green = image.pixels[index + 1]
            val blue = image.pixels[index + 2] * blueScale
            if (matrix == null) {
                output[index] = red
                output[index + 1] = green
                output[index + 2] = blue
            } else {
                output[index] = matrix[0] * red + matrix[1] * green + matrix[2] * blue
                output[index + 1] = matrix[3] * red + matrix[4] * green + matrix[5] * blue
                output[index + 2] = matrix[6] * red + matrix[7] * green + matrix[8] * blue
            }
            index += 3
        }
        return RawSensorDemosaicer.RgbImage(image.width, image.height, output)
    }

    private fun hasUsableGains(gains: List<Float>): Boolean {
        if (gains.size != 4 || gains.any { !it.isFinite() || it <= 0f }) return false
        val greenGain = gains[1] * 0.5f + gains[2] * 0.5f
        if (!greenGain.isFinite() || greenGain <= 0f) return false
        val redScale = gains[0] / greenGain
        val blueScale = gains[3] / greenGain
        return redScale.isFinite() && redScale >= java.lang.Float.MIN_NORMAL &&
            blueScale.isFinite() && blueScale >= java.lang.Float.MIN_NORMAL
    }
}
