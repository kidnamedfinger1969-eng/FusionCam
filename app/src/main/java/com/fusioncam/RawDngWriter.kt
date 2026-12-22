package com.fusioncam

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.graphics.ImageFormat
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.media.Image
import java.io.IOException
import java.util.UUID

/**
 * Writes one genuine Camera2 RAW_SENSOR image as a DNG file.
 *
 * This is deliberately only the file-writing layer. A caller must obtain a
 * RAW_SENSOR Image and its matching CaptureResult from a Camera2 capture
 * session, and must call this off the main thread. This class does not open
 * the camera, create a capture session, or convert JPEG/HEIF into RAW.
 */
internal object RawDngWriter {

    /**
     * Saves [image] as a DNG in Pictures/FusionCam/RAW.
     *
     * The caller retains ownership of [image] and must close it after this
     * method returns. The CaptureResult must describe this exact RAW frame.
     *
     * @return the MediaStore URI for the saved DNG.
     * @throws IllegalArgumentException if the supplied image is not RAW_SENSOR.
     * @throws IOException if the DNG cannot be written or published.
     */
    @Throws(IOException::class)
    fun save(
        context: Context,
        characteristics: CameraCharacteristics,
        captureResult: CaptureResult,
        image: Image
    ): Uri {
        require(image.format == ImageFormat.RAW_SENSOR) {
            "DNG writer requires an ImageFormat.RAW_SENSOR image."
        }

        val resultTimestampNs = captureResult.get(CaptureResult.SENSOR_TIMESTAMP)
        if (!hasMatchingSensorTimestamp(image.timestamp, resultTimestampNs)) {
            throw IOException("RAW image and Camera2 capture metadata do not describe the same sensor frame.")
        }

        val rawPayloadBytes = image.planes.firstOrNull()?.buffer?.remaining() ?: 0
        if (!isNonEmptyCapturePayload(rawPayloadBytes)) {
            throw IOException("Camera returned an empty RAW image.")
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "FusionCam_RAW_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.dng")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FusionCam/RAW")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val creator = DngCreator(characteristics, captureResult)
        val resolver = context.contentResolver
        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("MediaStore could not create the DNG destination.")
        } catch (error: Exception) {
            creator.close()
            throw error
        }

        var published = false
        try {
            val output = resolver.openOutputStream(uri, "w")
                ?: throw IOException("Could not open the DNG destination.")
            output.use {
                creator.writeImage(it, image)
                it.flush()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                if (resolver.update(uri, publishValues, null, null) != 1) {
                    throw IOException("DNG was written but could not be published.")
                }
            }

            published = true
            return uri
        } finally {
            try {
                creator.close()
            } finally {
                if (!published) {
                    resolver.delete(uri, null, null)
                }
            }
        }
    }

    /**
     * Saves the JPEG companion from the exact same Camera2 exposure as the DNG.
     * The caller retains ownership of [image] and must close it.
     */
    @Throws(IOException::class)
    fun saveJpeg(context: Context, image: Image): Uri {
        require(image.format == ImageFormat.JPEG) {
            "JPEG companion writer requires an ImageFormat.JPEG image."
        }
        val jpegBytes = image.planes.firstOrNull()?.buffer?.let { buffer ->
            ByteArray(buffer.remaining()).also { buffer.get(it) }
        } ?: throw IOException("Camera returned an empty JPEG image.")
        if (!isNonEmptyCapturePayload(jpegBytes.size)) {
            throw IOException("Camera returned an empty JPEG image.")
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "FusionCam_RAW_Pair_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FusionCam/RAW+JPEG")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore could not create the companion JPEG destination.")
        var published = false
        try {
            val output = resolver.openOutputStream(uri, "w")
                ?: throw IOException("Could not open the companion JPEG destination.")
            output.use {
                it.write(jpegBytes)
                it.flush()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                if (resolver.update(uri, publishValues, null, null) != 1) {
                    throw IOException("JPEG was written but could not be published.")
                }
            }
            published = true
            return uri
        } finally {
            if (!published) resolver.delete(uri, null, null)
        }
    }

}

/** Reject empty camera payloads before creating a visible MediaStore item. */
internal fun isNonEmptyCapturePayload(byteCount: Int): Boolean = byteCount > 0

/**
 * DNG metadata is only valid when it belongs to the exact RAW image timestamp.
 * Zero/null timestamps are not usable for a reliable image/result association.
 */
internal fun hasMatchingSensorTimestamp(imageTimestampNs: Long, resultTimestampNs: Long?): Boolean =
    imageTimestampNs > 0L && resultTimestampNs != null &&
        resultTimestampNs > 0L && imageTimestampNs == resultTimestampNs

/**
 * A matched RAW/JPEG pair is valid only when both delivered images and the
 * completed capture result carry the same positive sensor timestamp.
 */
internal fun hasMatchingRawPairTimestamps(
    rawTimestampNs: Long,
    jpegTimestampNs: Long,
    resultTimestampNs: Long?
): Boolean =
    rawTimestampNs > 0L &&
        jpegTimestampNs > 0L &&
        resultTimestampNs != null &&
        resultTimestampNs > 0L &&
        rawTimestampNs == jpegTimestampNs &&
        rawTimestampNs == resultTimestampNs
