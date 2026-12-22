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
        require(plane.pixelStride >= 2) {
            "RAW_SENSOR pixel stride must contain a 16-bit sample."
        }
        require(plane.rowStride >= image.width.toLong() * plane.pixelStride) {
            "RAW_SENSOR row stride is smaller than its pixel data."
        }
        val minimumBufferBytes =
            plane.rowStride.toLong() * (image.height - 1L) +
                (image.width - 1L) * plane.pixelStride + 2L
        require(plane.buffer.remaining().toLong() >= minimumBufferBytes) {
            "RAW_SENSOR plane buffer is shorter than its final pixel."
        }
    }

    fun copyToFrame(
        image: Image,
        sensorFormat: RawSensorFormat,
        captureMetadata: RawCaptureMetadata? = null
    ): RawVideoFrameBuffer.Frame {
        validateImage(image, sensorFormat)
        val plane = image.planes.single()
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
