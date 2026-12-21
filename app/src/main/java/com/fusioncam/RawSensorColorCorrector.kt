package com.fusioncam

/**
 * Applies the per-frame Camera2 3x3 colour-correction transform to linear RGB.
 *
 * The matrix is stored row-major and multiplies column RGB vectors. Output is
 * deliberately not clipped so highlight headroom survives for later tone mapping.
 */
internal object RawSensorColorCorrector {
    fun apply(
        image: RawSensorDemosaicer.RgbImage,
        rowMajorTransform: List<Float>
    ): RawSensorDemosaicer.RgbImage {
        require(rowMajorTransform.size == 9) {
            "Camera2 colour correction requires exactly nine matrix elements."
        }
        require(rowMajorTransform.all { it.isFinite() }) {
            "Camera2 colour correction matrix must contain finite values."
        }

        val m = rowMajorTransform
        val corrected = FloatArray(image.pixels.size)
        var index = 0
        while (index < image.pixels.size) {
            val red = image.pixels[index]
            val green = image.pixels[index + 1]
            val blue = image.pixels[index + 2]
            corrected[index] = m[0] * red + m[1] * green + m[2] * blue
            corrected[index + 1] = m[3] * red + m[4] * green + m[5] * blue
            corrected[index + 2] = m[6] * red + m[7] * green + m[8] * blue
            index += 3
        }
        return RawSensorDemosaicer.RgbImage(image.width, image.height, corrected)
    }

    /** Uses only the transform captured with this exact sensor frame. */
    fun applyIfAvailable(
        image: RawSensorDemosaicer.RgbImage,
        metadata: RawCaptureMetadata?
    ): RawSensorDemosaicer.RgbImage =
        metadata?.colorCorrectionTransform
            ?.takeIf { it.size == 9 && it.all(Float::isFinite) }
            ?.let { apply(image, it) }
            ?: image
}
