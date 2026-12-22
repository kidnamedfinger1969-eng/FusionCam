package com.fusioncam

/**
 * Fuses per-frame white balance and colour correction into one linear-RGB pass.
 *
 * [transformFor] also exposes the compact coefficients to the display renderer,
 * allowing the normal RAW preview path to apply colour correction directly
 * while writing ARGB pixels instead of allocating another full-frame FloatArray.
 */
internal object RawSensorLinearColorPipeline {
    internal data class Transform(
        val redScale: Float,
        val blueScale: Float,
        /** Row-major 3x3 matrix, or null when no usable matrix was supplied. */
        val matrix: FloatArray?
    )

    fun transformFor(metadata: RawCaptureMetadata?): Transform? {
        val gains = metadata?.colorCorrectionGains?.takeIf(::hasUsableGains)
        val matrixValues = metadata?.colorCorrectionTransform
            ?.takeIf(::hasUsableColorMatrix)
        val greenGain = gains?.let { it[1] * 0.5f + it[2] * 0.5f } ?: 1f
        val redScale = gains?.let { it[0] / greenGain } ?: 1f
        val blueScale = gains?.let { it[3] / greenGain } ?: 1f
        val matrix = matrixValues?.toFloatArray()
        val identity = matrix == null || matrix.contentEquals(IDENTITY_MATRIX)
        if (redScale == 1f && blueScale == 1f && identity) return null
        return Transform(redScale, blueScale, matrix)
    }

    fun applyIfAvailable(
        image: RawSensorDemosaicer.RgbImage,
        metadata: RawCaptureMetadata?
    ): RawSensorDemosaicer.RgbImage {
        val transform = transformFor(metadata) ?: return image
        val output = FloatArray(image.pixels.size)
        val matrix = transform.matrix
        var index = 0
        if (matrix == null) {
            while (index < image.pixels.size) {
                output[index] = image.pixels[index] * transform.redScale
                output[index + 1] = image.pixels[index + 1]
                output[index + 2] = image.pixels[index + 2] * transform.blueScale
                index += 3
            }
        } else {
            val m0 = matrix[0]; val m1 = matrix[1]; val m2 = matrix[2]
            val m3 = matrix[3]; val m4 = matrix[4]; val m5 = matrix[5]
            val m6 = matrix[6]; val m7 = matrix[7]; val m8 = matrix[8]
            while (index < image.pixels.size) {
                val red = image.pixels[index] * transform.redScale
                val green = image.pixels[index + 1]
                val blue = image.pixels[index + 2] * transform.blueScale
                output[index] = m0 * red + m1 * green + m2 * blue
                output[index + 1] = m3 * red + m4 * green + m5 * blue
                output[index + 2] = m6 * red + m7 * green + m8 * blue
                index += 3
            }
        }
        return RawSensorDemosaicer.RgbImage(image.width, image.height, output)
    }

    /**
     * A finite but singular HAL matrix collapses one or more colour dimensions
     * and can turn an otherwise valid RAW image black or monochrome. Normalize
     * before taking the determinant so large finite coefficients cannot
     * overflow the validation math.
     */
    private fun hasUsableColorMatrix(values: List<Float>): Boolean {
        if (values.size != 9 || values.any { !it.isFinite() }) return false
        val scale = values.maxOf { kotlin.math.abs(it) }
        if (scale == 0f || !scale.isFinite()) return false
        val a = values[0] / scale
        val b = values[1] / scale
        val c = values[2] / scale
        val d = values[3] / scale
        val e = values[4] / scale
        val f = values[5] / scale
        val g = values[6] / scale
        val h = values[7] / scale
        val i = values[8] / scale
        val determinant = a * (e * i - f * h) -
            b * (d * i - f * g) +
            c * (d * h - e * g)
        return determinant.isFinite() && kotlin.math.abs(determinant) > 1e-8f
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

    private val IDENTITY_MATRIX = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )
}
