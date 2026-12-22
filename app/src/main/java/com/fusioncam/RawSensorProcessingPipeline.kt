package com.fusioncam

/**
 * Experimental still-frame processing chain for staged Camera2 RAW_SENSOR data.
 *
 * The stages remain separate and testable: mosaic calibration, Bayer
 * reconstruction, per-frame white balance, per-frame colour correction, and
 * display tone mapping. This utility does not own a camera, save a photo, or
 * replace the existing DNG + JPEG capture workflow.
 */
internal object RawSensorProcessingPipeline {
    // The full-resolution float RGB intermediate plus the final ARGB array
    // need roughly 16 bytes per pixel, excluding the input RAW frame and row
    // cache. Bound this experimental CPU path so a large sensor mode cannot
    // unexpectedly allocate hundreds of megabytes on the target phone.
    internal const val MAX_PROCESSING_PIXELS = 4_000_000L

    fun renderDisplayArgb(
        frame: RawVideoFrameBuffer.Frame,
        exposureCompensationEv: Float = 0f
    ): IntArray {
        require(frame.width > 0 && frame.height > 0) {
            "RAW frame dimensions are missing."
        }
        val pixelCount = frame.width.toLong() * frame.height.toLong()
        require(pixelCount <= MAX_PROCESSING_PIXELS) {
            "RAW frame exceeds the safe still-processing limit of $MAX_PROCESSING_PIXELS pixels."
        }
        val mosaic = RawSensorMosaicReader(frame)
        val linearRgb = RawSensorDemosaicer(mosaic).demosaic()
        // Apply white balance, the colour matrix, exposure and tone mapping
        // directly while producing ARGB output. Avoid a second full-frame
        // FloatArray: on a 4 MP frame that would otherwise cost another 48 MB.
        return RawSensorDisplayRenderer.renderArgb(
            linearRgb,
            exposureCompensationEv,
            frame.captureMetadata
        )
    }
}
