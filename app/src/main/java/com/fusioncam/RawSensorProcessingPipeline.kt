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
    // Streaming demosaic avoids the former full-frame FloatArray. The budget
    // covers staged RAW bytes, final ARGB pixels, the five-row mosaic cache,
    // and one reusable RGB row. Keep a pixel ceiling as a second guard.
    internal const val MAX_PROCESSING_PIXELS = 12_000_000L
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
        val rgbRowBytes = width.toLong() * 3L * Float.SIZE_BYTES
        val argbBytes = pixels * Int.SIZE_BYTES
        val rowCacheBytes = width.toLong() * rowCacheHeight * Float.SIZE_BYTES
        val fixedAndInputBytes = inputBytes.toLong()
        // The pixel budget above makes the following products safely fit Long.
        return rgbRowBytes + argbBytes + rowCacheBytes + fixedAndInputBytes
    }

    /** Rejects an input before a full-size RAW copy or output allocation. */
    internal fun requireFrameWithinProcessingBudget(
        width: Int,
        height: Int,
        inputBytes: Int
    ) {
        val estimatedBytes = estimatePeakWorkingSetBytes(width, height, inputBytes)
        require(estimatedBytes <= MAX_ESTIMATED_WORKING_SET_BYTES) {
            "RAW frame exceeds the safe still-processing memory budget of " +
                "$MAX_ESTIMATED_WORKING_SET_BYTES bytes."
        }
    }

    /**
     * Estimates the thumbnail path's peak working set without charging it for
     * a full-resolution ARGB output that the thumbnail renderer never creates.
     * The source mosaic row cache and reusable RGB row are still full width.
     */
    internal fun estimateThumbnailWorkingSetBytes(
        width: Int,
        height: Int,
        inputBytes: Int,
        maxDimension: Int
    ): Long {
        if (width <= 0 || height <= 0 || inputBytes < 0 || maxDimension <= 0) {
            return Long.MAX_VALUE
        }
        val sourcePixels = width.toLong() * height.toLong()
        if (sourcePixels > MAX_PROCESSING_PIXELS) return Long.MAX_VALUE
        val scale = minOf(
            1.0,
            maxDimension.toDouble() / maxOf(width, height).toDouble()
        )
        val outputWidth = (width * scale).toInt().coerceAtLeast(1)
        val outputHeight = (height * scale).toInt().coerceAtLeast(1)
        val outputPixels = outputWidth.toLong() * outputHeight.toLong()
        val rowCacheBytes = width.toLong() * minOf(height, 5).toLong() * Float.SIZE_BYTES
        val rgbRowBytes = width.toLong() * 3L * Float.SIZE_BYTES
        val thumbnailBytes = outputPixels * Int.SIZE_BYTES
        return inputBytes.toLong() + rowCacheBytes + rgbRowBytes + thumbnailBytes
    }

    /** Rejects a thumbnail before allocating its output pixel array. */
    internal fun requireThumbnailWithinProcessingBudget(
        width: Int,
        height: Int,
        inputBytes: Int,
        maxDimension: Int
    ) {
        val estimatedBytes = estimateThumbnailWorkingSetBytes(
            width, height, inputBytes, maxDimension
        )
        require(estimatedBytes <= MAX_ESTIMATED_WORKING_SET_BYTES) {
            "RAW thumbnail exceeds the safe processing memory budget of " +
                "$MAX_ESTIMATED_WORKING_SET_BYTES bytes."
        }
    }

    /**
     * Develops a bounded-size display image from a staged RAW frame.
     *
     * Uses the same calibration and colour pipeline as full-resolution output,
     * but writes only the requested thumbnail pixels. This is intended for
     * gallery/preview use and never replaces the original DNG capture.
     */
    fun renderThumbnailArgb(
        frame: RawVideoFrameBuffer.Frame,
        maxDimension: Int = 2048,
        exposureCompensationEv: Float = 0f
    ): RawSensorDisplayRenderer.RenderedImage {
        require(frame.width > 0 && frame.height > 0) {
            "RAW frame dimensions are missing."
        }
        val pixelCount = frame.width.toLong() * frame.height.toLong()
        require(pixelCount <= MAX_PROCESSING_PIXELS) {
            "RAW frame exceeds the safe still-processing limit of $MAX_PROCESSING_PIXELS pixels."
        }
        requireThumbnailWithinProcessingBudget(
            frame.width, frame.height, frame.data.size, maxDimension
        )
        val demosaicer = RawSensorDemosaicer(RawSensorMosaicReader(frame))
        return RawSensorDisplayRenderer.renderThumbnail(
            demosaicer,
            maxDimension,
            exposureCompensationEv,
            frame.captureMetadata
        )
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
        requireFrameWithinProcessingBudget(frame.width, frame.height, frame.data.size)
        val mosaic = RawSensorMosaicReader(frame)
        val demosaicer = RawSensorDemosaicer(mosaic)
        // Demosaic and colour-correct one row at a time. This removes the
        // full-frame FloatArray intermediate and permits higher-resolution
        // RAW still processing within the same bounded working-set budget.
        return RawSensorDisplayRenderer.renderArgb(
            demosaicer,
            exposureCompensationEv,
            frame.captureMetadata
        )
    }
}
