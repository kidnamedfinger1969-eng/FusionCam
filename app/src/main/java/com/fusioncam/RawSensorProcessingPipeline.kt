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
    fun renderDisplayArgb(
        frame: RawVideoFrameBuffer.Frame,
        exposureCompensationEv: Float = 0f
    ): IntArray {
        val mosaic = RawSensorMosaicReader(frame)
        val linearRgb = RawSensorDemosaicer(mosaic).demosaic()
        val whiteBalanced = RawSensorWhiteBalancer.applyIfAvailable(
            linearRgb,
            frame.captureMetadata
        )
        val colourCorrected = RawSensorColorCorrector.applyIfAvailable(
            whiteBalanced,
            frame.captureMetadata
        )
        return RawSensorDisplayRenderer.renderArgb(
            colourCorrected,
            exposureCompensationEv
        )
    }
}
