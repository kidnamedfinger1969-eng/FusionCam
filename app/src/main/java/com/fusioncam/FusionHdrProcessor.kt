package com.fusioncam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
        val rendered = File(cacheDir, "fusioncam-hdr-" + token + ".jpg")
        val staged = File(destination.parentFile, "." + destination.name + "-" + token + ".tmp")
        val backup = File(destination.parentFile, "." + destination.name + "-" + token + ".bak")
        val decoders = ArrayList<BitmapRegionDecoder>(3)
        val thumbnails = ArrayList<Bitmap>(3)
        var output: Bitmap? = null
        return try {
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
            val underThumbShift = estimateTranslation(centreThumbnail, thumbnails[1])
            val overThumbShift = estimateTranslation(centreThumbnail, thumbnails[2])
            val underShift = Shift(
                (underThumbShift.x * width.toFloat() / centreThumbnail.width).roundToInt(),
                (underThumbShift.y * height.toFloat() / centreThumbnail.height).roundToInt()
            )
            val overShift = Shift(
                (overThumbShift.x * width.toFloat() / centreThumbnail.width).roundToInt(),
                (overThumbShift.y * height.toFloat() / centreThumbnail.height).roundToInt()
            )

            output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            fuseRegions(
                decoders[0], decoders[1], decoders[2], output!!,
                underShift, overShift,
                2f.pow(-underOffsetEv), 2f.pow(-overOffsetEv)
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

    private fun estimateTranslation(reference: Bitmap, candidate: Bitmap): Shift {
        val width = reference.width
        val height = reference.height
        if (width < 64 || height < 64) return Shift(0, 0)
        val stride = max(8, max(width, height) / 120)
        val margin = ALIGNMENT_SEARCH_RADIUS + stride
        var referenceMean = 0f
        var sampleCount = 0
        var y = margin
        while (y < height - margin) {
            var x = margin
            while (x < width - margin) {
                referenceMean += pixelLuma(reference.getPixel(x, y))
                sampleCount++
                x += stride
            }
            y += stride
        }
        if (sampleCount == 0) return Shift(0, 0)
        referenceMean /= sampleCount

        var best = Shift(0, 0)
        var bestError = Float.POSITIVE_INFINITY
        var secondBestError = Float.POSITIVE_INFINITY
        for (dy in -ALIGNMENT_SEARCH_RADIUS..ALIGNMENT_SEARCH_RADIUS) {
            for (dx in -ALIGNMENT_SEARCH_RADIUS..ALIGNMENT_SEARCH_RADIUS) {
                var candidateMean = 0f
                y = margin
                while (y < height - margin) {
                    var x = margin
                    while (x < width - margin) {
                        candidateMean += pixelLuma(candidate.getPixel(x + dx, y + dy))
                        x += stride
                    }
                    y += stride
                }
                candidateMean /= sampleCount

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
                error /= sampleCount
                if (error < bestError) {
                    secondBestError = bestError
                    bestError = error
                    best = Shift(dx, dy)
                } else if (error < secondBestError) {
                    secondBestError = error
                }
            }
        }
        // Low-texture/ambiguous previews are safer fused without a guessed shift.
        return if (FusionHdrMath.isAlignmentReliable(bestError, secondBestError)) {
            best
        } else {
            Shift(0, 0)
        }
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
        val underRow = IntArray(width)
        val underAboveRow = IntArray(width)
        val underBelowRow = IntArray(width)
        val overRow = IntArray(width)
        val overAboveRow = IntArray(width)
        val overBelowRow = IntArray(width)
        val outputRow = IntArray(width)
        val profileAboveRow = IntArray(width)
        val profileCentreRow = IntArray(width)
        val profileBelowRow = IntArray(width)
        val profileColumns = (width + REGION_PROFILE_BLOCK_SIZE - 1) /
            REGION_PROFILE_BLOCK_SIZE
        val regionProfileMasks = IntArray(profileColumns)
        val profileSamplesForBlock = IntArray(profileColumns * 9)

        var tileTop = 0
        while (tileTop < height) {
            val tileBottom = min(height, tileTop + TILE_HEIGHT)
            regionProfileMasks.fill(0)

            // One-row halos let the pixel fuse compare local edges without
            // allocating full-resolution source bitmaps or crossing tile seams.
            val centreDecodeTop = (tileTop - 1).coerceAtLeast(0)
            val centreDecodeBottom = (tileBottom + 1).coerceAtMost(height)
            val centreTile = decodeRegion(centreDecoder, centreDecodeTop, centreDecodeBottom)
                ?: throw IllegalStateException("Could not decode centre exposure region.")

            val underDecodeTop = (tileTop + underShift.y - 1).coerceAtLeast(0)
            val underDecodeBottom = (tileBottom + underShift.y + 1).coerceAtMost(height)
            val overDecodeTop = (tileTop + overShift.y - 1).coerceAtLeast(0)
            val overDecodeBottom = (tileBottom + overShift.y + 1).coerceAtMost(height)
            val underTile = if (underDecodeBottom > underDecodeTop) {
                decodeRegion(underDecoder, underDecodeTop, underDecodeBottom)
            } else null
            val overTile = if (overDecodeBottom > overDecodeTop) {
                decodeRegion(overDecoder, overDecodeTop, overDecodeBottom)
            } else null

            try {
                for (y in tileTop until tileBottom) {
                    val centreLocalY = y - centreDecodeTop
                    centreTile.getPixels(centreRow, 0, width, 0, centreLocalY, width, 1)
                    centreTile.getPixels(
                        centreAboveRow, 0, width, 0,
                        (centreLocalY - 1).coerceAtLeast(0), width, 1
                    )
                    centreTile.getPixels(
                        centreBelowRow, 0, width, 0,
                        (centreLocalY + 1).coerceAtMost(centreTile.height - 1), width, 1
                    )

                    // Vote across nine local samples so a single centre point
                    // cannot assign the regional treatment to the whole block.
                    if (width >= 3 && height >= 3 && y % REGION_PROFILE_BLOCK_SIZE == 0) {
                        val blockHeight = min(REGION_PROFILE_BLOCK_SIZE, height - y)
                        for (sampleRow in 0..2) {
                            val absoluteSampleY =
                                AdaptivePhotoRegionClassifier.blockSampleCoordinate(
                                    y, blockHeight, sampleRow
                                ).coerceIn(1, height - 2)
                            val sampleY = absoluteSampleY - centreDecodeTop
                            centreTile.getPixels(
                                profileAboveRow, 0, width, 0, sampleY - 1, width, 1
                            )
                            centreTile.getPixels(
                                profileCentreRow, 0, width, 0, sampleY, width, 1
                            )
                            centreTile.getPixels(
                                profileBelowRow, 0, width, 0, sampleY + 1, width, 1
                            )
                            for (column in 0 until profileColumns) {
                                val blockLeft = column * REGION_PROFILE_BLOCK_SIZE
                                val blockWidth = min(REGION_PROFILE_BLOCK_SIZE, width - blockLeft)
                                for (sampleColumn in 0..2) {
                                    val sampleX =
                                        AdaptivePhotoRegionClassifier.blockSampleCoordinate(
                                            blockLeft, blockWidth, sampleColumn
                                        ).coerceIn(1, width - 2)
                                    val sampleOffset = column * 9 + sampleRow * 3 + sampleColumn
                                    profileSamplesForBlock[sampleOffset] =
                                        AdaptivePhotoRegionClassifier.classify(
                                            profileCentreRow[sampleX],
                                            profileCentreRow[sampleX - 1],
                                            profileCentreRow[sampleX + 1],
                                            profileAboveRow[sampleX],
                                            profileBelowRow[sampleX],
                                            profileAboveRow[sampleX - 1],
                                            profileAboveRow[sampleX + 1],
                                            profileBelowRow[sampleX - 1],
                                            profileBelowRow[sampleX + 1]
                                        )
                                }
                            }
                        }
                        for (column in 0 until profileColumns) {
                            regionProfileMasks[column] =
                                AdaptivePhotoRegionClassifier.combineBlockSamples(
                                    profileSamplesForBlock, column * 9, 9
                                )
                        }
                    }

                    val underSourceY = y + underShift.y
                    val overSourceY = y + overShift.y
                    val underValidY = underTile != null && underSourceY in 0 until height
                    val overValidY = overTile != null && overSourceY in 0 until height
                    if (underValidY) {
                        val localY = underSourceY - underDecodeTop
                        underTile!!.getPixels(underRow, 0, width, 0, localY, width, 1)
                        underTile.getPixels(
                            underAboveRow, 0, width, 0,
                            (underSourceY - 1).coerceAtLeast(0) - underDecodeTop, width, 1
                        )
                        underTile.getPixels(
                            underBelowRow, 0, width, 0,
                            (underSourceY + 1).coerceAtMost(height - 1) - underDecodeTop, width, 1
                        )
                    }
                    if (overValidY) {
                        val localY = overSourceY - overDecodeTop
                        overTile!!.getPixels(overRow, 0, width, 0, localY, width, 1)
                        overTile.getPixels(
                            overAboveRow, 0, width, 0,
                            (overSourceY - 1).coerceAtLeast(0) - overDecodeTop, width, 1
                        )
                        overTile.getPixels(
                            overBelowRow, 0, width, 0,
                            (overSourceY + 1).coerceAtMost(height - 1) - overDecodeTop, width, 1
                        )
                    }

                    for (x in 0 until width) {
                        val underX = x + underShift.x
                        val overX = x + overShift.x
                        outputRow[x] = if (
                            underValidY && overValidY &&
                            underX in 0 until width && overX in 0 until width
                        ) {
                            FusionHdrMath.fusePixelWithNormalization(
                                centreRow[x], underRow[underX], overRow[overX],
                                underNormalization, overNormalization,
                                regionProfileMasks[(x / REGION_PROFILE_BLOCK_SIZE)
                                    .coerceIn(0, regionProfileMasks.lastIndex)],
                                centreLeft = centreRow[(x - 1).coerceAtLeast(0)],
                                centreRight = centreRow[(x + 1).coerceAtMost(width - 1)],
                                centreAbove = centreAboveRow[x],
                                centreBelow = centreBelowRow[x],
                                underLeft = underRow[(underX - 1).coerceAtLeast(0)],
                                underRight = underRow[(underX + 1).coerceAtMost(width - 1)],
                                underAbove = underAboveRow[underX],
                                underBelow = underBelowRow[underX],
                                overLeft = overRow[(overX - 1).coerceAtLeast(0)],
                                overRight = overRow[(overX + 1).coerceAtMost(width - 1)],
                                overAbove = overAboveRow[overX],
                                overBelow = overBelowRow[overX]
                            )
                        } else centreRow[x]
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
