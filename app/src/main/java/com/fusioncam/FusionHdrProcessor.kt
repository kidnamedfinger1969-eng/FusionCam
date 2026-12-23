package com.fusioncam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * First on-device implementation of FusionCam's custom exposure-fusion engine.
 * It registers the bracket frames with a translation search, suppresses likely
 * moving-object samples, and merges well-exposed detail.
 *
 * This initial pass uses a bounded working resolution to protect memory and
 * thermals. Full-resolution tiled fusion is a later optimization; source files
 * are never replaced unless the complete output has been encoded successfully.
 */
internal object FusionHdrProcessor {
    private const val MAX_WORKING_PIXELS = 5_000_000L
    private const val JPEG_QUALITY = 97
    private const val ALIGNMENT_RADIUS = 14
    private const val ALIGNMENT_MIN_STRIDE = 12

    private data class Shift(val x: Int, val y: Int)

    /** Frames must be ordered centre, under-exposed, over-exposed. */
    fun fuseFiles(
        frames: List<File>,
        destination: File,
        cacheDir: File,
        underOffsetEv: Float = -1f,
        overOffsetEv: Float = 1f
    ): Boolean {
        if (frames.size != 3 || frames.any { !it.isFile || it.length() <= 0L }) return false
        val token = UUID.randomUUID().toString()
        val rendered = File(cacheDir, "fusioncam-hdr-$token.jpg")
        val staged = File(destination.parentFile, "." + destination.name + "-" + token + ".tmp")
        val backup = File(destination.parentFile, "." + destination.name + "-" + token + ".bak")
        val bitmaps = ArrayList<Bitmap>(3)
        return try {
            frames.forEach { file ->
                val decoded = decodeWorkingBitmap(file) ?: return false
                val reference = bitmaps.firstOrNull()
                val normalized = if (reference != null &&
                    (decoded.width != reference.width || decoded.height != reference.height)
                ) {
                    Bitmap.createScaledBitmap(decoded, reference.width, reference.height, true)
                        .also { if (it !== decoded) decoded.recycle() }
                } else decoded
                bitmaps += normalized
            }
            if (bitmaps.any { it.isRecycled } || bitmaps.map { it.width to it.height }.distinct().size != 1) {
                return false
            }

            val centre = bitmaps[0]
            val under = bitmaps[1]
            val over = bitmaps[2]
            val underShift = estimateTranslation(centre, under)
            val overShift = estimateTranslation(centre, over)
            val output = Bitmap.createBitmap(centre.width, centre.height, Bitmap.Config.ARGB_8888)
            try {
                fuseRows(centre, under, over, output, underShift, overShift, underOffsetEv, overOffsetEv)
                FileOutputStream(rendered).use { stream ->
                    if (!output.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)) return false
                    stream.fd.sync()
                }
            } finally {
                output.recycle()
            }
            copyExif(frames.first(), rendered)
            if (!rendered.isFile || rendered.length() <= 0L) return false

            if (!destination.parentFile.exists() && !destination.parentFile.mkdirs()) return false
            rendered.copyTo(staged, overwrite = true)
            if (destination.exists() && !destination.renameTo(backup)) return false
            if (!staged.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                return false
            }
            backup.delete()
            true
        } catch (_: Exception) {
            if (!destination.exists() && backup.exists()) backup.renameTo(destination)
            false
        } catch (_: OutOfMemoryError) {
            if (!destination.exists() && backup.exists()) backup.renameTo(destination)
            false
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
            rendered.delete()
            staged.delete()
            if (destination.exists()) backup.delete()
        }
    }

    private fun decodeWorkingBitmap(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val pixelCount = bounds.outWidth.toLong() * bounds.outHeight.toLong()
        val scale = min(1.0, sqrt(MAX_WORKING_PIXELS.toDouble() / pixelCount))
        val targetWidth = max(1, (bounds.outWidth * scale).toInt())
        val targetHeight = max(1, (bounds.outHeight * scale).toInt())
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
                inSampleSize = 1
            }
        ) ?: return null
        if (decoded.width == targetWidth && decoded.height == targetHeight) return decoded
        return try {
            Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
        } finally {
            decoded.recycle()
        }
    }

    private fun estimateTranslation(reference: Bitmap, candidate: Bitmap): Shift {
        val width = reference.width
        val height = reference.height
        if (width < 64 || height < 64) return Shift(0, 0)
        val stride = max(ALIGNMENT_MIN_STRIDE, max(width, height) / 150)
        val margin = ALIGNMENT_RADIUS + stride
        var referenceMean = 0f
        var count = 0
        var y = margin
        while (y < height - margin) {
            var x = margin
            while (x < width - margin) {
                referenceMean += pixelLuma(reference.getPixel(x, y))
                count++
                x += stride
            }
            y += stride
        }
        if (count == 0) return Shift(0, 0)
        referenceMean /= count

        var best = Shift(0, 0)
        var bestError = Float.POSITIVE_INFINITY
        for (dy in -ALIGNMENT_RADIUS..ALIGNMENT_RADIUS step 2) {
            for (dx in -ALIGNMENT_RADIUS..ALIGNMENT_RADIUS step 2) {
                var candidateMean = 0f
                var samples = 0
                y = margin
                while (y < height - margin) {
                    var x = margin
                    while (x < width - margin) {
                        candidateMean += pixelLuma(candidate.getPixel(x + dx, y + dy))
                        samples++
                        x += stride
                    }
                    y += stride
                }
                if (samples == 0) continue
                candidateMean /= samples

                var error = 0f
                y = margin
                while (y < height - margin) {
                    var x = margin
                    while (x < width - margin) {
                        val a = pixelLuma(reference.getPixel(x, y)) / referenceMean.coerceAtLeast(0.01f)
                        val b = pixelLuma(candidate.getPixel(x + dx, y + dy)) / candidateMean.coerceAtLeast(0.01f)
                        error += abs(a - b)
                        x += stride
                    }
                    y += stride
                }
                error /= samples
                if (error < bestError) {
                    bestError = error
                    best = Shift(dx, dy)
                }
            }
        }
        return best
    }

    private fun fuseRows(
        centre: Bitmap,
        under: Bitmap,
        over: Bitmap,
        output: Bitmap,
        underShift: Shift,
        overShift: Shift,
        underOffsetEv: Float,
        overOffsetEv: Float
    ) {
        val width = centre.width
        val height = centre.height
        val centreRow = IntArray(width)
        val underRow = IntArray(width)
        val overRow = IntArray(width)
        val outputRow = IntArray(width)
        for (y in 0 until height) {
            centre.getPixels(centreRow, 0, width, 0, y, width, 1)
            val underY = y + underShift.y
            val overY = y + overShift.y
            if (underY in 0 until height) under.getPixels(underRow, 0, width, 0, underY, width, 1)
            if (overY in 0 until height) over.getPixels(overRow, 0, width, 0, overY, width, 1)
            for (x in 0 until width) {
                val underX = x + underShift.x
                val overX = x + overShift.x
                outputRow[x] = if (
                    underY in 0 until height && underX in 0 until width &&
                    overY in 0 until height && overX in 0 until width
                ) {
                    FusionHdrMath.fusePixel(
                        centreRow[x], underRow[underX], overRow[overX],
                        underOffsetEv, overOffsetEv
                    )
                } else centreRow[x]
            }
            output.setPixels(outputRow, 0, width, 0, y, width, 1)
        }
    }

    private fun pixelLuma(pixel: Int): Float =
        (((pixel ushr 16) and 0xff) * 0.2126f +
            ((pixel ushr 8) and 0xff) * 0.7152f +
            (pixel and 0xff) * 0.0722f) / 255f

    private fun copyExif(source: File, destination: File) {
        val original = ExifInterface(source)
        val output = ExifInterface(destination)
        val tags = arrayOf(
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP
        )
        tags.forEach { tag -> original.getAttribute(tag)?.let { output.setAttribute(tag, it) } }
        output.saveAttributes()
    }
}
