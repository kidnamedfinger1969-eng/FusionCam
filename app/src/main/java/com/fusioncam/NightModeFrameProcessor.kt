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
import kotlin.math.roundToInt

/**
 * Memory-conscious full-resolution processor for FusionCam's Night Mode burst.
 *
 * The reference frame is first. Every additional frame must have matching
 * dimensions/orientation and a reliable thumbnail translation estimate.
 * Regions are decoded in horizontal tiles; no full-resolution source bitmap
 * is retained. An individually unreliable alignment is skipped when at least
 * three frames (including the reference) remain. The output is committed
 * atomically, so a failed fusion never destroys the original reference photo.

 */
internal object NightModeFrameProcessor {
    private const val MAX_OUTPUT_PIXELS = 16_000_000L
    private const val THUMBNAIL_LONG_EDGE = 640
    private const val TILE_HEIGHT = 48
    private const val REGION_PROFILE_BLOCK_SIZE = 16
    private const val JPEG_QUALITY = 97

    private data class Thumbnail(val width: Int, val height: Int, val luma: ByteArray)
    private data class Shift(val x: Float, val y: Float)
    private data class RegionProfileGrid(val columns: Int, val masks: IntArray)

    fun fuseFiles(
        frames: List<File>,
        destination: File,
        cacheDir: File
    ): Boolean {
        if (frames.size !in NightModeMath.MIN_FRAME_COUNT..NightModeMath.MAX_FRAME_COUNT ||
            frames.any { !it.isFile || it.length() <= 0L }
        ) return false

        val parent = destination.parentFile ?: return false
        val token = UUID.randomUUID().toString()
        val rendered = File(cacheDir, "fusioncam-night-$token.jpg")
        val staged = File(parent, ".${destination.name}-$token.tmp")
        val backup = File(parent, ".${destination.name}-$token.bak")
        val decoders = ArrayList<BitmapRegionDecoder>(frames.size)
        val thumbnails = ArrayList<Thumbnail>(frames.size)
        var output: Bitmap? = null

        return try {
            val destinationPath = destination.canonicalFile
            if (frames.any { it.canonicalFile == destinationPath }) return false

            frames.forEach { frame ->
                val decoder = BitmapRegionDecoder.newInstance(frame.absolutePath, false)
                    ?: return false
                decoders += decoder
            }

            val width = decoders.first().width
            val height = decoders.first().height
            if (width <= 0 || height <= 0 ||
                width.toLong() * height.toLong() > MAX_OUTPUT_PIXELS ||
                decoders.any { it.width != width || it.height != height }
            ) return false

            val referenceOrientation = readOrientation(frames.first())
            if (frames.drop(1).any { readOrientation(it) != referenceOrientation }) return false

            val actualExposures = ArrayList<StillCaptureExposure>(frames.size)
            for (frame in frames) {
                actualExposures += StillCaptureExposure.fromFile(frame) ?: return false
            }
            if (!NightModeExposurePolicy.areConsistent(actualExposures)) return false

            frames.forEach { frame ->
                val thumbnail = decodeThumbnailLuma(frame) ?: return false
                thumbnails += thumbnail
            }
            val reference = thumbnails.first()
            if (thumbnails.any { it.width != reference.width || it.height != reference.height }) {
                return false
            }

            val shifts = ArrayList<Shift>(frames.size)
            val localMotionFields = ArrayList<NightModeLocalMotionConfidence>(frames.size)
            val alignmentReliability = MutableList(frames.size) { false }
            shifts += Shift(0f, 0f)
            localMotionFields += NightModeLocalMotionConfidence.constant(reference.width, reference.height)
            alignmentReliability[0] = true
            for (index in 1 until frames.size) {
                val estimate = NightModeAlignment.estimateTranslation(
                    reference.luma,
                    thumbnails[index].luma,
                    reference.width,
                    reference.height
                )
                if (estimate.reliable) {
                    alignmentReliability[index] = true
                    shifts += Shift(
                        estimate.offsetX * width.toFloat() / reference.width,
                        estimate.offsetY * height.toFloat() / reference.height
                    )
                    localMotionFields += NightModeLocalAlignment.estimateMotionConfidence(
                        reference = reference.luma,
                        candidate = thumbnails[index].luma,
                        width = reference.width,
                        height = reference.height,
                        globalOffsetX = estimate.offsetX,
                        globalOffsetY = estimate.offsetY
                    )
                } else {
                    // Do not guess an offset. Keep other reliable burst frames usable.
                    shifts += Shift(0f, 0f)
                    localMotionFields += NightModeLocalMotionConfidence.constant(
                        reference.width, reference.height
                    )
                }
            }

            val selectedIndices = NightModeAlignment.selectFramesWithReliableAlignment(
                alignmentReliability
            ) ?: return false
            val selectedDecoders = selectedIndices.map { decoders[it] }
            val selectedShifts = selectedIndices.map { shifts[it] }
            val selectedMotionFields = selectedIndices.map { localMotionFields[it] }

            val regionProfiles = buildReferenceRegionProfiles(decoders.first(), width, height)
            output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            fuseTiles(selectedDecoders, selectedShifts, selectedMotionFields, regionProfiles, output!!)
            FileOutputStream(rendered).use { stream ->
                if (!output!!.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)) return false
                stream.fd.sync()
            }
            copyExif(frames.first(), rendered)
            if (!rendered.isFile || rendered.length() <= 0L) return false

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
            decoders.forEach { runCatching { it.recycle() } }
            rendered.delete()
            staged.delete()
            if (destination.exists()) backup.delete()
        }
    }

    private fun decodeThumbnailLuma(file: File): Thumbnail? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (max(bounds.outWidth / (sampleSize * 2), bounds.outHeight / (sampleSize * 2)) >= THUMBNAIL_LONG_EDGE) {
            sampleSize *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
                inSampleSize = sampleSize
            }
        ) ?: return null

        val thumbnail = try {
            val longEdge = max(decoded.width, decoded.height)
            if (longEdge > THUMBNAIL_LONG_EDGE) {
                val scale = THUMBNAIL_LONG_EDGE.toFloat() / longEdge
                Bitmap.createScaledBitmap(
                    decoded,
                    max(1, (decoded.width * scale).roundToInt()),
                    max(1, (decoded.height * scale).roundToInt()),
                    true
                )
            } else {
                decoded.copy(Bitmap.Config.ARGB_8888, false)
            }
        } finally {
            decoded.recycle()
        } ?: return null

        return try {
            val pixels = IntArray(thumbnail.width * thumbnail.height)
            thumbnail.getPixels(pixels, 0, thumbnail.width, 0, 0, thumbnail.width, thumbnail.height)
            val luma = ByteArray(pixels.size) { index ->
                val pixel = pixels[index]
                val red = (pixel ushr 16) and 0xff
                val green = (pixel ushr 8) and 0xff
                val blue = pixel and 0xff
                (red * 0.2126f + green * 0.7152f + blue * 0.0722f)
                    .roundToInt().coerceIn(0, 255).toByte()
            }
            Thumbnail(thumbnail.width, thumbnail.height, luma)
        } finally {
            thumbnail.recycle()
        }
    }

    private fun fuseTiles(
        decoders: List<BitmapRegionDecoder>,
        shifts: List<Shift>,
        motionFields: List<NightModeLocalMotionConfidence>,
        regionProfiles: RegionProfileGrid,
        output: Bitmap
    ) {
        val width = output.width
        val height = output.height
        val frameCount = decoders.size
        val regions = arrayOfNulls<Bitmap>(frameCount)
        val regionTops = IntArray(frameCount)
        val topRows = Array(frameCount) { IntArray(width) }
        val centreRows = Array(frameCount) { IntArray(width) }
        val bottomRows = Array(frameCount) { IntArray(width) }
        val afterRows = Array(frameCount) { IntArray(width) }
        val outputRow = IntArray(width)
        val samples = IntArray(frameCount)
        val motionConfidenceRows = Array(frameCount) { FloatArray(width) }
        val motionConfidence = FloatArray(frameCount) { 1f }
        // Reused coordinate buffers avoid allocating in the full-resolution pixel loop.
        val sourceY = FloatArray(frameCount)
        val sourceY0 = IntArray(frameCount)
        val sourceX = FloatArray(frameCount)
        val sourceX0 = IntArray(frameCount)
        // Five values per frame: centre, left, right, above and below.
        val contextSamples = IntArray(frameCount * 5)
        var tileTop = 0
        while (tileTop < height) {
            val tileBottom = min(height, tileTop + TILE_HEIGHT)
            try {
                for (frameIndex in 0 until frameCount) {
                    val shiftY = shifts[frameIndex].y
                    // Decode overlap for vertical bilinear sampling and local edge context.
                    val sourceTop = floor(tileTop + shiftY).toInt() - 1
                    // One extra decoded row lets the sub-pixel detail check sample
                    // below the centre using the same fractional coordinates.
                    val sourceBottom = floor(tileBottom - 1 + shiftY).toInt() + 3
                    val validTop = min(height, max(0, sourceTop))
                    val validBottom = min(height, max(0, sourceBottom))
                    regionTops[frameIndex] = validTop
                    if (validBottom > validTop) {
                        regions[frameIndex] = decodeRegion(
                            decoders[frameIndex], validTop, validBottom
                        ) ?: throw IllegalStateException("Could not decode Night Mode frame region.")
                    }
                }

                for (y in tileTop until tileBottom) {
                    for (index in 0 until frameCount) {
                        motionFields[index].fillOutputRow(
                            outputY = y,
                            outputWidth = width,
                            outputHeight = height,
                            destination = motionConfidenceRows[index]
                        )
                    }
                    for (index in 0 until frameCount) {
                        sourceY[index] = y.toFloat() + shifts[index].y
                        sourceY0[index] = floor(sourceY[index]).toInt()
                    }
                    val validRows = (0 until frameCount).all { index ->
                        sourceY0[index] in 0 until height - 1 && regions[index] != null
                    }
                    val validContextRows = validRows && (0 until frameCount).all { index ->
                        sourceY0[index] in 1 until height - 2
                    }
                    if (validRows) {
                        for (index in 0 until frameCount) {
                            val region = regions[index]!!
                            val rowInRegion = sourceY0[index] - regionTops[index]
                            region.getPixels(
                                centreRows[index], 0, width, 0, rowInRegion, width, 1
                            )
                            // The following row is needed for fractional vertical shifts.
                            region.getPixels(
                                bottomRows[index], 0, width, 0, rowInRegion + 1, width, 1
                            )
                            if (validContextRows) {
                                region.getPixels(
                                    topRows[index], 0, width, 0, rowInRegion - 1, width, 1
                                )
                                region.getPixels(
                                    afterRows[index], 0, width, 0, rowInRegion + 2, width, 1
                                )
                            }
                        }
                    } else {
                        // Any unsafe shifted row falls back to the unmodified reference.
                        regions[0]!!.getPixels(
                            centreRows[0], 0, width, 0, y - regionTops[0], width, 1
                        )
                    }

                    for (x in 0 until width) {
                        for (index in 0 until frameCount) {
                            sourceX[index] = x.toFloat() + shifts[index].x
                            sourceX0[index] = floor(sourceX[index]).toInt()
                        }
                        val validColumns = validRows && (0 until frameCount).all { index ->
                            sourceX0[index] in 0 until width - 1
                        }
                        if (validColumns) {
                            for (index in 0 until frameCount) {
                                val sx = sourceX0[index]
                                samples[index] = NightModeMath.interpolateBilinearArgb(
                                    centreRows[index][sx],
                                    centreRows[index][sx + 1],
                                    bottomRows[index][sx],
                                    bottomRows[index][sx + 1],
                                    sourceX[index] - sx,
                                    sourceY[index] - sourceY0[index]
                                )
                            }
                            val validContextColumns = validContextRows &&
                                (0 until frameCount).all { index ->
                                    sourceX0[index] in 1 until width - 2
                                }
                            if (validContextColumns) {
                                for (index in 0 until frameCount) {
                                    val sx = sourceX0[index]
                                    val fractionX = sourceX[index] - sx
                                    val fractionY = sourceY[index] - sourceY0[index]
                                    val contextOffset = index * 5
                                    contextSamples[contextOffset] = samples[index]
                                    // Neighbourhood pixels are sampled at the same fractional
                                    // coordinates as the centre, rather than at integer offsets.
                                    contextSamples[contextOffset + 1] =
                                        NightModeMath.interpolateBilinearLumaPixel(
                                            centreRows[index][sx - 1],
                                            centreRows[index][sx],
                                            bottomRows[index][sx - 1],
                                            bottomRows[index][sx],
                                            fractionX, fractionY
                                        )
                                    contextSamples[contextOffset + 2] =
                                        NightModeMath.interpolateBilinearLumaPixel(
                                            centreRows[index][sx + 1],
                                            centreRows[index][sx + 2],
                                            bottomRows[index][sx + 1],
                                            bottomRows[index][sx + 2],
                                            fractionX, fractionY
                                        )
                                    contextSamples[contextOffset + 3] =
                                        NightModeMath.interpolateBilinearLumaPixel(
                                            topRows[index][sx],
                                            topRows[index][sx + 1],
                                            centreRows[index][sx],
                                            centreRows[index][sx + 1],
                                            fractionX, fractionY
                                        )
                                    contextSamples[contextOffset + 4] =
                                        NightModeMath.interpolateBilinearLumaPixel(
                                            bottomRows[index][sx],
                                            bottomRows[index][sx + 1],
                                            afterRows[index][sx],
                                            afterRows[index][sx + 1],
                                            fractionX, fractionY
                                        )
                                }
                                for (index in 0 until frameCount) {
                                    motionConfidence[index] = motionConfidenceRows[index][x]
                                }
                                val profileColumn = (x / REGION_PROFILE_BLOCK_SIZE)
                                    .coerceIn(0, regionProfiles.columns - 1)
                                val profileRow = (y / REGION_PROFILE_BLOCK_SIZE)
                                    .coerceAtLeast(0)
                                val regionMask = regionProfiles.masks[
                                    profileRow * regionProfiles.columns + profileColumn
                                ]
                                outputRow[x] = NightModeMath.fuseAlignedPixel(
                                    samples, frameCount, contextSamples, motionConfidence,
                                    regionMask
                                )
                            } else {
                                // Image borders use pixel-only edge context, while retaining local-motion weighting.
                                for (index in 0 until frameCount) {
                                    motionConfidence[index] = motionConfidenceRows[index][x]
                                }
                                val profileColumn = (x / REGION_PROFILE_BLOCK_SIZE)
                                    .coerceIn(0, regionProfiles.columns - 1)
                                val profileRow = (y / REGION_PROFILE_BLOCK_SIZE)
                                    .coerceAtLeast(0)
                                val regionMask = regionProfiles.masks[
                                    profileRow * regionProfiles.columns + profileColumn
                                ]
                                outputRow[x] = NightModeMath.fuseAlignedPixel(
                                    samples, frameCount, localMotionConfidence = motionConfidence,
                                    regionMask = regionMask
                                )
                            }
                        } else {
                            outputRow[x] = centreRows[0][x]
                        }
                    }
                    output.setPixels(outputRow, 0, width, 0, y, width, 1)
                }
            } finally {
                for (index in regions.indices) {
                    regions[index]?.recycle()
                    regions[index] = null
                }
            }
            tileTop = tileBottom
        }
    }

    /**
     * Builds a two-dimensional regional grid from the centre JPEG. Every
     * 16x16 cell uses nine spatial samples and independent majority votes,
     * keeping the skin/landscape/texture treatment stable across the burst.
     */
    private fun buildReferenceRegionProfiles(
        decoder: BitmapRegionDecoder,
        width: Int,
        height: Int
    ): RegionProfileGrid {
        val columns = (width + REGION_PROFILE_BLOCK_SIZE - 1) / REGION_PROFILE_BLOCK_SIZE
        val rows = (height + REGION_PROFILE_BLOCK_SIZE - 1) / REGION_PROFILE_BLOCK_SIZE
        val masks = IntArray(columns * rows)
        if (width < 3 || height < 3) return RegionProfileGrid(columns, masks)

        val upper = IntArray(width)
        val centre = IntArray(width)
        val lower = IntArray(width)
        val sampleMasks = IntArray(columns * 9)
        for (blockRow in 0 until rows) {
            val blockTop = blockRow * REGION_PROFILE_BLOCK_SIZE
            val blockHeight = min(REGION_PROFILE_BLOCK_SIZE, height - blockTop)
            for (sampleRow in 0..2) {
                val sampleY = AdaptivePhotoRegionClassifier.blockSampleCoordinate(
                    blockTop, blockHeight, sampleRow
                ).coerceIn(1, height - 2)
                val strip = decodeRegion(decoder, sampleY - 1, sampleY + 2)
                    ?: throw IllegalStateException("Could not decode Night Mode region profile.")
                try {
                    strip.getPixels(upper, 0, width, 0, 0, width, 1)
                    strip.getPixels(centre, 0, width, 0, 1, width, 1)
                    strip.getPixels(lower, 0, width, 0, 2, width, 1)
                    for (column in 0 until columns) {
                        val blockLeft = column * REGION_PROFILE_BLOCK_SIZE
                        val blockWidth = min(REGION_PROFILE_BLOCK_SIZE, width - blockLeft)
                        for (sampleColumn in 0..2) {
                            val sampleX = AdaptivePhotoRegionClassifier.blockSampleCoordinate(
                                blockLeft, blockWidth, sampleColumn
                            ).coerceIn(1, width - 2)
                            val sampleOffset = column * 9 + sampleRow * 3 + sampleColumn
                            sampleMasks[sampleOffset] = AdaptivePhotoRegionClassifier.classify(
                                centre[sampleX],
                                centre[sampleX - 1],
                                centre[sampleX + 1],
                                upper[sampleX],
                                lower[sampleX],
                                upper[sampleX - 1],
                                upper[sampleX + 1],
                                lower[sampleX - 1],
                                lower[sampleX + 1]
                            )
                        }
                    }
                } finally {
                    strip.recycle()
                }
            }
            for (column in 0 until columns) {
                masks[blockRow * columns + column] =
                    AdaptivePhotoRegionClassifier.combineBlockSamples(sampleMasks, column * 9, 9)
            }
        }
        return RegionProfileGrid(columns, masks)
    }

    private fun decodeRegion(
        decoder: BitmapRegionDecoder,
        top: Int,
        bottom: Int
    ): Bitmap? {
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
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP
        )
        tags.forEach { tag -> original.getAttribute(tag)?.let { output.setAttribute(tag, it) } }
        output.saveAttributes()
    }
}
