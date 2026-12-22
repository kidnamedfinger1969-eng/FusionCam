package com.fusioncam

import android.graphics.ImageFormat
import android.media.Image

/**
 * Copies one Camera2 RAW_SENSOR Image into the immutable-by-convention frame
 * representation consumed by FusionCam's experimental RAW processing chain.
 *
 * The Image remains owned by the camera callback and may be closed immediately
 * after this method returns. Capture metadata is attached only when its sensor
 * timestamp exactly matches the Image timestamp; callback order is never used
 * as a substitute for a timestamp match.
 */
internal object RawSensorImageAdapter {

    /** Metadata is accepted only for the exact positive sensor timestamp. */
    internal fun matchMetadata(
        imageTimestampNs: Long,
        metadata: RawCaptureMetadata?
    ): RawCaptureMetadata? = metadata?.takeIf {
        imageTimestampNs > 0L && it.sensorTimestampNs == imageTimestampNs
    }

    /**
     * Validates the camera buffer and its static sensor descriptor without
     * allocating a second full-resolution RAW payload. Useful before passing
     * the original Image to DngCreator, which must retain ownership of it.
     */
    fun validateImage(image: Image, sensorFormat: RawSensorFormat) {
        require(image.format == ImageFormat.RAW_SENSOR) {
            "Only Camera2 RAW_SENSOR images can be adapted."
        }
        require(image.width > 0 && image.height > 0) {
            "RAW image dimensions are missing."
        }
        require(sensorFormat.isStructurallyValid()) {
            "RAW sensor format metadata is invalid."
        }
        require(sensorFormat.rawOutputWidth == image.width &&
            sensorFormat.rawOutputHeight == image.height
        ) {
            "RAW image dimensions do not match the advertised sensor format."
        }
        require(image.planes.size == 1) {
            "RAW_SENSOR must contain exactly one mosaic plane."
        }
        val plane = image.planes.single()
        require(isValidRawPlaneLayout(
            image.width, image.height, plane.rowStride, plane.pixelStride,
            plane.buffer.remaining()
        )) {
            "RAW_SENSOR plane layout or buffer length is invalid."
        }
    }

    fun copyToFrame(
        image: Image,
        sensorFormat: RawSensorFormat,
        captureMetadata: RawCaptureMetadata? = null
    ): RawVideoFrameBuffer.Frame {
        validateImage(image, sensorFormat)
        val plane = image.planes.single()
        // Enforce the same processing budget before allocating a second,
        // full-resolution copy of the camera-owned RAW buffer.
        RawSensorProcessingPipeline.requireFrameWithinProcessingBudget(
            image.width, image.height, plane.buffer.remaining()
        )
        val source = plane.buffer.duplicate()
        val bytes = ByteArray(source.remaining())
        source.get(bytes)

        val matchedMetadata = matchMetadata(image.timestamp, captureMetadata)

        return RawVideoFrameBuffer.Frame(
            timestampNs = image.timestamp,
            data = bytes,
            width = image.width,
            height = image.height,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            captureMetadata = matchedMetadata,
            sensorFormat = sensorFormat
        )
    }
}


/**
 * Validates the last addressed 16-bit RAW sample using wide arithmetic.
 * The final row need not contain trailing padding, but every pixel must fit.
 */
internal fun isValidRawPlaneLayout(
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    bufferBytes: Int
): Boolean {
    if (width <= 0 || height <= 0 || rowStride <= 0 ||
        pixelStride < 2 || bufferBytes < 0
    ) return false
    // The last pixel in a row needs only its two sample bytes; requiring a
    // full pixelStride of trailing padding rejects valid Camera2 plane layouts.
    val minimumRowBytes = (width.toLong() - 1L) * pixelStride.toLong() + 2L
    if (rowStride.toLong() < minimumRowBytes) return false
    val finalPixelEnd = (height.toLong() - 1L) * rowStride.toLong() +
        minimumRowBytes
    return finalPixelEnd <= bufferBytes.toLong()
}
