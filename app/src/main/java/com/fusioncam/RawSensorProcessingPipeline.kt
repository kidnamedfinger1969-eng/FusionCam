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
    // Includes the already-staged RAW bytes, interleaved float RGB output,
    // final ARGB output, and the demosaicer's five-row float cache.
    internal const val MAX_ESTIMATED_WORKING_SET_BYTES = 96L * 1024L * 1024L

    /**
     * Conservative peak-memory estimate for the CPU still-processing path.
     * Returns Long.MAX_VALUE for invalid dimensions or arithmetic overflow.
     */
    internal fun estimatePeakWorkingSetBytes(
        width: Int,
        height: Int,
        inputBytes: Int
    ): Long {
        if (width <= 0 || height <= 0 || inputBytes < 0) return Long.MAX_VALUE
        val pixels = width.toLong() * height.toLong()
        if (pixels > MAX_PROCESSING_PIXELS) return Long.MAX_VALUE
        val rowCacheHeight = minOf(height, 5).toLong()
        val rgbBytes = pixels * 3L * Float.SIZE_BYTES
        val argbBytes = pixels * Int.SIZE_BYTES
        val rowCacheBytes = width.toLong() * rowCacheHeight * Float.SIZE_BYTES
        val fixedAndInputBytes = inputBytes.toLong()
        // The pixel budget above makes the following products safely fit Long.
        return rgbBytes + argbBytes + rowCacheBytes + fixedAndInputBytes
    }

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
        val estimatedBytes = estimatePeakWorkingSetBytes(
            frame.width,
            frame.height,
            frame.data.size
        )
        require(estimatedBytes <= MAX_ESTIMATED_WORKING_SET_BYTES) {
            "RAW frame exceeds the safe still-processing memory budget of " +
                "$MAX_ESTIMATED_WORKING_SET_BYTES bytes."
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
