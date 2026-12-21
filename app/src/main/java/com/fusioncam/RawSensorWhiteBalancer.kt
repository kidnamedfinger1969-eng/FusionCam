package com.fusioncam

/**
 * Applies Camera2 per-frame white-balance gains to linear demosaiced RGB.
 *
 * Camera2 reports gains in R, G_even, G_odd, B order. The two green gains
 * are averaged for the single reconstructed green channel. Gains are
 * normalized against green so neutral green remains unchanged. Values are
 * intentionally not clipped: later colour/tone stages need highlight
 * headroom and should decide when clipping is appropriate.
 */
internal object RawSensorWhiteBalancer {
    fun apply(
        image: RawSensorDemosaicer.RgbImage,
        camera2Gains: List<Float>
    ): RawSensorDemosaicer.RgbImage {
        require(camera2Gains.size == 4) {
            "Camera2 white balance requires R, G_even, G_odd and B gains."
        }
        require(camera2Gains.all { it.isFinite() && it > 0f }) {
            "Camera2 white-balance gains must be finite and greater than zero."
        }

        val greenGain = (camera2Gains[1] + camera2Gains[2]) * 0.5f
        require(greenGain.isFinite() && greenGain > 0f) {
            "Average green white-balance gain is invalid."
        }
        val redScale = camera2Gains[0] / greenGain
        val blueScale = camera2Gains[3] / greenGain
        val balanced = image.pixels.copyOf()

        var index = 0
        while (index < balanced.size) {
            balanced[index] *= redScale
            // Green is the reference channel and remains unchanged.
            balanced[index + 2] *= blueScale
            index += 3
        }
        return RawSensorDemosaicer.RgbImage(image.width, image.height, balanced)
    }

    /** Uses the gains captured with this exact frame, if the HAL supplied them. */
    fun applyIfAvailable(
        image: RawSensorDemosaicer.RgbImage,
        metadata: RawCaptureMetadata?
    ): RawSensorDemosaicer.RgbImage =
        metadata?.colorCorrectionGains
            ?.takeIf { it.size == 4 }
            ?.let { apply(image, it) }
            ?: image
}
