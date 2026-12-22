package com.fusioncam

/**
 * Deterministic nearest-sample Bayer demosaicer for a single-channel RAW mosaic.
 * Input calibration is delegated to RawSensorMosaicReader; this stage only
 * reconstructs missing colour channels.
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
            val pixelCount = width.toLong() * height.toLong()
            require(pixelCount <= Int.MAX_VALUE / 3L) {
                "RGB image is too large for a single JVM pixel array."
            }
            require(pixels.size.toLong() == pixelCount * 3L)
        }

        fun redAt(x: Int, y: Int): Float = pixels[index(x, y)]
        fun greenAt(x: Int, y: Int): Float = pixels[index(x, y) + 1]
        fun blueAt(x: Int, y: Int): Float = pixels[index(x, y) + 2]

        private fun index(x: Int, y: Int): Int {
            require(x in 0 until width && y in 0 until height)
            return (y * width + x) * 3
        }
    }

    internal val imageWidth: Int get() = reader.width
    internal val imageHeight: Int get() = reader.height

    private data class SampleOffset(val dx: Int, val dy: Int, val distance: Int)

    /**
     * Reconstructs RGB by averaging the nearest available CFA samples.
     * Candidate offsets are precomputed for the four Bayer pixel parities,
     * avoiding repeated 5x5 colour searches in the per-pixel hot loop.
     */
    fun demosaic(): RgbImage {
        val width = reader.width
        val height = reader.height
        require(width >= 2 && height >= 2) {
            "Bayer demosaicing requires at least a 2x2 image."
        }
        val pixelCount = width.toLong() * height.toLong()
        require(pixelCount <= Int.MAX_VALUE / 3L) {
            "Demosaiced image is too large for a single JVM pixel array."
        }
        val output = FloatArray((pixelCount * 3L).toInt())
        forEachRgbRow { y, row ->
            row.copyInto(output, y * width * 3)
        }
        return RgbImage(width, height, output)
    }

    /**
     * Reconstructs one RGB row at a time. The supplied row is reused after
     * the callback returns, so consumers must process it synchronously and
     * must not retain the array. This avoids a full-frame FloatArray when
     * rendering directly to a display buffer.
     */
    fun forEachRgbRow(consumer: (rowIndex: Int, rgbRow: FloatArray) -> Unit) {
        val width = reader.width
        val height = reader.height
        require(width >= 2 && height >= 2) {
            "Bayer demosaicing requires at least a 2x2 image."
        }
        require(width.toLong() * 3L <= Int.MAX_VALUE) {
            "Demosaiced row is too large for a single JVM array."
        }

        val candidates = buildCandidateOffsets()
        val ringHeight = minOf(height, SEARCH_RADIUS * 2 + 1)
        val ringSize = width.toLong() * ringHeight.toLong()
        require(ringSize <= Int.MAX_VALUE) { "RAW row cache is too large for a single JVM array." }
        val mosaicRows = FloatArray(ringSize.toInt())
        val rgbRow = FloatArray(width * 3)
        var nextRowToLoad = 0

        fun loadRow(row: Int) {
            val slotOffset = (row % ringHeight) * width
            reader.normalizedRowInto(row, mosaicRows, slotOffset)
        }

        val rowOffsets = IntArray(SEARCH_RADIUS * 2 + 1)
        for (y in 0 until height) {
            val requiredBottom = minOf(height - 1, y + SEARCH_RADIUS)
            while (nextRowToLoad <= requiredBottom) {
                loadRow(nextRowToLoad)
                nextRowToLoad++
            }
            for (dy in -SEARCH_RADIUS..SEARCH_RADIUS) {
                val sampleY = y + dy
                rowOffsets[dy + SEARCH_RADIUS] =
                    if (sampleY in 0 until height) (sampleY % ringHeight) * width else -1
            }
            val parityRow = (y and 1) * 2
            for (x in 0 until width) {
                val offset = x * 3
                val siteCandidates = candidates[parityRow + (x and 1)]
                rgbRow[offset] = interpolate(
                    x, y, width,
                    siteCandidates[RawSensorMosaicReader.SiteColor.RED.ordinal],
                    mosaicRows, rowOffsets
                )
                rgbRow[offset + 1] = interpolate(
                    x, y, width,
                    siteCandidates[RawSensorMosaicReader.SiteColor.GREEN.ordinal],
                    mosaicRows, rowOffsets
                )
                rgbRow[offset + 2] = interpolate(
                    x, y, width,
                    siteCandidates[RawSensorMosaicReader.SiteColor.BLUE.ordinal],
                    mosaicRows, rowOffsets
                )
            }
            consumer(y, rgbRow)
        }
    }

    private fun buildCandidateOffsets(): Array<Array<Array<SampleOffset>>> =
        Array(4) { parity ->
            val parityX = parity and 1
            val parityY = parity shr 1
            Array(RawSensorMosaicReader.SiteColor.values().size) { targetIndex ->
                val target = RawSensorMosaicReader.SiteColor.values()[targetIndex]
                val offsets = ArrayList<SampleOffset>(8)
                for (dy in -SEARCH_RADIUS..SEARCH_RADIUS) {
                    for (dx in -SEARCH_RADIUS..SEARCH_RADIUS) {
                        if (reader.colorAt((parityX + dx) and 1, (parityY + dy) and 1) == target) {
                            offsets.add(SampleOffset(dx, dy, dx * dx + dy * dy))
                        }
                    }
                }
                offsets.sortedBy { it.distance }.toTypedArray()
            }
        }

    private fun interpolate(
        x: Int,
        y: Int,
        width: Int,
        candidates: Array<SampleOffset>,
        mosaicRows: FloatArray,
        rowOffsets: IntArray
    ): Float {
        var nearestDistance = Int.MAX_VALUE
        var sum = 0f
        var count = 0
        for (candidate in candidates) {
            if (candidate.distance > nearestDistance) break
            val sampleX = x + candidate.dx
            if (sampleX !in 0 until width) continue
            val rowOffset = rowOffsets[candidate.dy + SEARCH_RADIUS]
            if (rowOffset < 0) continue

            if (nearestDistance == Int.MAX_VALUE) nearestDistance = candidate.distance
            sum += mosaicRows[rowOffset + sampleX]
            count++
        }
        check(count > 0) { "No CFA samples are available near ($x, $y)." }
        return sum / count
    }

    companion object {
        private const val SEARCH_RADIUS = 2
    }
}
