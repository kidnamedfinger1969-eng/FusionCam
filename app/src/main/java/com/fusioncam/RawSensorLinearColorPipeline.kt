package com.fusioncam

/**
 * Fuses per-frame white balance and colour correction into one linear-RGB pass.
 *
 * Applying the two stages separately creates two additional full-frame FloatArrays.
 * This fused stage preserves their order and validation/fallback behaviour while
 * allocating at most one corrected image.
 */
internal object RawSensorLinearColorPipeline {
    private val IDENTITY_MATRIX = listOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )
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

        // Camera HALs commonly report neutral gains and an identity colour
        // transform. Avoid allocating another full-frame RGB array when the
        // effective transform is a no-op; this matters for multi-megapixel
        // RAW frames on memory-constrained phones.
        val identityMatrix = transform == null || transform == IDENTITY_MATRIX
        if (redScale == 1f && blueScale == 1f && identityMatrix) return image

        val output = FloatArray(image.pixels.size)

        if (transform == null) {
            // Keep the no-matrix path branch-free inside the pixel loop.
            var index = 0
            while (index < image.pixels.size) {
                output[index] = image.pixels[index] * redScale
                output[index + 1] = image.pixels[index + 1]
                output[index + 2] = image.pixels[index + 2] * blueScale
                index += 3
            }
        } else {
            // Hoist the matrix coefficients and WB scales out of the hot loop.
            val m0 = transform[0]
            val m1 = transform[1]
            val m2 = transform[2]
            val m3 = transform[3]
            val m4 = transform[4]
            val m5 = transform[5]
            val m6 = transform[6]
            val m7 = transform[7]
            val m8 = transform[8]
            var index = 0
            while (index < image.pixels.size) {
                val red = image.pixels[index] * redScale
                val green = image.pixels[index + 1]
                val blue = image.pixels[index + 2] * blueScale
                output[index] = m0 * red + m1 * green + m2 * blue
                output[index + 1] = m3 * red + m4 * green + m5 * blue
                output[index + 2] = m6 * red + m7 * green + m8 * blue
                index += 3
            }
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
