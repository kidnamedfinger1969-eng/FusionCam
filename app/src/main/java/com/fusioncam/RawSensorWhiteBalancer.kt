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

        // Halve before adding so two large but finite green gains cannot
        // overflow while calculating their average.
        val greenGain = camera2Gains[1] * 0.5f + camera2Gains[2] * 0.5f
        require(greenGain.isFinite() && greenGain > 0f) {
            "Average green white-balance gain is invalid."
        }
        val redScale = camera2Gains[0] / greenGain
        val blueScale = camera2Gains[3] / greenGain
        require(
            redScale.isFinite() && redScale >= java.lang.Float.MIN_NORMAL &&
                blueScale.isFinite() && blueScale >= java.lang.Float.MIN_NORMAL
        ) {
            "Normalized white-balance gains are outside the supported numeric range."
        }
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
            ?.takeIf(::hasUsableGains)
            ?.let { apply(image, it) }
            ?: image

    /** Malformed optional HAL metadata must not abort the still-image pipeline. */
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
