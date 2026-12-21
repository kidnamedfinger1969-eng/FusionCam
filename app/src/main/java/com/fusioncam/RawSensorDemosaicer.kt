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

        // Calibrate each mosaic sample and resolve its CFA colour once. The
        // previous inner loop repeatedly decoded strides, black levels and CFA
        // positions for every neighbouring output pixel. On full-resolution
        // RAW frames that multiplied sensor reads and metadata work needlessly.
        val mosaic = FloatArray(pixelCount.toInt())
        val colours = ByteArray(pixelCount.toInt())
        for (y in 0 until height) {
            var index = y * width
            for (x in 0 until width) {
                mosaic[index] = reader.normalizedSampleAt(x, y)
                colours[index] = reader.colorAt(x, y).ordinal.toByte()
                index++
            }
        }

        val output = FloatArray(outputSize.toInt())
        for (y in 0 until height) {
            for (x in 0 until width) {
                val offset = (y * width + x) * 3
                output[offset] = interpolate(x, y, RawSensorMosaicReader.SiteColor.RED, mosaic, colours)
                output[offset + 1] = interpolate(x, y, RawSensorMosaicReader.SiteColor.GREEN, mosaic, colours)
                output[offset + 2] = interpolate(x, y, RawSensorMosaicReader.SiteColor.BLUE, mosaic, colours)
            }
        }
        return RgbImage(width, height, output)
    }

    private fun interpolate(
        x: Int,
        y: Int,
        target: RawSensorMosaicReader.SiteColor,
        mosaic: FloatArray,
        colours: ByteArray
    ): Float {
        var nearestDistance = Int.MAX_VALUE
        var sum = 0f
        var count = 0
        val left = maxOf(0, x - SEARCH_RADIUS)
        val right = minOf(reader.width - 1, x + SEARCH_RADIUS)
        val top = maxOf(0, y - SEARCH_RADIUS)
        val bottom = minOf(reader.height - 1, y + SEARCH_RADIUS)

        for (sampleY in top..bottom) {
            var sampleIndex = sampleY * reader.width + left
            for (sampleX in left..right) {
                if (colours[sampleIndex].toInt() == target.ordinal) {
                    val dx = sampleX - x
                    val dy = sampleY - y
                    val distance = dx * dx + dy * dy
                    if (distance < nearestDistance) {
                        nearestDistance = distance
                        sum = mosaic[sampleIndex]
                        count = 1
                    } else if (distance == nearestDistance) {
                        sum += mosaic[sampleIndex]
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
