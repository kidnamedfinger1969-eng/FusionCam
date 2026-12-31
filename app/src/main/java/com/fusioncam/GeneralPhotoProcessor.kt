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
    private const val REGION_PROFILE_BLOCK_SIZE = 16
    private const val DEFAULT_JPEG_OUTPUT_QUALITY = 98
    private const val CHROMA_DENOISE_BLEND = 0.12f
    private const val CHROMA_SIMILARITY_THRESHOLD = 22f
    private const val CHROMA_RESIDUAL_SIMILARITY_THRESHOLD = 28f
    private const val SHARPEN_THRESHOLD = 3.5f
    private const val MAX_SHARPEN_AMOUNT = 0.18f
    // Bound unsharp-mask gain to a small fraction of the local 3x3 contrast range.
    private const val MAX_SHARPEN_LOCAL_RANGE_FRACTION = 0.10f
    // Balanced settings for blocks that contain both skin and real fine detail.
    private const val SKIN_TEXTURE_CHROMA_DENOISE_SCALE = 0.52f
    private const val SKIN_TEXTURE_LUMA_DENOISE_SCALE = 0.55f
    private const val SKIN_TEXTURE_SHARPEN_SCALE = 0.64f
    private const val LUMA_DENOISE_SIMILARITY_THRESHOLD = 12f
    private const val LUMA_DENOISE_MIN_NEIGHBOURS = 3
    private const val LUMA_DENOISE_BASE_BLEND = 0.06f
    private const val LUMA_DENOISE_SHADOW_BOOST = 0.16f
    private const val EIGHT_NEIGHBOUR_MIN_MATCHES = 5
    private const val EIGHT_NEIGHBOUR_FULL_SUPPORT = 8
    private const val EIGHT_NEIGHBOUR_MIN_SUPPORT_SCALE = 0.55f
    private const val EIGHT_NEIGHBOUR_BASE_BLEND = 0.045f
    private const val EIGHT_NEIGHBOUR_SHADOW_BOOST = 0.135f
    private const val DIAGONAL_NEIGHBOUR_WEIGHT = 0.70710678f
    // A small soft knee for bright skin only when EXIF confirms that the flash fired.
    // This is cosmetic highlight shaping, not recovery of sensor-clipped detail.
    private const val FLASH_SKIN_HIGHLIGHT_START = 184f
    private const val FLASH_SKIN_HIGHLIGHT_MAX_REDUCTION = 12f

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

            val flashFired = isFlashFired(source)
            enhanceBitmapRows(bitmap, flashFired)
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

    private fun isFlashFired(source: File): Boolean = runCatching {
        val flashTag = ExifInterface(source).getAttributeInt(ExifInterface.TAG_FLASH, 0)
        (flashTag and 1) != 0
    }.getOrDefault(false)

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
    private data class RegionProfileGrid(
        val columns: Int,
        val masks: IntArray
    )

    /**
     * Samples a 3x3 lattice of local neighbourhoods across every 16x16 block.
     * Each scanline is fetched once per block row, then reused across all
     * horizontal blocks to keep the classifier overhead modest on the A54.
     */
    private fun buildRegionProfileGrid(bitmap: Bitmap): RegionProfileGrid {
        val width = bitmap.width
        val height = bitmap.height
        val block = REGION_PROFILE_BLOCK_SIZE
        val columns = (width + block - 1) / block
        val rows = (height + block - 1) / block
        val masks = IntArray(columns * rows)
        val upper = IntArray(width)
        val center = IntArray(width)
        val lower = IntArray(width)
        val sampleMasksByColumn = IntArray(columns * 9)

        for (gridY in 0 until rows) {
            val blockTop = gridY * block
            val blockHeight = min(block, height - blockTop)
            for (sampleRow in 0..2) {
                val sampleY = AdaptivePhotoRegionClassifier.blockSampleCoordinate(
                    blockTop, blockHeight, sampleRow
                )
                val upperY = max(0, sampleY - 1)
                val lowerY = min(height - 1, sampleY + 1)
                bitmap.getPixels(upper, 0, width, 0, upperY, width, 1)
                bitmap.getPixels(center, 0, width, 0, sampleY, width, 1)
                bitmap.getPixels(lower, 0, width, 0, lowerY, width, 1)

                for (gridX in 0 until columns) {
                    val blockLeft = gridX * block
                    val blockWidth = min(block, width - blockLeft)
                    for (sampleColumn in 0..2) {
                        val x = AdaptivePhotoRegionClassifier.blockSampleCoordinate(
                            blockLeft, blockWidth, sampleColumn
                        )
                        val left = max(0, x - 1)
                        val right = min(width - 1, x + 1)
                        val sampleOffset = gridX * 9 + sampleRow * 3 + sampleColumn
                        sampleMasksByColumn[sampleOffset] = AdaptivePhotoRegionClassifier.classify(
                            center[x],
                            center[left],
                            center[right],
                            upper[x],
                            lower[x],
                            upper[left],
                            upper[right],
                            lower[left],
                            lower[right]
                        )
                    }
                }
            }
            for (gridX in 0 until columns) {
                masks[gridY * columns + gridX] =
                    AdaptivePhotoRegionClassifier.combineBlockSamples(
                        sampleMasksByColumn, gridX * 9, 9
                    )
            }
        }
        return RegionProfileGrid(columns, masks)
    }

    private fun enhanceBitmapRows(bitmap: Bitmap, flashCapture: Boolean) {
        val width = bitmap.width
        val height = bitmap.height
        val regionProfiles = buildRegionProfileGrid(bitmap)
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
                val upperLeft = previous[max(0, x - 1)]
                val upperRight = previous[min(width - 1, x + 1)]
                val lowerLeft = next[max(0, x - 1)]
                val lowerRight = next[min(width - 1, x + 1)]
                val blockRow = y / REGION_PROFILE_BLOCK_SIZE
                val blockColumn = x / REGION_PROFILE_BLOCK_SIZE
                val regionMask = regionProfiles.masks[
                    blockRow * regionProfiles.columns + blockColumn
                ]
                output[x] = enhancePixel(
                    current[x], left, right, previous[x], next[x],
                    upperLeft, upperRight, lowerLeft, lowerRight,
                    regionMaskOverride = regionMask,
                    flashCapture = flashCapture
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
        regionMaskOverride: Int = -1,
        flashCapture: Boolean = false,
        upperLeft: Int = above,
        upperRight: Int = above,
        lowerLeft: Int = below,
        lowerRight: Int = below
    ): Int = enhancePixel(
        center, left, right, above, below,
        upperLeft, upperRight, lowerLeft, lowerRight,
        regionMaskOverride = regionMaskOverride,
        flashCapture = flashCapture
    )

    internal fun denoiseLuminanceForTest(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int
    ): Float = denoiseLuminance(
        luminanceOf(center),
        luminanceOf(left),
        luminanceOf(right),
        luminanceOf(above),
        luminanceOf(below)
    )

    /**
     * Blend only with neighbours that are close in luminance. Requiring at
     * least three matching neighbours avoids smoothing across a strong edge;
     * the blend is a little stronger in shadows, where visible JPEG noise is
     * usually more distracting. This is a small spatial filter, not detail
     * reconstruction or a substitute for multi-frame denoising.
     */
    private fun denoiseLuminance(
        centerY: Float,
        leftY: Float,
        rightY: Float,
        aboveY: Float,
        belowY: Float
    ): Float {
        var neighbourSum = 0f
        var similarNeighbours = 0
        if (abs(leftY - centerY) <= LUMA_DENOISE_SIMILARITY_THRESHOLD) {
            neighbourSum += leftY
            similarNeighbours++
        }
        if (abs(rightY - centerY) <= LUMA_DENOISE_SIMILARITY_THRESHOLD) {
            neighbourSum += rightY
            similarNeighbours++
        }
        if (abs(aboveY - centerY) <= LUMA_DENOISE_SIMILARITY_THRESHOLD) {
            neighbourSum += aboveY
            similarNeighbours++
        }
        if (abs(belowY - centerY) <= LUMA_DENOISE_SIMILARITY_THRESHOLD) {
            neighbourSum += belowY
            similarNeighbours++
        }
        if (similarNeighbours < LUMA_DENOISE_MIN_NEIGHBOURS) return centerY

        val localAverage = neighbourSum / similarNeighbours
        val shadowWeight = (1f - (centerY / 255f).coerceIn(0f, 1f))
        val blend = LUMA_DENOISE_BASE_BLEND +
            LUMA_DENOISE_SHADOW_BOOST * shadowWeight
        return centerY + (localAverage - centerY) * blend
    }


    /**
     * Eight-neighbour shadow denoising with a consensus gate. At least five
     * neighbours must agree with the centre luminance before any smoothing is
     * applied. Diagonal samples receive a lower spatial weight, so they help
     * estimate smooth regions without dominating the directly adjacent pixels.
     */
    private fun denoiseLuminanceEightNeighbour(
        center: Int,
        upperLeft: Int,
        above: Int,
        upperRight: Int,
        left: Int,
        right: Int,
        lowerLeft: Int,
        below: Int,
        lowerRight: Int,
        strengthScale: Float = 1f
    ): Float {
        val centerY = luminanceOf(center)
        val upperLeftY = luminanceOf(upperLeft)
        val aboveY = luminanceOf(above)
        val upperRightY = luminanceOf(upperRight)
        val leftY = luminanceOf(left)
        val rightY = luminanceOf(right)
        val lowerLeftY = luminanceOf(lowerLeft)
        val belowY = luminanceOf(below)
        val lowerRightY = luminanceOf(lowerRight)
        var neighbourSum = 0f
        var neighbourWeight = 0f
        var similarNeighbours = 0

        if (isLuminanceNeighbourCompatible(center, centerY, above, aboveY)) {
            neighbourSum += aboveY
            neighbourWeight += 1f
            similarNeighbours++
        }
        if (isLuminanceNeighbourCompatible(center, centerY, below, belowY)) {
            neighbourSum += belowY
            neighbourWeight += 1f
            similarNeighbours++
        }
        if (isLuminanceNeighbourCompatible(center, centerY, left, leftY)) {
            neighbourSum += leftY
            neighbourWeight += 1f
            similarNeighbours++
        }
        if (isLuminanceNeighbourCompatible(center, centerY, right, rightY)) {
            neighbourSum += rightY
            neighbourWeight += 1f
            similarNeighbours++
        }

        if (isLuminanceNeighbourCompatible(center, centerY, upperLeft, upperLeftY)) {
            neighbourSum += upperLeftY * DIAGONAL_NEIGHBOUR_WEIGHT
            neighbourWeight += DIAGONAL_NEIGHBOUR_WEIGHT
            similarNeighbours++
        }
        if (isLuminanceNeighbourCompatible(center, centerY, upperRight, upperRightY)) {
            neighbourSum += upperRightY * DIAGONAL_NEIGHBOUR_WEIGHT
            neighbourWeight += DIAGONAL_NEIGHBOUR_WEIGHT
            similarNeighbours++
        }
        if (isLuminanceNeighbourCompatible(center, centerY, lowerLeft, lowerLeftY)) {
            neighbourSum += lowerLeftY * DIAGONAL_NEIGHBOUR_WEIGHT
            neighbourWeight += DIAGONAL_NEIGHBOUR_WEIGHT
            similarNeighbours++
        }
        if (isLuminanceNeighbourCompatible(center, centerY, lowerRight, lowerRightY)) {
            neighbourSum += lowerRightY * DIAGONAL_NEIGHBOUR_WEIGHT
            neighbourWeight += DIAGONAL_NEIGHBOUR_WEIGHT
            similarNeighbours++
        }

        if (similarNeighbours < EIGHT_NEIGHBOUR_MIN_MATCHES || neighbourWeight <= 0f) {
            return centerY
        }

        val localAverage = neighbourSum / neighbourWeight
        val shadowWeight = (1f - (centerY / 255f).coerceIn(0f, 1f))
        // Five compatible neighbours are enough to permit gentle denoising,
        // but they are weaker evidence than a fully agreeing 8-neighbour area.
        // Scale the filter by support so textured edges and mixed boundaries
        // are not smoothed as strongly when several neighbours disagree.
        val supportFraction = (
            (similarNeighbours - EIGHT_NEIGHBOUR_MIN_MATCHES).toFloat() /
                (EIGHT_NEIGHBOUR_FULL_SUPPORT - EIGHT_NEIGHBOUR_MIN_MATCHES)
            ).coerceIn(0f, 1f)
        val supportScale = EIGHT_NEIGHBOUR_MIN_SUPPORT_SCALE +
            (1f - EIGHT_NEIGHBOUR_MIN_SUPPORT_SCALE) * supportFraction
        val blend = EIGHT_NEIGHBOUR_BASE_BLEND +
            EIGHT_NEIGHBOUR_SHADOW_BOOST * shadowWeight
        return centerY + (localAverage - centerY) * blend *
            strengthScale.coerceIn(0f, 1f) * supportScale
    }

    internal fun denoiseLuminanceEightNeighbourForTest(
        center: Int,
        upperLeft: Int,
        above: Int,
        upperRight: Int,
        left: Int,
        right: Int,
        lowerLeft: Int,
        below: Int,
        lowerRight: Int
    ): Float = denoiseLuminanceEightNeighbour(
        center,
        upperLeft,
        above,
        upperRight,
        left,
        right,
        lowerLeft,
        below,
        lowerRight
    )

    private fun enhancePixel(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int,
        regionMaskOverride: Int = -1,
        flashCapture: Boolean = false
    ): Int {
        val red = (center ushr 16) and 0xff
        val green = (center ushr 8) and 0xff
        val blue = center and 0xff
        val centerY = luminance(red, green, blue)
        val regionMask = if (regionMaskOverride >= 0) {
            AdaptivePhotoRegionClassifier.refineMaskForPixel(center, regionMaskOverride)
        } else {
            AdaptivePhotoRegionClassifier.classify(
                center, left, right, above, below,
                upperLeft, upperRight, lowerLeft, lowerRight
            )
        }
        val isSkin = (regionMask and AdaptivePhotoRegionClassifier.SKIN) != 0
        val isLandscape = (regionMask and AdaptivePhotoRegionClassifier.LANDSCAPE) != 0
        val isFineTexture = (regionMask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0

        // Skin stays natural and avoids a saturation lift. When the same block
        // also contains genuine multidirectional detail (pores, brows, facial
        // hair or hair edges), use a middle setting instead of suppressing all
        // detail with the flat-skin profile. Texture-only and landscape blocks
        // retain their own restrained profiles.
        val hasSkinTexture = isSkin && isFineTexture
        val chromaBlend = when {
            hasSkinTexture -> CHROMA_DENOISE_BLEND * SKIN_TEXTURE_CHROMA_DENOISE_SCALE
            isSkin -> CHROMA_DENOISE_BLEND * 0.38f
            isFineTexture -> CHROMA_DENOISE_BLEND * 0.72f
            isLandscape -> CHROMA_DENOISE_BLEND * 0.78f
            else -> CHROMA_DENOISE_BLEND
        }
        val lumaDenoiseScale = when {
            hasSkinTexture -> SKIN_TEXTURE_LUMA_DENOISE_SCALE
            isSkin -> 0.38f
            isFineTexture -> 0.68f
            isLandscape -> 0.82f
            else -> 1f
        }
        val sharpenScale = when {
            hasSkinTexture -> SKIN_TEXTURE_SHARPEN_SCALE
            isSkin -> 0.42f
            isFineTexture -> 0.96f
            isLandscape -> 0.88f
            else -> 1f
        }
        val saturation = when {
            isSkin -> 1f
            isFineTexture -> 1f
            isLandscape -> 1.02f
            else -> 1.035f
        }

        var chromaRedSum = (red - centerY)
        var chromaGreenSum = (green - centerY)
        var chromaBlueSum = (blue - centerY)
        var similarWeight = 1f

        val upperLeftY = luminanceOf(upperLeft)
        val upperRightY = luminanceOf(upperRight)
        val lowerLeftY = luminanceOf(lowerLeft)
        val lowerRightY = luminanceOf(lowerRight)
        val leftY = luminanceOf(left)
        if (abs(leftY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, left, leftY)
        ) {
            chromaRedSum += component(left, 16) - leftY
            chromaGreenSum += component(left, 8) - leftY
            chromaBlueSum += (left and 0xff) - leftY
            similarWeight += 1f
        }
        val rightY = luminanceOf(right)
        if (abs(rightY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, right, rightY)
        ) {
            chromaRedSum += component(right, 16) - rightY
            chromaGreenSum += component(right, 8) - rightY
            chromaBlueSum += (right and 0xff) - rightY
            similarWeight += 1f
        }
        val aboveY = luminanceOf(above)
        if (abs(aboveY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, above, aboveY)
        ) {
            chromaRedSum += component(above, 16) - aboveY
            chromaGreenSum += component(above, 8) - aboveY
            chromaBlueSum += (above and 0xff) - aboveY
            similarWeight += 1f
        }
        val belowY = luminanceOf(below)
        if (abs(belowY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, below, belowY)
        ) {
            chromaRedSum += component(below, 16) - belowY
            chromaGreenSum += component(below, 8) - belowY
            chromaBlueSum += (below and 0xff) - belowY
            similarWeight += 1f
        }

        // Diagonal neighbours carry less spatial weight than direct neighbours,
        // but add useful evidence around diagonal colour transitions. The same
        // joint luma/chroma gate prevents a similarly bright, differently
        // coloured surface from bleeding into the centre pixel.
        if (abs(upperLeftY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, upperLeft, upperLeftY)
        ) {
            chromaRedSum += (component(upperLeft, 16) - upperLeftY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaGreenSum += (component(upperLeft, 8) - upperLeftY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaBlueSum += ((upperLeft and 0xff) - upperLeftY) * DIAGONAL_NEIGHBOUR_WEIGHT
            similarWeight += DIAGONAL_NEIGHBOUR_WEIGHT
        }
        if (abs(upperRightY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, upperRight, upperRightY)
        ) {
            chromaRedSum += (component(upperRight, 16) - upperRightY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaGreenSum += (component(upperRight, 8) - upperRightY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaBlueSum += ((upperRight and 0xff) - upperRightY) * DIAGONAL_NEIGHBOUR_WEIGHT
            similarWeight += DIAGONAL_NEIGHBOUR_WEIGHT
        }
        if (abs(lowerLeftY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, lowerLeft, lowerLeftY)
        ) {
            chromaRedSum += (component(lowerLeft, 16) - lowerLeftY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaGreenSum += (component(lowerLeft, 8) - lowerLeftY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaBlueSum += ((lowerLeft and 0xff) - lowerLeftY) * DIAGONAL_NEIGHBOUR_WEIGHT
            similarWeight += DIAGONAL_NEIGHBOUR_WEIGHT
        }
        if (abs(lowerRightY - centerY) <= CHROMA_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, lowerRight, lowerRightY)
        ) {
            chromaRedSum += (component(lowerRight, 16) - lowerRightY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaGreenSum += (component(lowerRight, 8) - lowerRightY) * DIAGONAL_NEIGHBOUR_WEIGHT
            chromaBlueSum += ((lowerRight and 0xff) - lowerRightY) * DIAGONAL_NEIGHBOUR_WEIGHT
            similarWeight += DIAGONAL_NEIGHBOUR_WEIGHT
        }

        val blend = chromaBlend
        val chromaRed = (red - centerY) +
            (chromaRedSum / similarWeight - (red - centerY)) * blend
        val chromaGreen = (green - centerY) +
            (chromaGreenSum / similarWeight - (green - centerY)) * blend
        val chromaBlue = (blue - centerY) +
            (chromaBlueSum / similarWeight - (blue - centerY)) * blend

        // Denoise the luminance gently in locally consistent areas before
        // sharpening. Using the denoised value here avoids re-amplifying the
        // small fluctuations that this spatial filter just reduced.
        val denoisedY = denoiseLuminanceEightNeighbour(
            center,
            upperLeft, above, upperRight,
            left, right,
            lowerLeft, below, lowerRight,
            strengthScale = lumaDenoiseScale
        )

        // A restrained luma unsharp mask only acts on contrast transitions;
        // low-amplitude changes are left alone to avoid emphasizing fine noise.
        val neighbourAverage = (leftY + rightY + aboveY + belowY) * 0.25f
        val detail = denoisedY - neighbourAverage
        val sharpenAmount = ((abs(detail) - SHARPEN_THRESHOLD) / 22f)
            .coerceIn(0f, 1f) * MAX_SHARPEN_AMOUNT * sharpenScale
        // Limit the requested unsharp-mask gain against the local 3x3 luma range.
        // This retains edge definition without allowing a large isolated halo
        // around a strong edge or amplification of tiny low-contrast fluctuations.
        val localMinimum = minOf(
            centerY, leftY, rightY, aboveY, belowY,
            upperLeftY, upperRightY, lowerLeftY, lowerRightY
        )
        val localMaximum = maxOf(
            centerY, leftY, rightY, aboveY, belowY,
            upperLeftY, upperRightY, lowerLeftY, lowerRightY
        )
        val sharpenDelta = limitSharpenDelta(detail * sharpenAmount, localMaximum - localMinimum)
        val sharpenedY = denoisedY + sharpenDelta

        // Very mild toe/contrast shaping. This cannot recreate clipped detail;
        // it only makes the already-rendered JPEG a little less flat.
        val normalized = (sharpenedY / 255f).coerceIn(0f, 1f)
        val contrasted = (sharpenedY - 128f) * 1.025f + 128f
        val shadowLift = 2.2f * (1f - normalized) * (1f - normalized)
        val highlightShoulder = 2.0f * normalized * normalized * normalized * (1f - normalized)
        val outputY = (contrasted + shadowLift - highlightShoulder).coerceIn(0f, 255f)
        val skinConfirmedByColour = AdaptivePhotoRegionClassifier.isSkinLikeForTest(center)
        val flashProtectedY = if (flashCapture && isSkin && skinConfirmedByColour) {
            applyFlashSkinHighlightShoulder(outputY)
        } else {
            outputY
        }

        // Regional saturation policy is deliberately restrained, especially on skin.
        val outRed = (flashProtectedY + chromaRed * saturation).coerceIn(0f, 255f).toInt()
        val outGreen = (flashProtectedY + chromaGreen * saturation).coerceIn(0f, 255f).toInt()
        val outBlue = (flashProtectedY + chromaBlue * saturation).coerceIn(0f, 255f).toInt()
        return (center and -0x1000000) or (outRed shl 16) or (outGreen shl 8) or outBlue
    }

    internal fun limitSharpenDeltaForTest(requestedDelta: Float, localLumaRange: Float): Float =
        limitSharpenDelta(requestedDelta, localLumaRange)

    private fun limitSharpenDelta(requestedDelta: Float, localLumaRange: Float): Float {
        if (!requestedDelta.isFinite() || !localLumaRange.isFinite()) return 0f
        val maximumDelta = localLumaRange.coerceAtLeast(0f) * MAX_SHARPEN_LOCAL_RANGE_FRACTION
        return requestedDelta.coerceIn(-maximumDelta, maximumDelta)
    }

    private fun applyFlashSkinHighlightShoulder(luminance: Float): Float {
        val range = 255f - FLASH_SKIN_HIGHLIGHT_START
        if (!luminance.isFinite() || range <= 0f) return luminance
        val amount = ((luminance - FLASH_SKIN_HIGHLIGHT_START) / range).coerceIn(0f, 1f)
        val smoothKnee = amount * amount * (3f - 2f * amount)
        return (luminance - FLASH_SKIN_HIGHLIGHT_MAX_REDUCTION * smoothKnee).coerceAtLeast(0f)
    }

    internal fun normalizeJpegQuality(requestedQuality: Int): Int =
        requestedQuality.coerceIn(1, 100)

    /**
     * Luminance smoothing uses the same two-part edge test as chroma smoothing:
     * pixels must be close in luma and in colour residuals. This stops a
     * similarly bright but differently coloured surface from contributing to
     * the local luminance estimate.
     */
    private fun isLuminanceNeighbourCompatible(
        center: Int,
        centerY: Float,
        neighbour: Int,
        neighbourY: Float
    ): Boolean =
        abs(neighbourY - centerY) <= LUMA_DENOISE_SIMILARITY_THRESHOLD &&
            isChromaNeighbourSimilar(center, centerY, neighbour, neighbourY)

    /**
     * Rejects same-brightness neighbours that belong to a different colour
     * surface. Chroma is represented by red/blue residuals relative to luma,
     * so small colour noise remains eligible while strong hue boundaries do not
     * bleed into the centre pixel during denoising.
     */
    private fun isChromaNeighbourSimilar(
        center: Int,
        centerY: Float,
        neighbour: Int,
        neighbourY: Float
    ): Boolean {
        val redResidualDifference = abs(
            (component(center, 16) - centerY) -
                (component(neighbour, 16) - neighbourY)
        )
        val blueResidualDifference = abs(
            (component(center, 0) - centerY) -
                (component(neighbour, 0) - neighbourY)
        )
        return max(redResidualDifference, blueResidualDifference) <=
            CHROMA_RESIDUAL_SIMILARITY_THRESHOLD
    }

    internal fun chromaNeighbourCompatibleForTest(center: Int, neighbour: Int): Boolean =
        isChromaNeighbourSimilar(
            center, luminanceOf(center), neighbour, luminanceOf(neighbour)
        )

    private fun component(pixel: Int, shift: Int) = (pixel ushr shift) and 0xff

    private fun luminanceOf(pixel: Int): Float =
        luminance(component(pixel, 16), component(pixel, 8), pixel and 0xff)

    private fun luminance(red: Int, green: Int, blue: Int): Float =
        red * 0.2126f + green * 0.7152f + blue * 0.0722f
}
