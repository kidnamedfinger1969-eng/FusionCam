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
        // Each pixel occupies three Float entries. Check before multiplying
        // so even extreme dimensions cannot overflow the size calculation.
        require(pixelCount <= Int.MAX_VALUE / 3L) {
            "Demosaiced image is too large for a single JVM pixel array."
        }
        val outputSize = pixelCount * 3L

        // Build the nearest CFA offsets once per parity/channel. At most a
        // handful of candidates are visited for ordinary interior pixels.
        val candidates = buildCandidateOffsets()
        // A five-row ring keeps scratch memory proportional to image width
        // rather than retaining a second full-frame mosaic and colour map.
        val ringHeight = minOf(height, SEARCH_RADIUS * 2 + 1)
        val ringSize = width.toLong() * ringHeight.toLong()
        require(ringSize <= Int.MAX_VALUE) { "RAW row cache is too large for a single JVM array." }
        val mosaicRows = FloatArray(ringSize.toInt())
        var nextRowToLoad = 0

        fun loadRow(row: Int) {
            // Normalize in one pass with frame calibration and bounds resolved
            // once per row, rather than re-reading metadata for every pixel.
            val slotOffset = (row % ringHeight) * width
            reader.normalizedRowInto(row, mosaicRows, slotOffset)
        }

        val output = FloatArray(outputSize.toInt())
        // Resolve the vertical neighbourhood once per output row, rather than
        // calculating ring-buffer modulo for every colour candidate.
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
                val offset = (y * width + x) * 3
                val siteCandidates = candidates[parityRow + (x and 1)]
                output[offset] = interpolate(x, y, width, siteCandidates[RawSensorMosaicReader.SiteColor.RED.ordinal], mosaicRows, rowOffsets)
                output[offset + 1] = interpolate(x, y, width, siteCandidates[RawSensorMosaicReader.SiteColor.GREEN.ordinal], mosaicRows, rowOffsets)
                output[offset + 2] = interpolate(x, y, width, siteCandidates[RawSensorMosaicReader.SiteColor.BLUE.ordinal], mosaicRows, rowOffsets)
            }
        }
        return RgbImage(width, height, output)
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
