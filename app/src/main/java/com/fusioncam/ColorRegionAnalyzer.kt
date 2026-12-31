package com.fusioncam

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lightweight, deterministic RGB region-feature estimator.
 *
 * This is an initial on-device heuristic, not a trained semantic model:
 * it reports colour candidates and local texture statistics with confidence.
 * Callers must treat uncertain results as OTHER and must not apply aggressive
 * skin/landscape-specific rendering from a low-confidence label.
 *
 * Input pixels are opaque or ARGB ints in Android's standard sRGB encoding.
 */
internal object ColorRegionAnalyzer {
    private const val MIN_CONFIDENCE = 0.18f
    private const val MIN_REGION_NEIGHBOUR_AGREEMENT = 2

    enum class Region {
        SKIN_LIKE,
        VEGETATION_LIKE,
        SKY_LIKE,
        OTHER
    }

    enum class Texture {
        SMOOTH,
        MODERATE,
        DETAILED
    }

    data class Reading(
        val region: Region,
        val regionConfidence: Float,
        val texture: Texture,
        val localLumaStdDev: Float,
        val edgeStrength: Float
    )

    /**
     * Classifies a centre pixel using chroma plus a small spatial neighbourhood.
     * Neighbours should be from the same image and preferably edge-aware sampled.
     */
    fun analyze(
        center: Int,
        neighbors: IntArray
    ): Reading {
        val red = channel(center, 16)
        val green = channel(center, 8)
        val blue = channel(center, 0)

        val cb = 128f - 0.168736f * red - 0.331264f * green + 0.5f * blue
        val cr = 128f + 0.5f * red - 0.418688f * green - 0.081312f * blue

        val skinCb = rangeConfidence(cb, 78f, 132f)
        val skinCr = rangeConfidence(cr, 132f, 182f)
        val skinHueOrder = if (red >= green && green >= blue - 2 && cr >= 132f) 1f else 0f
        val skinConfidence = (skinCb * skinCr * skinHueOrder).coerceIn(0f, 1f)

        val greenDominance = ((green - maxOf(red, blue)).toFloat() / 72f)
            .coerceIn(0f, 1f)
        val vegetationConfidence = if (green >= 38) greenDominance else 0f

        val blueDominance = ((blue - maxOf(red, green)).toFloat() / 76f)
            .coerceIn(0f, 1f)
        val skyConfidence = if (blue >= 65 && green >= 65) blueDominance else 0f

        val candidates = listOf(
            Region.SKIN_LIKE to skinConfidence,
            Region.VEGETATION_LIKE to vegetationConfidence,
            Region.SKY_LIKE to skyConfidence
        ).sortedByDescending { it.second }
        val winner = candidates.first()
        val runnerUp = candidates.getOrNull(1)?.second ?: 0f
        var confidence = (winner.second - runnerUp * 0.45f).coerceIn(0f, 1f)
        var region = if (confidence >= MIN_CONFIDENCE) winner.first else Region.OTHER

        // A single warm/green/blue pixel is not enough to activate regional
        // rendering. Require a simple majority of cross-neighbours to carry
        // the same cue, then fade confidence near region edges.
        if (region != Region.OTHER && neighbors.isNotEmpty()) {
            val expectedCode = regionCode(region)
            val matching = neighbors.count { classifyRegionCode(it) == expectedCode }
            val required = (neighbors.size + 1) / 2
            if (matching < required) {
                region = Region.OTHER
                confidence = 0f
            } else {
                confidence *= matching.toFloat() / neighbors.size
            }
        }

        val lumas = FloatArray(neighbors.size + 1)
        lumas[0] = luma(red, green, blue)
        neighbors.forEachIndexed { index, pixel ->
            lumas[index + 1] = luma(channel(pixel, 16), channel(pixel, 8), channel(pixel, 0))
        }
        val mean = lumas.average().toFloat()
        val variance = lumas.map { value ->
            val delta = value - mean
            delta * delta
        }.average().toFloat()
        val stdDev = sqrt(variance.coerceAtLeast(0f))
        val edgeStrength = if (neighbors.isEmpty()) 0f else
            neighbors.map { abs(lumaOf(it) - lumas[0]) }.average().toFloat()

        val texture = when {
            stdDev < 5.5f && edgeStrength < 7f -> Texture.SMOOTH
            stdDev < 19f && edgeStrength < 24f -> Texture.MODERATE
            else -> Texture.DETAILED
        }

        return Reading(region, confidence, texture, stdDev, edgeStrength)
    }


    /**
     * Allocation-free profile for the row-streamed JPEG renderer.
     * Low confidence falls back to neutral processing. Packed result:
     * low two bits = region (0 other, 1 skin, 2 vegetation, 3 sky);
     * next two bits = texture (0 smooth, 1 moderate, 2 detailed);
     * bits 4..7 = quantized region confidence (0..15).
     */
    internal fun processingProfile(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int
    ): Int {
        val red = channel(center, 16)
        val green = channel(center, 8)
        val blue = channel(center, 0)
        val cb = 128f - 0.168736f * red - 0.331264f * green + 0.5f * blue
        val cr = 128f + 0.5f * red - 0.418688f * green - 0.081312f * blue
        val skinCb = rangeConfidence(cb, 78f, 132f)
        val skinCr = rangeConfidence(cr, 132f, 182f)
        val skinHueOrder = if (red >= green && green >= blue - 2 && cr >= 132f) 1f else 0f
        val skin = (skinCb * skinCr * skinHueOrder).coerceIn(0f, 1f)
        val vegetation = if (green >= 38)
            ((green - maxOf(red, blue)).toFloat() / 72f).coerceIn(0f, 1f) else 0f
        val sky = if (blue >= 65 && green >= 65)
            ((blue - maxOf(red, green)).toFloat() / 76f).coerceIn(0f, 1f) else 0f

        var best = skin
        var region = 1
        var second = 0f
        if (vegetation > best) {
            second = best
            best = vegetation
            region = 2
        } else {
            second = maxOf(second, vegetation)
        }
        if (sky > best) {
            second = best
            best = sky
            region = 3
        } else {
            second = maxOf(second, sky)
        }
        var confidence = (best - second * 0.45f).coerceIn(0f, 1f)
        if (confidence < MIN_CONFIDENCE) region = 0

        // Verify colour-region cues in the surrounding cross-neighbourhood.
        // Confidence fades with local agreement so boundaries remain conservative.
        if (region != 0) {
            var matchingNeighbours = 0
            if (classifyRegionCode(left) == region) matchingNeighbours++
            if (classifyRegionCode(right) == region) matchingNeighbours++
            if (classifyRegionCode(above) == region) matchingNeighbours++
            if (classifyRegionCode(below) == region) matchingNeighbours++
            if (matchingNeighbours < MIN_REGION_NEIGHBOUR_AGREEMENT) {
                region = 0
                confidence = 0f
            } else {
                confidence *= matchingNeighbours * 0.25f
                if (confidence < MIN_CONFIDENCE) region = 0
            }
        }

        val centerY = luma(red, green, blue)
        val leftY = lumaOf(left)
        val rightY = lumaOf(right)
        val aboveY = lumaOf(above)
        val belowY = lumaOf(below)
        val sum = centerY + leftY + rightY + aboveY + belowY
        val mean = sum / 5f
        val sumSquares = centerY * centerY + leftY * leftY + rightY * rightY +
            aboveY * aboveY + belowY * belowY
        val variance = (sumSquares / 5f - mean * mean).coerceAtLeast(0f)
        // Compare variance against squared thresholds to avoid a square root
        // for every pixel in a multi-megapixel image.
        val edge = (abs(leftY - centerY) + abs(rightY - centerY) +
            abs(aboveY - centerY) + abs(belowY - centerY)) * 0.25f
        val texture = when {
            variance < 30.25f && edge < 7f -> 0
            variance < 361f && edge < 24f -> 1
            else -> 2
        }
        // Preserve a compact confidence value so the renderer can fade its
        // region-specific adjustments instead of creating hard mask boundaries.
        val confidenceCode = if (region == 0) 0 else (confidence * 15f).toInt().coerceIn(0, 15)
        return region or (texture shl 2) or (confidenceCode shl 4)
    }

    /**
     * Full 3x3 processing profile used by the production JPEG and HDR renderers.
     * Colour-region confidence still uses the conservative cross-neighbour check;
     * texture uses all eight neighbours to distinguish repeated detail from
     * isolated edges and unstructured high-frequency noise.
     */
    internal fun processingProfile(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int
    ): Int {
        val base = processingProfile(center, left, right, above, below)
        val texture = classifyTextureCode(
            center, left, right, above, below,
            upperLeft, upperRight, lowerLeft, lowerRight
        )
        return (base and 0xF3) or (texture shl 2)
    }

    /**
     * Recognises repeated local structure rather than treating every strong
     * gradient as fine texture. Repeated A-B-A runs in multiple neighbouring
     * rows/columns are a conservative cue for hair, fabric, foliage and other
     * fine patterns; noise-like high edge density without repetition is not
     * promoted to DETAILED.
     *
     * This method deliberately uses scalar locals only: it is called for every
     * output pixel and must not allocate arrays or collections.
     */
    private fun classifyTextureCode(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int
    ): Int {
        val c = lumaOf(center)
        val l = lumaOf(left)
        val r = lumaOf(right)
        val a = lumaOf(above)
        val b = lumaOf(below)
        val ul = lumaOf(upperLeft)
        val ur = lumaOf(upperRight)
        val ll = lumaOf(lowerLeft)
        val lr = lumaOf(lowerRight)

        val minimum = minOf(
            minOf(minOf(ul, a), ur),
            minOf(minOf(l, c), r),
            minOf(minOf(ll, b), lr)
        )
        val maximum = maxOf(
            maxOf(maxOf(ul, a), ur),
            maxOf(maxOf(l, c), r),
            maxOf(maxOf(ll, b), lr)
        )
        val range = maximum - minimum

        var edgeCount = 0
        // Six horizontal and six vertical adjacent-pixel comparisons.
        if (abs(ul - a) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(a - ur) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(l - c) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(c - r) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(ll - b) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(b - lr) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(ul - l) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(l - ll) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(a - c) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(c - b) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(ur - r) >= TEXTURE_EDGE_THRESHOLD) edgeCount++
        if (abs(r - lr) >= TEXTURE_EDGE_THRESHOLD) edgeCount++

        val repeatedRows =
            (if (repeatedTextureRun(ul, a, ur)) 1 else 0) +
                (if (repeatedTextureRun(l, c, r)) 1 else 0) +
                (if (repeatedTextureRun(ll, b, lr)) 1 else 0)
        val repeatedColumns =
            (if (repeatedTextureRun(ul, l, ll)) 1 else 0) +
                (if (repeatedTextureRun(a, c, b)) 1 else 0) +
                (if (repeatedTextureRun(ur, r, lr)) 1 else 0)
        val repeatedRuns = repeatedRows + repeatedColumns

        return when {
            range < TEXTURE_MIN_RANGE && edgeCount <= 1 -> 0
            range <= TEXTURE_MAX_RANGE && repeatedRuns >= 2 && edgeCount >= 4 -> 2
            // A lone edge or a small number of transitions receives only the
            // restrained moderate-detail response, never the full detail boost.
            edgeCount in 2..8 -> 1
            // Dense irregular transitions are more likely noise/compression
            // grain than recoverable structure. Keep sharpening conservative.
            else -> 0
        }
    }

    private fun repeatedTextureRun(first: Float, middle: Float, last: Float): Boolean =
        abs(first - last) <= TEXTURE_REPEAT_TOLERANCE &&
            abs(first - middle) >= TEXTURE_EDGE_THRESHOLD &&
            abs(middle - last) >= TEXTURE_EDGE_THRESHOLD

    private const val TEXTURE_EDGE_THRESHOLD = 8f
    private const val TEXTURE_REPEAT_TOLERANCE = 7f
    private const val TEXTURE_MIN_RANGE = 6f
    private const val TEXTURE_MAX_RANGE = 220f

    /**
     * Returns the conservative colour cue for one pixel using the same thresholds
     * as processingProfile(). This is used only for local agreement checks and
     * avoids allocating objects in the full-resolution render path.
     */
    private fun classifyRegionCode(pixel: Int): Int {
        val red = channel(pixel, 16)
        val green = channel(pixel, 8)
        val blue = channel(pixel, 0)

        // The centre pixel already passed the full chroma-confidence test.
        // Neighbours use cheap channel-order cues only: this keeps the extra
        // boundary check light enough for the per-pixel JPEG/HDR render loops.
        return when {
            red > green && green >= blue - 2 -> 1
            green >= 38 && green > red && green > blue -> 2
            blue >= 65 && green >= 65 && blue > red && blue > green -> 3
            else -> 0
        }
    }
    private fun regionCode(region: Region): Int = when (region) {
        Region.SKIN_LIKE -> 1
        Region.VEGETATION_LIKE -> 2
        Region.SKY_LIKE -> 3
        Region.OTHER -> 0
    }

    private fun rangeConfidence(value: Float, low: Float, high: Float): Float {
        if (value < low - 12f || value > high + 12f) return 0f
        return when {
            value < low -> (value - (low - 12f)) / 12f
            value > high -> ((high + 12f) - value) / 12f
            else -> 1f
        }.coerceIn(0f, 1f)
    }

    private fun channel(pixel: Int, shift: Int) = (pixel ushr shift) and 0xff

    private fun lumaOf(pixel: Int): Float =
        luma(channel(pixel, 16), channel(pixel, 8), channel(pixel, 0))

    private fun luma(red: Int, green: Int, blue: Int): Float =
        red * 0.2126f + green * 0.7152f + blue * 0.0722f
}
