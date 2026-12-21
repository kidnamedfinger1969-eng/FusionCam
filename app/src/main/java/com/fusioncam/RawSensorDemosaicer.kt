package com.fusioncam

/**
 * Small, deterministic nearest-sample Bayer demosaicer for a single-channel Bayer
 * RAW mosaic. Input calibration is delegated to RawSensorMosaicReader; this
 * stage only reconstructs missing colour channels.
 *
 * The output is interleaved, linear RGB in the 0..1 range. It is not yet a
 * display-ready image: white balance, camera colour transform, tone mapping,
 * denoising and output encoding are separate stages.
 */
internal class RawSensorDemosaicer(
    private val reader: RawSensorMosaicReader
) {
    data class RgbImage(
        val width: Int,
        val height: Int,
        /** Interleaved R, G, B floats, row-major. */
        val pixels: FloatArray
    ) {
        init {
            require(width > 0 && height > 0)
            require(pixels.size.toLong() == width.toLong() * height.toLong() * 3L)
        }

        fun redAt(x: Int, y: Int): Float = pixels[index(x, y)]
        fun greenAt(x: Int, y: Int): Float = pixels[index(x, y) + 1]
        fun blueAt(x: Int, y: Int): Float = pixels[index(x, y) + 2]

        private fun index(x: Int, y: Int): Int {
            require(x in 0 until width && y in 0 until height)
            return (y * width + x) * 3
        }
    }

    /**
     * Reconstructs RGB by averaging the nearest available CFA samples for
     * each missing channel. A 5x5 search handles all four Bayer layouts and
     * image borders without reading outside the mosaic.
     */
    fun demosaic(): RgbImage {
        val width = reader.width
        val height = reader.height
        require(width >= 2 && height >= 2) {
            "Bayer demosaicing requires at least a 2x2 image."
        }
        val pixelCount = width.toLong() * height.toLong()
        val outputSize = pixelCount * 3L
        require(outputSize <= Int.MAX_VALUE && pixelCount <= Int.MAX_VALUE) {
            "Demosaiced image is too large for a single JVM array."
        }

        // Keep only the rows needed by the 5x5 neighbourhood. A full-frame
        // FloatArray + ByteArray cache costs another five bytes per sensor
        // pixel; on a 12 MP phone image that is roughly 60 MiB of extra peak
        // memory. A five-row ring preserves the same one-time calibration
        // while keeping scratch memory proportional to image width.
        val ringHeight = minOf(height, SEARCH_RADIUS * 2 + 1)
        val ringSize = width.toLong() * ringHeight.toLong()
        require(ringSize <= Int.MAX_VALUE) { "RAW row cache is too large for a single JVM array." }
        val mosaicRows = FloatArray(ringSize.toInt())
        val colourRows = ByteArray(ringSize.toInt())
        var nextRowToLoad = 0

        fun loadRow(row: Int) {
            val slotOffset = (row % ringHeight) * width
            for (x in 0 until width) {
                val index = slotOffset + x
                mosaicRows[index] = reader.normalizedSampleAt(x, row)
                colourRows[index] = reader.colorAt(x, row).ordinal.toByte()
            }
        }

        val output = FloatArray(outputSize.toInt())
        for (y in 0 until height) {
            val requiredBottom = minOf(height - 1, y + SEARCH_RADIUS)
            while (nextRowToLoad <= requiredBottom) {
                loadRow(nextRowToLoad)
                nextRowToLoad++
            }
            for (x in 0 until width) {
                val offset = (y * width + x) * 3
                output[offset] = interpolate(x, y, RawSensorMosaicReader.SiteColor.RED, mosaicRows, colourRows, ringHeight)
                output[offset + 1] = interpolate(x, y, RawSensorMosaicReader.SiteColor.GREEN, mosaicRows, colourRows, ringHeight)
                output[offset + 2] = interpolate(x, y, RawSensorMosaicReader.SiteColor.BLUE, mosaicRows, colourRows, ringHeight)
            }
        }
        return RgbImage(width, height, output)
    }

    private fun interpolate(
        x: Int,
        y: Int,
        target: RawSensorMosaicReader.SiteColor,
        mosaicRows: FloatArray,
        colourRows: ByteArray,
        ringHeight: Int
    ): Float {
        var nearestDistance = Int.MAX_VALUE
        var sum = 0f
        var count = 0
        val left = maxOf(0, x - SEARCH_RADIUS)
        val right = minOf(reader.width - 1, x + SEARCH_RADIUS)
        val top = maxOf(0, y - SEARCH_RADIUS)
        val bottom = minOf(reader.height - 1, y + SEARCH_RADIUS)

        for (sampleY in top..bottom) {
            val rowOffset = (sampleY % ringHeight) * reader.width
            var sampleIndex = rowOffset + left
            for (sampleX in left..right) {
                if (colourRows[sampleIndex].toInt() == target.ordinal) {
                    val dx = sampleX - x
                    val dy = sampleY - y
                    val distance = dx * dx + dy * dy
                    if (distance < nearestDistance) {
                        nearestDistance = distance
                        sum = mosaicRows[sampleIndex]
                        count = 1
                    } else if (distance == nearestDistance) {
                        sum += mosaicRows[sampleIndex]
                        count++
                    }
                }
                sampleIndex++
            }
        }

        check(count > 0) { "No $target CFA samples are available near ($x, $y)." }
        return sum / count
    }

    companion object {
        private const val SEARCH_RADIUS = 2
    }
}
