package com.fusioncam

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Conservative, single-frame enhancement for ordinary CameraX JPEG photos.
 *
 * This is deliberately not presented as HDR or clipped-highlight recovery:
 * those require additional source information or multiple exposures. Processing
 * is row-streamed so the 12.5 MP Galaxy A54 image does not need a second
 * full-resolution IntArray alongside its bitmap.
 */
internal object GeneralPhotoProcessor {
    private const val MAX_PROCESSING_PIXELS = 16_000_000L
    private const val DEFAULT_JPEG_OUTPUT_QUALITY = 98
    private const val CHROMA_DENOISE_BLEND = 0.12f
    private const val CHROMA_DETAIL_DENOISE_BLEND = 0.025f
    private const val CHROMA_SIMILARITY_THRESHOLD = 22f
    private const val SHARPEN_THRESHOLD = 3.5f
    private const val MAX_SHARPEN_AMOUNT = 0.18f

    private val preservedExifTags = arrayOf(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_IMAGE_DESCRIPTION,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP
    )

    /**
     * Enhances an app-owned staging JPEG in place. The original file is only
     * replaced after decode, processing, JPEG encoding and EXIF copying succeed.
     */
    fun processFileInPlace(
        source: File,
        cacheDir: File,
        outputQuality: Int = DEFAULT_JPEG_OUTPUT_QUALITY
    ): Boolean {
        if (!source.isFile || source.length() <= 0L) return false
        val token = UUID.randomUUID().toString()
        val rendered = File(cacheDir, "fusioncam-render-$token.jpg")
        val staged = File(source.parentFile, ".${source.name}-$token.tmp")
        val backup = File(source.parentFile, ".${source.name}-$token.bak")
        return try {
            if (!renderEnhancedJpeg(source, rendered, normalizeJpegQuality(outputQuality))) return false
            rendered.copyTo(staged, overwrite = true)
            if (!source.renameTo(backup)) return false
            if (!staged.renameTo(source)) {
                backup.renameTo(source)
                return false
            }
            backup.delete()
            true
        } catch (_: Exception) {
            if (!source.exists() && backup.exists()) backup.renameTo(source)
            false
        } catch (_: OutOfMemoryError) {
            if (!source.exists() && backup.exists()) backup.renameTo(source)
            false
        } finally {
            rendered.delete()
            staged.delete()
            if (source.exists()) backup.delete()
        }
    }

    /**
     * Processes a MediaStore JPEG through private temporary files. If writing
     * the replacement fails, it attempts to restore the untouched original.
     */
    fun processUriInPlace(
        resolver: ContentResolver,
        uri: Uri,
        cacheDir: File,
        outputQuality: Int = DEFAULT_JPEG_OUTPUT_QUALITY
    ): Boolean {
        val token = UUID.randomUUID().toString()
        val original = File(cacheDir, "fusioncam-original-$token.jpg")
        val rendered = File(cacheDir, "fusioncam-render-$token.jpg")
        val backup = File(cacheDir, "fusioncam-backup-$token.jpg")
        return try {
            val input = resolver.openInputStream(uri) ?: return false
            input.use { stream -> original.outputStream().use { stream.copyTo(it) } }
            if (!renderEnhancedJpeg(original, rendered, normalizeJpegQuality(outputQuality))) return false
            original.copyTo(backup, overwrite = true)
            try {
                val copiedBytes = resolver.openOutputStream(uri, "wt")?.use { destination ->
                    rendered.inputStream().use { source -> source.copyTo(destination) }
                } ?: throw java.io.IOException("Could not open the photo replacement stream.")
                val reportedBytes = resolver.openAssetFileDescriptor(uri, "r")
                    ?.use { descriptor -> descriptor.length } ?: -1L
                if (!isVerifiedCaptureCopy(copiedBytes, rendered.length(), reportedBytes)) {
                    throw java.io.IOException("The enhanced photo replacement was incomplete.")
                }
                true
            } catch (_: Exception) {
                // Best-effort rollback protects the captured JPEG on provider errors.
                runCatching {
                    resolver.openOutputStream(uri, "wt")?.use { stream ->
                        backup.inputStream().use { it.copyTo(stream) }
                    }
                }
                false
            }
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            false
        } finally {
            original.delete()
            rendered.delete()
            backup.delete()
        }
    }

    private fun renderEnhancedJpeg(source: File, destination: File, outputQuality: Int): Boolean {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
            inScaled = false
        }
        val bitmap = BitmapFactory.decodeFile(source.absolutePath, options) ?: return false
        try {
            val pixelCount = bitmap.width.toLong() * bitmap.height.toLong()
            if (!bitmap.isMutable || pixelCount <= 0L || pixelCount > MAX_PROCESSING_PIXELS) return false

            enhanceBitmapRows(bitmap)
            FileOutputStream(destination).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, outputQuality, output)) return false
                output.fd.sync()
            }
            copyExif(source, destination)
            return destination.isFile && destination.length() > 0L
        } finally {
            bitmap.recycle()
        }
    }

    private fun copyExif(source: File, destination: File) {
        val original = ExifInterface(source)
        val enhanced = ExifInterface(destination)
        preservedExifTags.forEach { tag ->
            original.getAttribute(tag)?.let { enhanced.setAttribute(tag, it) }
        }
        enhanced.saveAttributes()
    }

    /**
     * Four reusable scanlines are enough for the cross-shaped neighbourhood.
     * Source rows are retained until their neighbours have been processed.
     */
    private fun enhanceBitmapRows(bitmap: Bitmap) {
        val width = bitmap.width
        val height = bitmap.height
        var previous = IntArray(width)
        var current = IntArray(width)
        var next = IntArray(width)
        val output = IntArray(width)

        bitmap.getPixels(current, 0, width, 0, 0, width, 1)
        current.copyInto(previous)
        if (height > 1) {
            bitmap.getPixels(next, 0, width, 0, 1, width, 1)
        } else {
            current.copyInto(next)
        }

        var y = 0
        while (y < height) {
            for (x in 0 until width) {
                val left = current[max(0, x - 1)]
                val right = current[min(width - 1, x + 1)]
                output[x] = enhancePixel(
                    current[x], left, right, previous[x], next[x],
                    previous[max(0, x - 1)], previous[min(width - 1, x + 1)],
                    next[max(0, x - 1)], next[min(width - 1, x + 1)]
                )
            }
            bitmap.setPixels(output, 0, width, 0, y, width, 1)

            val reusable = previous
            previous = current
            current = next
            next = reusable
            y++
            if (y + 1 < height) {
                bitmap.getPixels(next, 0, width, 0, y + 1, width, 1)
            } else {
                current.copyInto(next)
            }
        }
    }

    internal fun enhancePixelForTest(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int = above,
        upperRight: Int = above,
        lowerLeft: Int = below,
        lowerRight: Int = below
    ): Int = enhancePixel(
        center, left, right, above, below,
        upperLeft, upperRight, lowerLeft, lowerRight
    )

    private fun enhancePixel(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int = above,
        upperRight: Int = above,
        lowerLeft: Int = below,
        lowerRight: Int = below
    ): Int {
        val red = (center ushr 16) and 0xff
        val green = (center ushr 8) and 0xff
        val blue = center and 0xff
        val centerY = luminance(red, green, blue)

        var chromaRedSum = (red - centerY)
        var chromaGreenSum = (green - centerY)
        var chromaBlueSum = (blue - centerY)
        var similarCount = 1

        val leftY = luminanceOf(left)
        if (abs(leftY - centerY) <= CHROMA_SIMILARITY_THRESHOLD) {
            chromaRedSum += component(left, 16) - leftY
            chromaGreenSum += component(left, 8) - leftY
            chromaBlueSum += (left and 0xff) - leftY
            similarCount++
        }
        val rightY = luminanceOf(right)
        if (abs(rightY - centerY) <= CHROMA_SIMILARITY_THRESHOLD) {
            chromaRedSum += component(right, 16) - rightY
            chromaGreenSum += component(right, 8) - rightY
            chromaBlueSum += (right and 0xff) - rightY
            similarCount++
        }
        val aboveY = luminanceOf(above)
        if (abs(aboveY - centerY) <= CHROMA_SIMILARITY_THRESHOLD) {
            chromaRedSum += component(above, 16) - aboveY
            chromaGreenSum += component(above, 8) - aboveY
            chromaBlueSum += (above and 0xff) - aboveY
            similarCount++
        }
        val belowY = luminanceOf(below)
        if (abs(belowY - centerY) <= CHROMA_SIMILARITY_THRESHOLD) {
            chromaRedSum += component(below, 16) - belowY
            chromaGreenSum += component(below, 8) - belowY
            chromaBlueSum += (below and 0xff) - belowY
            similarCount++
        }

        val profile = ColorRegionAnalyzer.processingProfile(
            center, left, right, above, below,
            upperLeft, upperRight, lowerLeft, lowerRight
        )
        val region = profile and 0x3
        val texture = (profile ushr 2) and 0x3
        val regionConfidence = ((profile ushr 4) and 0xf) / 15f
        // Fade regional adjustments by confidence so classification boundaries
        // do not become visible as abrupt changes in colour or detail.
        val targetBlend = when (region) {
            1 -> 0.045f
            2 -> 0.085f
            3 -> 0.10f
            else -> CHROMA_DENOISE_BLEND
        }
        val regionalBlend = CHROMA_DENOISE_BLEND +
            (targetBlend - CHROMA_DENOISE_BLEND) * regionConfidence
        // Repeated chroma structure can be real fabric/foliage/material detail
        // even when neighbouring pixels have almost identical luminance. Keep
        // the denoiser's blend very low there instead of washing out that colour.
        val blend = if (profile and ColorRegionAnalyzer.CHROMA_TEXTURE_FLAG != 0) {
            min(regionalBlend, CHROMA_DETAIL_DENOISE_BLEND)
        } else {
            regionalBlend
        }
        val chromaRed = (red - centerY) +
            (chromaRedSum / similarCount - (red - centerY)) * blend
        val chromaGreen = (green - centerY) +
            (chromaGreenSum / similarCount - (green - centerY)) * blend
        val chromaBlue = (blue - centerY) +
            (chromaBlueSum / similarCount - (blue - centerY)) * blend

        // A restrained luma unsharp mask only acts on contrast transitions;
        // low-amplitude changes are left alone to avoid emphasizing fine noise.
        val neighbourAverage = (leftY + rightY + aboveY + belowY) * 0.25f
        val detail = centerY - neighbourAverage
        val targetSharpenLimit = when (region) {
            1 -> 0.07f
            2 -> 0.16f
            3 -> 0.06f
            else -> MAX_SHARPEN_AMOUNT
        }
        val regionSharpenLimit = MAX_SHARPEN_AMOUNT +
            (targetSharpenLimit - MAX_SHARPEN_AMOUNT) * regionConfidence
        val textureScale = when (texture) {
            0 -> 0.35f
            1 -> 0.72f
            else -> 1f
        }
        val sharpenAmount = ((abs(detail) - SHARPEN_THRESHOLD) / 22f)
            .coerceIn(0f, 1f) * regionSharpenLimit * textureScale
        val sharpenedY = centerY + detail * sharpenAmount

        // Very mild toe/contrast shaping. This cannot recreate clipped detail;
        // it only makes the already-rendered JPEG a little less flat.
        val normalized = (sharpenedY / 255f).coerceIn(0f, 1f)
        val contrasted = (sharpenedY - 128f) * 1.025f + 128f
        val shadowLift = 2.2f * (1f - normalized) * (1f - normalized)
        val highlightShoulder = 2.0f * normalized * normalized * normalized * (1f - normalized)
        val outputY = (contrasted + shadowLift - highlightShoulder).coerceIn(0f, 255f)

        // Small saturation lift is applied to chroma, not to luminance.
        val saturation = 1.035f
        val outRed = (outputY + chromaRed * saturation).coerceIn(0f, 255f).toInt()
        val outGreen = (outputY + chromaGreen * saturation).coerceIn(0f, 255f).toInt()
        val outBlue = (outputY + chromaBlue * saturation).coerceIn(0f, 255f).toInt()
        return (center and -0x1000000) or (outRed shl 16) or (outGreen shl 8) or outBlue
    }

    internal fun normalizeJpegQuality(requestedQuality: Int): Int =
        requestedQuality.coerceIn(1, 100)

    private fun component(pixel: Int, shift: Int) = (pixel ushr shift) and 0xff

    private fun luminanceOf(pixel: Int): Float =
        luminance(component(pixel, 16), component(pixel, 8), pixel and 0xff)

    private fun luminance(red: Int, green: Int, blue: Int): Float =
        red * 0.2126f + green * 0.7152f + blue * 0.0722f
}
