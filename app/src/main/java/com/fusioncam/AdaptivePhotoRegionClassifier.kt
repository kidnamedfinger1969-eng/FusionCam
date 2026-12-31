package com.fusioncam

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight, deterministic local-region cues for adaptive JPEG finishing.
 *
 * These are visual heuristics, not semantic AI segmentation. A skin decision
 * requires a skin-like chroma signature plus nearby agreement; landscape cues
 * require a coherent foliage/sky colour neighbourhood; fine texture requires
 * multi-directional local contrast. Unknown regions remain GENERAL.
 *
 * The classifier uses primitive operations only and allocates no objects per
 * pixel, which keeps it suitable for the existing row-streamed CPU pipeline.
 */
internal object AdaptivePhotoRegionClassifier {
    const val SKIN = 1
    const val LANDSCAPE = 1 shl 1
    const val FINE_TEXTURE = 1 shl 2

    /**
     * Selects three evenly spaced samples inside a block. Keeping this rule
     * shared makes the JPEG, HDR and Night Mode region grids spatially agree.
     */
    fun blockSampleCoordinate(blockStart: Int, blockLength: Int, sampleIndex: Int): Int {
        if (blockLength <= 0) return blockStart
        val ordinal = sampleIndex.coerceIn(0, 2)
        return blockStart + ((blockLength - 1) * (ordinal * 2 + 1)) / 6
    }

    /**
     * Combines the nine local cues sampled across one 16x16 block. Each class
     * is voted independently, so skin and fine texture can coexist while one
     * isolated colour/edge sample cannot relabel an entire block.
     */
    fun combineBlockSamples(
        sampleMasks: IntArray,
        offset: Int = 0,
        sampleCount: Int = sampleMasks.size - offset
    ): Int {
        if (offset < 0 || sampleCount <= 0 || offset + sampleCount > sampleMasks.size) return 0
        val requiredVotes = sampleCount / 2 + 1
        var skinVotes = 0
        var landscapeVotes = 0
        var textureVotes = 0
        for (index in offset until offset + sampleCount) {
            val mask = sampleMasks[index]
            if ((mask and SKIN) != 0) skinVotes++
            if ((mask and LANDSCAPE) != 0) landscapeVotes++
            if ((mask and FINE_TEXTURE) != 0) textureVotes++
        }
        var result = 0
        if (skinVotes >= requiredVotes) result = result or SKIN
        if (landscapeVotes >= requiredVotes) result = result or LANDSCAPE
        if (textureVotes >= requiredVotes) result = result or FINE_TEXTURE
        return result
    }

    fun classify(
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
        val skinVotes =
            countSkin(center) + countSkin(left) + countSkin(right) +
                countSkin(above) + countSkin(below) + countSkin(upperLeft) +
                countSkin(upperRight) + countSkin(lowerLeft) + countSkin(lowerRight)
        val centreSkin = isSkinLike(center)
        val skin = centreSkin && skinVotes >= MIN_SKIN_NEIGHBOURS

        val foliageVotes =
            countFoliage(center) + countFoliage(left) + countFoliage(right) +
                countFoliage(above) + countFoliage(below) + countFoliage(upperLeft) +
                countFoliage(upperRight) + countFoliage(lowerLeft) + countFoliage(lowerRight)
        val skyVotes =
            countSky(center) + countSky(left) + countSky(right) +
                countSky(above) + countSky(below) + countSky(upperLeft) +
                countSky(upperRight) + countSky(lowerLeft) + countSky(lowerRight)

        val landscape = !skin && (
            (isFoliageLike(center) && foliageVotes >= MIN_LANDSCAPE_NEIGHBOURS) ||
                (isSkyLike(center) && skyVotes >= MIN_LANDSCAPE_NEIGHBOURS)
            )
        val texture = isFineTexture(
            center, left, right, above, below,
            upperLeft, upperRight, lowerLeft, lowerRight
        )

        var result = 0
        if (skin) result = result or SKIN
        if (landscape) result = result or LANDSCAPE
        if (texture) result = result or FINE_TEXTURE
        return result
    }

    internal fun isSkinLikeForTest(pixel: Int): Boolean = isSkinLike(pixel)
    internal fun isFoliageLikeForTest(pixel: Int): Boolean = isFoliageLike(pixel)
    internal fun isSkyLikeForTest(pixel: Int): Boolean = isSkyLike(pixel)

    /**
     * Refines colour-based block labels at the output pixel. A 16x16 block can
     * contain mixed subjects, so its majority vote must not make a background
     * pixel inherit skin/landscape treatment. Texture is intentionally kept as
     * a block cue because real fine detail can have locally flat pixels.
     *
     * This inexpensive final gate only removes labels; it never invents one.
     */
    fun refineMaskForPixel(pixel: Int, blockMask: Int): Int {
        var refined = blockMask
        if ((refined and SKIN) != 0 && !isSkinLike(pixel)) {
            refined = refined and SKIN.inv()
        }
        if ((refined and LANDSCAPE) != 0 &&
            !isFoliageLike(pixel) && !isSkyLike(pixel)
        ) {
            refined = refined and LANDSCAPE.inv()
        }
        return refined
    }

    private fun countSkin(pixel: Int): Int = if (isSkinLike(pixel)) 1 else 0
    private fun countFoliage(pixel: Int): Int = if (isFoliageLike(pixel)) 1 else 0
    private fun countSky(pixel: Int): Int = if (isSkyLike(pixel)) 1 else 0

    /**
     * Broad YCbCr skin-colour gate with a red-over-green relationship. Nearby
     * agreement is checked by classify() to avoid reacting to one orange pixel.
     * It is intentionally conservative and cannot identify every skin tone or
     * reliably distinguish skin from all similarly coloured materials.
     */
    private fun isSkinLike(pixel: Int): Boolean {
        val red = component(pixel, 16)
        val green = component(pixel, 8)
        val blue = component(pixel, 0)
        val luma = red * 0.299f + green * 0.587f + blue * 0.114f
        // Neutral greys share the broad Cb/Cr skin range; require a modest
        // warm red-over-green separation before accepting the colour cue.
        if (luma < 18f || luma > 247f || red < green + MIN_SKIN_RED_GREEN_GAP) return false

        val cb = 128f - 0.168736f * red - 0.331264f * green + 0.5f * blue
        val cr = 128f + 0.5f * red - 0.418688f * green - 0.081312f * blue
        return cb in 72f..137f && cr in 126f..184f && green >= blue * 0.72f
    }

    /** A foliage-like green cue; not sufficient alone without neighbourhood agreement. */
    private fun isFoliageLike(pixel: Int): Boolean {
        val red = component(pixel, 16)
        val green = component(pixel, 8)
        val blue = component(pixel, 0)
        return green - red >= 6 && green - blue >= 5 &&
            green >= red * 1.035f && green >= blue * 1.025f &&
            max(green, max(red, blue)) - min(green, min(red, blue)) >= 18
    }

    /** A blue-sky-like cue; not sufficient alone without neighbourhood agreement. */
    private fun isSkyLike(pixel: Int): Boolean {
        val red = component(pixel, 16)
        val green = component(pixel, 8)
        val blue = component(pixel, 0)
        return blue - red >= 10 && blue - green >= 5 &&
            blue >= red * 1.07f && blue >= green * 1.025f
    }

    /**
     * Detects multi-directional local contrast rather than a single strong
     * boundary. This is a detail-preservation cue, not a semantic material label.
     */
    private fun isFineTexture(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int
    ): Boolean {
        val c = luma(center)
        val l = luma(left)
        val r = luma(right)
        val a = luma(above)
        val b = luma(below)
        val ul = luma(upperLeft)
        val ur = luma(upperRight)
        val ll = luma(lowerLeft)
        val lr = luma(lowerRight)

        val minimum = min(c, min(min(l, r), min(min(a, b), min(min(ul, ur), min(ll, lr)))))
        val maximum = max(c, max(max(l, r), max(max(a, b), max(max(ul, ur), max(ll, lr)))))
        val range = maximum - minimum
        val lumaTexture = if (range in MIN_TEXTURE_RANGE..MAX_TEXTURE_RANGE) {
            var horizontal = 0
        if (abs(ul - a) >= TEXTURE_EDGE_THRESHOLD) horizontal++
        if (abs(a - ur) >= TEXTURE_EDGE_THRESHOLD) horizontal++
        if (abs(l - c) >= TEXTURE_EDGE_THRESHOLD) horizontal++
        if (abs(c - r) >= TEXTURE_EDGE_THRESHOLD) horizontal++
        if (abs(ll - b) >= TEXTURE_EDGE_THRESHOLD) horizontal++
        if (abs(b - lr) >= TEXTURE_EDGE_THRESHOLD) horizontal++

        var vertical = 0
        if (abs(ul - l) >= TEXTURE_EDGE_THRESHOLD) vertical++
        if (abs(l - ll) >= TEXTURE_EDGE_THRESHOLD) vertical++
        if (abs(a - c) >= TEXTURE_EDGE_THRESHOLD) vertical++
        if (abs(c - b) >= TEXTURE_EDGE_THRESHOLD) vertical++
        if (abs(ur - r) >= TEXTURE_EDGE_THRESHOLD) vertical++
        if (abs(r - lr) >= TEXTURE_EDGE_THRESHOLD) vertical++

        val diagonal = (
            abs(ul - c) + abs(ur - c) + abs(ll - c) + abs(lr - c)
            ) * 0.25f

        // Random luminance noise can create many large edges in both axes.
        // Require a dominant local contrast polarity as an inexpensive
        // coherence cue: repeated patterns commonly surround a sample with
        // several pixels on the same side of its luminance, while random
        // grain is more evenly split. This is a conservative detail cue,
        // not a semantic texture detector.
        var brighterOrSimilarNeighbours = 0
        var darkerOrSimilarNeighbours = 0
        // Count neutral neighbours in either compatible polarity. Regular
        // checker/grid patterns often have four opposing edges and four
        // same-luminance diagonals; those diagonals are coherent context,
        // not evidence against the repeating pattern.
        if (ul >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (a >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (ur >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (l >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (r >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (ll >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (b >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++
        if (lr >= c - TEXTURE_POLARITY_NEUTRAL_THRESHOLD) brighterOrSimilarNeighbours++

        if (ul <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (a <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (ur <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (l <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (r <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (ll <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (b <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++
        if (lr <= c + TEXTURE_POLARITY_NEUTRAL_THRESHOLD) darkerOrSimilarNeighbours++

        val coherentPolarity =
            max(brighterOrSimilarNeighbours, darkerOrSimilarNeighbours) >=
                MIN_TEXTURE_POLARITY_NEIGHBOURS

            coherentPolarity &&
                horizontal >= 2 && vertical >= 2 &&
                horizontal + vertical >= MIN_TEXTURE_EDGE_COUNT &&
                (diagonal >= TEXTURE_DIAGONAL_THRESHOLD ||
                    horizontal + vertical >= STRONG_GRID_TEXTURE_EDGE_COUNT)
        } else false

        // Luminance-only texture checks miss repeated coloured detail whose
        // neighbouring hues have almost equal brightness (woven fabric,
        // coloured fine patterns and foliage micro-structure). Check chroma
        // residuals separately so those patterns receive detail protection.
        val chromaTexture = isFineChromaTexture(
            center, left, right, above, below,
            upperLeft, upperRight, lowerLeft, lowerRight
        )
        return lumaTexture || chromaTexture ||
            isDirectionalLumaTexture(
                center, left, right, above, below,
                upperLeft, upperRight, lowerLeft, lowerRight
            ) ||
            isDirectionalChromaTexture(
                center, left, right, above, below,
                upperLeft, upperRight, lowerLeft, lowerRight
            )
    }

    /**
     * Recognises repeated one-axis luminance patterns such as parallel hair,
     * fabric or wood-grain lines. Two or more matching rows/columns must show
     * the same centre-versus-outer polarity, so a single edge is not enough.
     */
    private fun isDirectionalLumaTexture(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int
    ): Boolean {
        val c = luma(center)
        val l = luma(left)
        val r = luma(right)
        val a = luma(above)
        val b = luma(below)
        val ul = luma(upperLeft)
        val ur = luma(upperRight)
        val ll = luma(lowerLeft)
        val lr = luma(lowerRight)

        var brighterRows = 0
        var darkerRows = 0
        var pattern = repeatedLumaPattern(l, c, r)
        if (pattern > 0) brighterRows++
        if (pattern < 0) darkerRows++
        pattern = repeatedLumaPattern(ul, a, ur)
        if (pattern > 0) brighterRows++
        if (pattern < 0) darkerRows++
        pattern = repeatedLumaPattern(ll, b, lr)
        if (pattern > 0) brighterRows++
        if (pattern < 0) darkerRows++

        var brighterColumns = 0
        var darkerColumns = 0
        pattern = repeatedLumaPattern(a, c, b)
        if (pattern > 0) brighterColumns++
        if (pattern < 0) darkerColumns++
        pattern = repeatedLumaPattern(ul, l, ll)
        if (pattern > 0) brighterColumns++
        if (pattern < 0) darkerColumns++
        pattern = repeatedLumaPattern(ur, r, lr)
        if (pattern > 0) brighterColumns++
        if (pattern < 0) darkerColumns++
        return max(max(brighterRows, darkerRows), max(brighterColumns, darkerColumns)) >=
            MIN_DIRECTIONAL_TEXTURE_REPEATS
    }

    /** Returns 1 when the middle is brighter, -1 when darker, and 0 otherwise. */
    private fun repeatedLumaPattern(first: Float, middle: Float, last: Float): Int {
        if (abs(first - last) > DIRECTIONAL_TEXTURE_REPEAT_TOLERANCE) return 0
        if (middle - max(first, last) >= DIRECTIONAL_TEXTURE_EDGE_THRESHOLD) return 1
        if (min(first, last) - middle >= DIRECTIONAL_TEXTURE_EDGE_THRESHOLD) return -1
        return 0
    }

    /**
     * The colour equivalent of the one-axis texture check. Repeated outer
     * colours must match after luma removal while the middle colour differs.
     */
    private fun isDirectionalChromaTexture(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int
    ): Boolean {
        var repeatedRows = 0
        if (isRepeatedChromaPattern(left, center, right)) repeatedRows++
        if (isRepeatedChromaPattern(upperLeft, above, upperRight)) repeatedRows++
        if (isRepeatedChromaPattern(lowerLeft, below, lowerRight)) repeatedRows++

        var repeatedColumns = 0
        if (isRepeatedChromaPattern(above, center, below)) repeatedColumns++
        if (isRepeatedChromaPattern(upperLeft, left, lowerLeft)) repeatedColumns++
        if (isRepeatedChromaPattern(upperRight, right, lowerRight)) repeatedColumns++

        return max(repeatedRows, repeatedColumns) >= MIN_DIRECTIONAL_CHROMA_TEXTURE_REPEATS
    }

    private fun isRepeatedChromaPattern(first: Int, middle: Int, last: Int): Boolean =
        chromaResidualDistance(first, middle) >= CHROMA_TEXTURE_EDGE_THRESHOLD &&
            chromaResidualDistance(middle, last) >= CHROMA_TEXTURE_EDGE_THRESHOLD &&
            chromaResidualDistance(first, last) <= CHROMA_TEXTURE_DIAGONAL_THRESHOLD

    private fun isFineChromaTexture(
        center: Int,
        left: Int,
        right: Int,
        above: Int,
        below: Int,
        upperLeft: Int,
        upperRight: Int,
        lowerLeft: Int,
        lowerRight: Int
    ): Boolean {
        var horizontalEdges = 0
        if (hasChromaTextureEdge(upperLeft, above)) horizontalEdges++
        if (hasChromaTextureEdge(above, upperRight)) horizontalEdges++
        if (hasChromaTextureEdge(left, center)) horizontalEdges++
        if (hasChromaTextureEdge(center, right)) horizontalEdges++
        if (hasChromaTextureEdge(lowerLeft, below)) horizontalEdges++
        if (hasChromaTextureEdge(below, lowerRight)) horizontalEdges++

        var verticalEdges = 0
        if (hasChromaTextureEdge(upperLeft, left)) verticalEdges++
        if (hasChromaTextureEdge(left, lowerLeft)) verticalEdges++
        if (hasChromaTextureEdge(above, center)) verticalEdges++
        if (hasChromaTextureEdge(center, below)) verticalEdges++
        if (hasChromaTextureEdge(upperRight, right)) verticalEdges++
        if (hasChromaTextureEdge(right, lowerRight)) verticalEdges++

        // Repeated 2-D chroma structure should return to a similar colour
        // at several diagonals around the centre. This rejects most isolated
        // random colour speckle even when it creates many local colour edges.
        var matchingDiagonals = 0
        if (chromaResidualDistance(upperLeft, center) <= CHROMA_TEXTURE_DIAGONAL_THRESHOLD) matchingDiagonals++
        if (chromaResidualDistance(upperRight, center) <= CHROMA_TEXTURE_DIAGONAL_THRESHOLD) matchingDiagonals++
        if (chromaResidualDistance(lowerLeft, center) <= CHROMA_TEXTURE_DIAGONAL_THRESHOLD) matchingDiagonals++
        if (chromaResidualDistance(lowerRight, center) <= CHROMA_TEXTURE_DIAGONAL_THRESHOLD) matchingDiagonals++

        return horizontalEdges >= MIN_CHROMA_TEXTURE_AXIS_EDGES &&
            verticalEdges >= MIN_CHROMA_TEXTURE_AXIS_EDGES &&
            horizontalEdges + verticalEdges >= MIN_CHROMA_TEXTURE_TOTAL_EDGES &&
            matchingDiagonals >= MIN_CHROMA_TEXTURE_DIAGONAL_MATCHES
    }

    private fun hasChromaTextureEdge(first: Int, second: Int): Boolean =
        chromaResidualDistance(first, second) >= CHROMA_TEXTURE_EDGE_THRESHOLD

    /** Manhattan distance in red/blue residual space after removing luma. */
    private fun chromaResidualDistance(first: Int, second: Int): Float {
        val firstLuma = luma(first)
        val secondLuma = luma(second)
        val redResidualDifference = abs(
            component(first, 16) - firstLuma - (component(second, 16) - secondLuma)
        )
        val blueResidualDifference = abs(
            (first and 0xff) - firstLuma - ((second and 0xff) - secondLuma)
        )
        return redResidualDifference + blueResidualDifference
    }

    private fun luma(pixel: Int): Float =
        component(pixel, 16) * 0.2126f +
            component(pixel, 8) * 0.7152f +
            component(pixel, 0) * 0.0722f

    private fun component(pixel: Int, shift: Int): Int = (pixel ushr shift) and 0xff

    private const val MIN_SKIN_NEIGHBOURS = 4
    private const val MIN_SKIN_RED_GREEN_GAP = 4
    private const val MIN_LANDSCAPE_NEIGHBOURS = 4
    private const val MIN_TEXTURE_RANGE = 14f
    private const val MAX_TEXTURE_RANGE = 220f
    private const val TEXTURE_EDGE_THRESHOLD = 7f
    private const val MIN_TEXTURE_EDGE_COUNT = 7
    private const val MIN_TEXTURE_POLARITY_NEIGHBOURS = 6
    private const val TEXTURE_POLARITY_NEUTRAL_THRESHOLD = 3f
    private const val STRONG_GRID_TEXTURE_EDGE_COUNT = 9
    private const val TEXTURE_DIAGONAL_THRESHOLD = 8f
    private const val DIRECTIONAL_TEXTURE_EDGE_THRESHOLD = 7f
    private const val DIRECTIONAL_TEXTURE_REPEAT_TOLERANCE = 6f
    private const val MIN_DIRECTIONAL_TEXTURE_REPEATS = 2
    private const val MIN_DIRECTIONAL_CHROMA_TEXTURE_REPEATS = 3
    private const val CHROMA_TEXTURE_EDGE_THRESHOLD = 24f
    private const val CHROMA_TEXTURE_DIAGONAL_THRESHOLD = 36f
    private const val MIN_CHROMA_TEXTURE_AXIS_EDGES = 3
    private const val MIN_CHROMA_TEXTURE_TOTAL_EDGES = 8
    private const val MIN_CHROMA_TEXTURE_DIAGONAL_MATCHES = 3
}
