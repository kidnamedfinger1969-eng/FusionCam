package com.fusioncam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * FusionCam's full-resolution custom exposure-fusion engine.
 *
 * Low-resolution thumbnails are used only to estimate global frame shifts.
 * The full-size inputs are then decoded in small horizontal regions and fused
 * into a native-resolution output bitmap, keeping memory use bounded on the
 * Galaxy A54 instead of allocating three full-resolution source bitmaps.
 */
internal object FusionHdrProcessor {
    private const val MAX_OUTPUT_PIXELS = 24_000_000L
    private const val ALIGNMENT_SEARCH_RADIUS = 7
    private const val ALIGNMENT_TARGET_LONG_EDGE = 1_000
    private const val TILE_HEIGHT = 96
    private const val REGION_PROFILE_BLOCK_SIZE = 16
    private const val JPEG_QUALITY = 97

    private data class Shift(val x: Float, val y: Float)

    /** Frames must be ordered centre, under-exposed, over-exposed. */
    fun fuseFiles(
        frames: List<File>,
        destination: File,
        cacheDir: File
    ): Boolean {
        if (frames.size != 3 || frames.any { !it.isFile || it.length() <= 0L }) return false
        val token = UUID.randomUUID().toString()
        val rendered = File(cacheDir, "fusioncam-hdr-" + token + ".jpg")
        val staged = File(destination.parentFile, "." + destination.name + "-" + token + ".tmp")
        val backup = File(destination.parentFile, "." + destination.name + "-" + token + ".bak")
        val decoders = ArrayList<BitmapRegionDecoder>(3)
        val thumbnails = ArrayList<Bitmap>(3)
        var output: Bitmap? = null
        return try {
            val exposures = frames.map { file ->
                StillCaptureExposure.fromFile(file) ?: return false
            }
            val calibration = FusionHdrMath.calibrateActualExposure(
                centre = exposures[0],
                under = exposures[1],
                over = exposures[2]
            ) ?: return false

            // Pixel arrays can have identical dimensions while their EXIF
            // display orientations differ if the phone rotates mid-bracket.
            val referenceOrientation = readOrientation(frames.first())
            if (frames.drop(1).any { readOrientation(it) != referenceOrientation }) {
                return false
            }

            frames.forEach { file ->
                val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false)
                    ?: return false
                decoders += decoder
            }
            val width = decoders.first().width
            val height = decoders.first().height
            if (width <= 0 || height <= 0 ||
                width.toLong() * height.toLong() > MAX_OUTPUT_PIXELS ||
                decoders.any { it.width != width || it.height != height }
            ) return false

            frames.forEach { file ->
                val thumbnail = decodeAlignmentThumbnail(file) ?: return false
                thumbnails += thumbnail
            }
            val centreThumbnail = thumbnails[0]
            // Fusion is useful only when both alternate frames can be
            // aligned confidently with the centre frame. A guessed zero shift
            // can create doubled edges when the phone moved between exposures.
            val underThumbShift = estimateTranslation(centreThumbnail, thumbnails[1])
                ?: return false
            val overThumbShift = estimateTranslation(centreThumbnail, thumbnails[2])
                ?: return false
            val underShift = Shift(
                underThumbShift.x * width.toFloat() / centreThumbnail.width,
                underThumbShift.y * height.toFloat() / centreThumbnail.height
            )
            val overShift = Shift(
                overThumbShift.x * width.toFloat() / centreThumbnail.width,
                overThumbShift.y * height.toFloat() / centreThumbnail.height
            )

            output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            fuseRegions(
                decoders[0], decoders[1], decoders[2], output!!,
                underShift, overShift,
                calibration.underNormalization, calibration.overNormalization
            )
            FileOutputStream(rendered).use { stream ->
                if (!output!!.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)) return false
                stream.fd.sync()
            }
            copyExif(frames.first(), rendered)
            if (!rendered.isFile || rendered.length() <= 0L) return false

            val parent = destination.parentFile ?: return false
            if (!parent.exists() && !parent.mkdirs()) return false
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
            output?.recycle()
            thumbnails.forEach { if (!it.isRecycled) it.recycle() }
            decoders.forEach { runCatching { it.recycle() } }
            rendered.delete()
            staged.delete()
            if (destination.exists()) backup.delete()
        }
    }

    private fun decodeAlignmentThumbnail(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= ALIGNMENT_TARGET_LONG_EDGE / 2 &&
            bounds.outHeight / (sampleSize * 2) >= ALIGNMENT_TARGET_LONG_EDGE / 3
        ) sampleSize *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
                inSampleSize = sampleSize
            }
        ) ?: return null
        val longEdge = max(decoded.width, decoded.height)
        if (longEdge <= ALIGNMENT_TARGET_LONG_EDGE) return decoded
        val ratio = ALIGNMENT_TARGET_LONG_EDGE.toFloat() / longEdge
        return try {
            Bitmap.createScaledBitmap(
                decoded,
                max(1, (decoded.width * ratio).toInt()),
                max(1, (decoded.height * ratio).toInt()),
                true
            )
        } finally {
            decoded.recycle()
        }
    }

    private fun estimateTranslation(reference: Bitmap, candidate: Bitmap): Shift? {
        if (reference.width != candidate.width || reference.height != candidate.height) {
            return null
        }
        val width = reference.width
        val height = reference.height
        if (width <= 0 || height <= 0 ||
            width.toLong() * height.toLong() > Int.MAX_VALUE
        ) return null

        // Read each thumbnail from Android Bitmap once. The search itself uses
        // compact primitive arrays, avoiding millions of repeated getPixel calls.
        val referenceLuma = bitmapLuma(reference)
        val candidateLuma = bitmapLuma(candidate)
        val estimate = FusionHdrAlignment.estimateTranslation(
            referenceLuma,
            candidateLuma,
            width,
            height,
            searchRadius = ALIGNMENT_SEARCH_RADIUS,
            sampleStride = max(8, max(width, height) / 120)
        )
        return if (estimate.reliable) Shift(estimate.offsetX, estimate.offsetY) else null
    }

    private fun bitmapLuma(bitmap: Bitmap): FloatArray {
        val width = bitmap.width
        val height = bitmap.height
        val luma = FloatArray(width * height)
        val row = IntArray(width)
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            val rowOffset = y * width
            for (x in 0 until width) {
                val pixel = row[x]
                val red = (pixel ushr 16) and 0xff
                val green = (pixel ushr 8) and 0xff
                val blue = pixel and 0xff
                luma[rowOffset + x] =
                    (red * 0.2126f + green * 0.7152f + blue * 0.0722f) / 255f
            }
        }
        return luma
    }

    private fun fuseRegions(
        centreDecoder: BitmapRegionDecoder,
        underDecoder: BitmapRegionDecoder,
        overDecoder: BitmapRegionDecoder,
        output: Bitmap,
        underShift: Shift,
        overShift: Shift,
        underNormalization: Float,
        overNormalization: Float
    ) {
        val width = centreDecoder.width
        val height = centreDecoder.height
        val centreRow = IntArray(width)
        val centreAboveRow = IntArray(width)
        val centreBelowRow = IntArray(width)
        val regionProfileColumns = (width + REGION_PROFILE_BLOCK_SIZE - 1) /
            REGION_PROFILE_BLOCK_SIZE
        val regionProfileMasks = IntArray(regionProfileColumns)
        val underTopRow = IntArray(width)
        val underBottomRow = IntArray(width)
        val overTopRow = IntArray(width)
        val overBottomRow = IntArray(width)
        val outputRow = IntArray(width)

        var tileTop = 0
        while (tileTop < height) {
            val tileBottom = min(height, tileTop + TILE_HEIGHT)
            // One extra reference row above and below the tile supplies
            // native-resolution context for the 16x16 scene-region profiles.
            val centreRegionTop = max(0, tileTop - 1)
            val centreRegionBottom = min(height, tileBottom + 1)
            val centreTile = decodeRegion(centreDecoder, centreRegionTop, centreRegionBottom)
                ?: throw IllegalStateException("Could not decode centre exposure region.")

            // Include the following row needed by bilinear vertical sampling.
            val underTop = floor(tileTop + underShift.y).toInt().coerceIn(0, height)
            val underBottom = (floor(tileBottom - 1 + underShift.y).toInt() + 2)
                .coerceIn(0, height)
            val overTop = floor(tileTop + overShift.y).toInt().coerceIn(0, height)
            val overBottom = (floor(tileBottom - 1 + overShift.y).toInt() + 2)
                .coerceIn(0, height)
            val underTile = if (underBottom > underTop) {
                decodeRegion(underDecoder, underTop, underBottom)
            } else null
            val overTile = if (overBottom > overTop) {
                decodeRegion(overDecoder, overTop, overBottom)
            } else null

            try {
                for (y in tileTop until tileBottom) {
                    centreTile.getPixels(
                        centreRow, 0, width, 0, y - centreRegionTop, width, 1
                    )

                    // Refresh labels once per 16-row block from the original centre
                    // exposure. This is full-resolution local context, not the small
                    // thumbnail used only for global alignment.
                    if (width >= 3 && y in 1 until height - 1 &&
                        y % REGION_PROFILE_BLOCK_SIZE == REGION_PROFILE_BLOCK_SIZE / 2
                    ) {
                        centreTile.getPixels(
                            centreAboveRow, 0, width, 0, y - 1 - centreRegionTop, width, 1
                        )
                        centreTile.getPixels(
                            centreBelowRow, 0, width, 0, y + 1 - centreRegionTop, width, 1
                        )
                        for (column in 0 until regionProfileColumns) {
                            val sampleX = (column * REGION_PROFILE_BLOCK_SIZE +
                                REGION_PROFILE_BLOCK_SIZE / 2).coerceIn(1, width - 2)
                            regionProfileMasks[column] = AdaptivePhotoRegionClassifier.classify(
                                centreRow[sampleX],
                                centreRow[sampleX - 1],
                                centreRow[sampleX + 1],
                                centreAboveRow[sampleX],
                                centreBelowRow[sampleX],
                                centreAboveRow[sampleX - 1],
                                centreAboveRow[sampleX + 1],
                                centreBelowRow[sampleX - 1],
                                centreBelowRow[sampleX + 1]
                            )
                        }
                    }

                    val underSourceY = y.toFloat() + underShift.y
                    val overSourceY = y.toFloat() + overShift.y
                    val underY0 = floor(underSourceY).toInt()
                    val overY0 = floor(overSourceY).toInt()
                    val underFractionY = underSourceY - underY0
                    val overFractionY = overSourceY - overY0

                    val underValidY = underTile != null &&
                        underY0 in 0 until height &&
                        (underFractionY == 0f || underY0 < height - 1)
                    val overValidY = overTile != null &&
                        overY0 in 0 until height &&
                        (overFractionY == 0f || overY0 < height - 1)

                    if (underValidY) {
                        val row = underY0 - underTop
                        val nextRow = min(underY0 + 1, height - 1) - underTop
                        underTile!!.getPixels(underTopRow, 0, width, 0, row, width, 1)
                        underTile.getPixels(underBottomRow, 0, width, 0, nextRow, width, 1)
                    }
                    if (overValidY) {
                        val row = overY0 - overTop
                        val nextRow = min(overY0 + 1, height - 1) - overTop
                        overTile!!.getPixels(overTopRow, 0, width, 0, row, width, 1)
                        overTile.getPixels(overBottomRow, 0, width, 0, nextRow, width, 1)
                    }

                    for (x in 0 until width) {
                        val underSourceX = x.toFloat() + underShift.x
                        val overSourceX = x.toFloat() + overShift.x
                        val underX0 = floor(underSourceX).toInt()
                        val overX0 = floor(overSourceX).toInt()
                        val underFractionX = underSourceX - underX0
                        val overFractionX = overSourceX - overX0
                        val underValidX = underX0 in 0 until width &&
                            (underFractionX == 0f || underX0 < width - 1)
                        val overValidX = overX0 in 0 until width &&
                            (overFractionX == 0f || overX0 < width - 1)

                        outputRow[x] = if (
                            underValidY && overValidY && underValidX && overValidX
                        ) {
                            val underRight = min(underX0 + 1, width - 1)
                            val overRight = min(overX0 + 1, width - 1)
                            val underPixel = FusionHdrMath.interpolateBilinearArgb(
                                underTopRow[underX0],
                                underTopRow[underRight],
                                underBottomRow[underX0],
                                underBottomRow[underRight],
                                underFractionX,
                                underFractionY
                            )
                            val overPixel = FusionHdrMath.interpolateBilinearArgb(
                                overTopRow[overX0],
                                overTopRow[overRight],
                                overBottomRow[overX0],
                                overBottomRow[overRight],
                                overFractionX,
                                overFractionY
                            )
                            val regionMask = regionProfileMasks[
                                (x / REGION_PROFILE_BLOCK_SIZE).coerceIn(
                                    0, regionProfileMasks.lastIndex
                                )
                            ]
                            FusionHdrMath.fusePixelWithNormalization(
                                centreRow[x], underPixel, overPixel,
                                underNormalization, overNormalization,
                                regionMask
                            )
                        } else {
                            // The untouched centre frame is the safe border fallback.
                            centreRow[x]
                        }
                    }
                    output.setPixels(outputRow, 0, width, 0, y, width, 1)
                }
            } finally {
                centreTile.recycle()
                underTile?.recycle()
                overTile?.recycle()
            }
            tileTop = tileBottom
        }
    }

    private fun decodeRegion(decoder: BitmapRegionDecoder, top: Int, bottom: Int): Bitmap? {
        if (top < 0 || bottom > decoder.height || top >= bottom) return null
        return decoder.decodeRegion(
            Rect(0, top, decoder.width, bottom),
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
                inSampleSize = 1
            }
        )
    }

    private fun readOrientation(file: File): Int =
        ExifInterface(file).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )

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
