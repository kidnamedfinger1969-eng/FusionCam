package com.fusioncam

import android.content.ContentResolver
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.InputStream

/**
 * Exposure values read back from the saved still JPEG's EXIF metadata.
 *
 * These are the settings the camera actually used for the still capture, not
 * the continuously changing preview readout and not values inferred from UI
 * controls. This is especially useful for comparing flash captures across
 * different lighting conditions on devices with automatic exposure.
 */
internal data class StillCaptureExposure(
    val iso: Int?,
    val exposureTimeNs: Long?,
    val flashFired: Boolean?
) {
    fun format(): String {
        val details = buildList {
            CameraSensorReadout.formatShutterSpeed(exposureTimeNs)?.let { add(it) }
            iso?.takeIf { it > 0 }?.let { add("ISO $it") }
            add(
                when (flashFired) {
                    true -> "FLASH FIRED"
                    false -> "FLASH NOT FIRED"
                    null -> "FLASH STATE UNKNOWN"
                }
            )
        }
        return details.joinToString(" · ")
    }

    companion object {
        fun fromInputStream(input: InputStream): StillCaptureExposure {
            val exif = ExifInterface(input)
            val exposureSeconds = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                ?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 }
            val exposureTimeNs = exposureSeconds
                ?.let { (it * 1_000_000_000.0).toLong() }
                ?.takeIf { it > 0L }

            val iso = sequenceOf(
                ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                ExifInterface.TAG_ISO_SPEED_RATINGS
            ).mapNotNull { tag ->
                exif.getAttribute(tag)?.toIntOrNull()?.takeIf { it > 0 }
            }.firstOrNull()

            val flashFlags = exif.getAttributeInt(ExifInterface.TAG_FLASH, -1)
            val flashFired = if (flashFlags < 0) null else (flashFlags and 0x1) != 0
            return StillCaptureExposure(iso, exposureTimeNs, flashFired)
        }

        fun fromFile(file: File): StillCaptureExposure? {
            if (!file.isFile || file.length() <= 0L) return null
            return file.inputStream().buffered().use(::fromInputStream)
        }

        fun fromUri(resolver: ContentResolver, uri: Uri): StillCaptureExposure? {
            val input = resolver.openInputStream(uri) ?: return null
            return input.use(::fromInputStream)
        }
    }
}
