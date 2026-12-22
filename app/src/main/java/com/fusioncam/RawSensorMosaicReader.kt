package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import java.nio.ByteOrder

/**
 * Safe reader for Android RAW_SENSOR's 16-bit-per-sample mosaic plane.
 *
 * It deliberately exposes sensor samples and CFA site identity rather than
 * pretending the mosaic is already RGB. Demosaicing and colour conversion are
 * separate processing stages. Android camera devices use little-endian sample
 * storage; row and pixel strides remain authoritative for addressing.
 */
internal class RawSensorMosaicReader(
    private val frame: RawVideoFrameBuffer.Frame
) {
    enum class SiteColor { RED, GREEN, BLUE }

    init {
        require(frame.width > 0 && frame.height > 0) { "RAW frame dimensions are missing." }
        require(frame.pixelStride >= 2) { "RAW_SENSOR samples require at least two bytes per pixel." }
        require(frame.rowStride.toLong() >= frame.width.toLong() * frame.pixelStride) {
            "RAW frame row stride is smaller than its pixel data."
        }
        val required = frame.rowStride.toLong() * (frame.height - 1L) +
            (frame.width - 1L) * frame.pixelStride + 2L
        require(required <= frame.data.size.toLong()) { "RAW frame buffer is truncated." }
        require(frame.sensorFormat?.colorFilterArrangement != null) {
            "RAW frame has no CFA arrangement metadata."
        }
    }

    val width: Int get() = frame.width
    val height: Int get() = frame.height

    private data class Calibration(
        val blackByPosition: FloatArray,
        val whiteByPosition: FloatArray
    )

    // Calibration is constant for one captured frame. Resolve it once rather
    // than re-reading metadata lists and branching on CFA colour for every
    // sensor sample in the multi-megapixel demosaicing loop.
    private val cachedCalibration: Calibration? = buildCalibration()

    private fun buildCalibration(): Calibration? {
        val arrangement = frame.sensorFormat?.colorFilterArrangement ?: return null
        if (arrangement !in setOf(
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG,
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
            )
        ) return null

        val metadata = frame.captureMetadata
        val format = frame.sensorFormat ?: return null
        val blackLevels = FloatArray(4)
        val whiteLevels = FloatArray(4)
        for (position in 0 until 4) {
            val x = position and 1
            val y = position shr 1
            val channel = when (siteColorAtParity(x, y)) {
                SiteColor.RED -> 0
                SiteColor.GREEN -> if (y == 0) 1 else 2
                SiteColor.BLUE -> 3
            }
            val dynamicBlack = metadata?.dynamicBlackLevel
                ?.takeIf { it.size == 4 }
                ?.get(channel)
                ?.takeIf { it.isFinite() && it >= 0f }
            val staticBlack = format.blackLevelOffsets
                ?.takeIf { it.size == 4 }
                ?.get(position)
                ?.toFloat()
                ?.takeIf { it.isFinite() && it >= 0f }
            val black = dynamicBlack ?: staticBlack
            if (black == null) {
                // Keep calibration for the other CFA sites. A missing level
                // should fail only when a pixel using this site is processed.
                blackLevels[position] = Float.NaN
                whiteLevels[position] = Float.NaN
                continue
            }

            val dynamicWhite = metadata?.dynamicWhiteLevel?.toFloat()
                ?.takeIf { it.isFinite() && it > 0f && it > black }
            val staticWhite = format.whiteLevel?.toFloat()
                ?.takeIf { it.isFinite() && it > 0f && it > black }
            val white = dynamicWhite ?: staticWhite
            blackLevels[position] = black
            whiteLevels[position] = white ?: Float.NaN
        }
        return Calibration(blackLevels, whiteLevels)
    }

    /** Reads one unsigned 16-bit sample without repeating coordinate validation. */
    private fun sampleAtUnchecked(x: Int, y: Int): Int {
        val offset = y.toLong() * frame.rowStride + x.toLong() * frame.pixelStride
        val index = offset.toInt()
        return (frame.data[index].toInt() and 0xff) or
            ((frame.data[index + 1].toInt() and 0xff) shl 8)
    }

    /** Returns the unsigned 16-bit sensor code at the requested pixel. */
    fun sampleAt(x: Int, y: Int): Int {
        require(x in 0 until frame.width && y in 0 until frame.height) {
            "RAW pixel coordinate is outside the frame."
        }
        return sampleAtUnchecked(x, y)
    }

    /**
     * Normalizes a complete sensor row into caller-owned storage.
     *
     * This is intended for multi-megapixel processing loops: row bounds and
     * destination capacity are checked once, and no temporary row array is
     * allocated. The destination may be reused for every row.
     */
    fun normalizedRowInto(
        y: Int,
        destination: FloatArray,
        destinationOffset: Int = 0
    ) {
        require(y in 0 until frame.height) { "RAW row is outside the frame." }
        require(destinationOffset >= 0 &&
            destinationOffset.toLong() + frame.width.toLong() <= destination.size.toLong()
        ) { "Destination does not have room for the normalized RAW row." }

        val rowPosition = (y and 1) * 2
        val rowOffset = y.toLong() * frame.rowStride
        val calibration = cachedCalibration
            ?: throw IllegalStateException("RAW Bayer calibration is unavailable.")
        val blackLevels = calibration.blackByPosition
        val whiteLevels = calibration.whiteByPosition

        for (x in 0 until frame.width) {
            val pixelOffset = rowOffset + x.toLong() * frame.pixelStride
            val index = pixelOffset.toInt()
            val sample = (frame.data[index].toInt() and 0xff) or
                ((frame.data[index + 1].toInt() and 0xff) shl 8)
            val position = rowPosition + (x and 1)
            val black = blackLevels[position]
            val white = whiteLevels[position]
            check(black.isFinite() && white.isFinite() && white > black) {
                "RAW black/white calibration is unavailable or invalid at Bayer position $position."
            }
            destination[destinationOffset + x] =
                ((sample.toFloat() - black) / (white - black)).coerceIn(0f, 1f)
        }package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import java.nio.ByteOrder

/**
 * Safe reader for Android RAW_SENSOR's 16-bit-per-sample mosaic plane.
 *
 * It deliberately exposes sensor samples and CFA site identity rather than
 * pretending the mosaic is already RGB. Demosaicing and colour conversion are
 * separate processing stages. Android camera devices use little-endian sample
 * storage; row and pixel strides remain authoritative for addressing.
 */
internal class RawSensorMosaicReader(
    private val frame: RawVideoFrameBuffer.Frame
) {
    enum class SiteColor { RED, GREEN, BLUE }

    init {
        require(frame.width > 0 && frame.height > 0) { "RAW frame dimensions are missing." }
        require(frame.pixelStride >= 2) { "RAW_SENSOR samples require at least two bytes per pixel." }
        require(frame.rowStride.toLong() >= frame.width.toLong() * frame.pixelStride) {
            "RAW frame row stride is smaller than its pixel data."
        }
        val required = frame.rowStride.toLong() * (frame.height - 1L) +
            (frame.width - 1L) * frame.pixelStride + 2L
        require(required <= frame.data.size.toLong()) { "RAW frame buffer is truncated." }
        require(frame.sensorFormat?.colorFilterArrangement != null) {
            "RAW frame has no CFA arrangement metadata."
        }
    }

    val width: Int get() = frame.width
    val height: Int get() = frame.height

    private data class Calibration(
        val blackByPosition: FloatArray,
        val whiteByPosition: FloatArray
    )

    // Calibration is constant for one captured frame. Resolve it once rather
    // than re-reading metadata lists and branching on CFA colour for every
    // sensor sample in the multi-megapixel demosaicing loop.
    private val cachedCalibration: Calibration? = buildCalibration()

    private fun buildCalibration(): Calibration? {
        val arrangement = frame.sensorFormat?.colorFilterArrangement ?: return null
        if (arrangement !in setOf(
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG,
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
            )
        ) return null

        val metadata = frame.captureMetadata
        val format = frame.sensorFormat ?: return null
        val blackLevels = FloatArray(4)
        val whiteLevels = FloatArray(4)
        for (position in 0 until 4) {
            val x = position and 1
            val y = position shr 1
            val channel = when (siteColorAtParity(x, y)) {
                SiteColor.RED -> 0
                SiteColor.GREEN -> if (y == 0) 1 else 2
                SiteColor.BLUE -> 3
            }
            val dynamicBlack = metadata?.dynamicBlackLevel
                ?.takeIf { it.size == 4 }
                ?.get(channel)
                ?.takeIf { it.isFinite() && it >= 0f }
            val staticBlack = format.blackLevelOffsets
                ?.takeIf { it.size == 4 }
                ?.get(position)
                ?.toFloat()
                ?.takeIf { it.isFinite() && it >= 0f }
            val black = dynamicBlack ?: staticBlack
            if (black == null) {
                // Keep calibration for the other CFA sites. A missing level
                // should fail only when a pixel using this site is processed.
                blackLevels[position] = Float.NaN
                whiteLevels[position] = Float.NaN
                continue
            }

            val dynamicWhite = metadata?.dynamicWhiteLevel?.toFloat()
                ?.takeIf { it.isFinite() && it > 0f && it > black }
            val staticWhite = format.whiteLevel?.toFloat()
                ?.takeIf { it.isFinite() && it > 0f && it > black }
            val white = dynamicWhite ?: staticWhite
            blackLevels[position] = black
            whiteLevels[position] = white ?: Float.NaN
        }
        return Calibration(blackLevels, whiteLevels)
    }

    /** Reads one unsigned 16-bit sample without repeating coordinate validation. */
    private fun sampleAtUnchecked(x: Int, y: Int): Int {
        val offset = y.toLong() * frame.rowStride + x.toLong() * frame.pixelStride
        val index = offset.toInt()
        return (frame.data[index].toInt() and 0xff) or
            ((frame.data[index + 1].toInt() and 0xff) shl 8)
    }

    /** Returns the unsigned 16-bit sensor code at the requested pixel. */
    fun sampleAt(x: Int, y: Int): Int {
        require(x in 0 until frame.width && y in 0 until frame.height) {
            "RAW pixel coordinate is outside the frame."
        }
        return sampleAtUnchecked(x, y)
    }

    /**
     * Normalizes a complete sensor row into caller-owned storage.
     *
     * This is intended for multi-megapixel processing loops: row bounds and
     * destination capacity are checked once, and no temporary row array is
     * allocated. The destination may be reused for every row.
     */
    fun normalizedRowInto(
        y: Int,
        destination: FloatArray,
        destinationOffset: Int = 0
    ) {
        require(y in 0 until frame.height) { "RAW row is outside the frame." }
        require(destinationOffset >= 0 &&
            destinationOffset.toLong() + frame.width.toLong() <= destination.size.toLong()
        ) { "Destination does not have room for the normalized RAW row." }

        val rowPosition = (y and 1) * 2
        val rowOffset = y.toLong() * frame.rowStride
        val calibration = cachedCalibration
        val metadata = frame.captureMetadata
        val dynamicBlackLevels = metadata?.dynamicBlackLevel
            ?.takeIf { it.size == 4 }
        val dynamicWhite = metadata?.dynamicWhiteLevel?.toFloat()
            ?.takeIf { it.isFinite() && it > 0f }

        for (x in 0 until frame.width) {
            val pixelOffset = rowOffset + x.toLong() * frame.pixelStride
            val index = pixelOffset.toInt()
            val sample = (frame.data[index].toInt() and 0xff) or
                ((frame.data[index + 1].toInt() and 0xff) shl 8)
            val position = rowPosition + (x and 1)
            val black = calibration?.blackByPosition?.get(position)
                ?.takeIf { it.isFinite() }
            val white = calibration?.whiteByPosition?.get(position)
                ?.takeIf { it.isFinite() }
            val normalized = if (black != null && white != null && white > black) {
                ((sample.toFloat() - black) / (white - black)).coerceIn(0f, 1f)
            } else {
                val channel = when (siteColorAtParity(x, y)) {
                    SiteColor.RED -> 0
                    SiteColor.GREEN -> if (y % 2 == 0) 1 else 2
                    SiteColor.BLUE -> 3
                }
                val dynamicBlack = dynamicBlackLevels?.get(channel)
                    ?.takeIf { it.isFinite() && it >= 0f }
                val staticBlack = frame.sensorFormat?.blackLevelOffsets
                    ?.takeIf { it.size == 4 }
                    ?.get(position)
                    ?.toFloat()
                    ?.takeIf { it.isFinite() && it >= 0f }
                val fallbackBlack = dynamicBlack ?: staticBlack
                    ?: throw IllegalStateException("RAW black-level calibration is unavailable.")
                val validDynamicWhite = dynamicWhite?.takeIf { it > fallbackBlack }
                val staticWhite = frame.sensorFormat?.whiteLevel?.toFloat()
                    ?.takeIf { it.isFinite() && it > 0f && it > fallbackBlack }
                val fallbackWhite = validDynamicWhite ?: staticWhite
                    ?: throw IllegalStateException("RAW white-level calibration is unavailable or invalid.")
                ((sample.toFloat() - fallbackBlack) / (fallbackWhite - fallbackBlack)).coerceIn(0f, 1f)
            }
            destination[destinationOffset + x] = normalized
        }
    }

    /** Normalizes a sample to 0..1 using per-frame calibration when available. */
    fun normalizedSampleAt(x: Int, y: Int): Float {
        require(x in 0 until frame.width && y in 0 until frame.height) {
            "RAW pixel coordinate is outside the frame."
        }
        val sample = sampleAtUnchecked(x, y).toFloat()
        val position = (y and 1) * 2 + (x and 1)
        val calibration = cachedCalibration
            ?: throw IllegalStateException("RAW Bayer calibration is unavailable.")
        val black = calibration.blackByPosition[position]
        val white = calibration.whiteByPosition[position]
        check(black.isFinite() && white.isFinite() && white > black) {
            "RAW black/white calibration is unavailable or invalid at Bayer position $position."
        }
        return ((sample - black) / (white - black)).coerceIn(0f, 1f)
    }

    /** Returns the Bayer colour sampled at the requested sensor coordinate. */
    fun colorAt(x: Int, y: Int): SiteColor {
        require(x in 0 until frame.width && y in 0 until frame.height) {
            "RAW pixel coordinate is outside the frame."
        }
        return siteColorAtParity(x, y)
    }

    /** Resolves a CFA site from parity alone, including positions outside tiny test frames. */
    private fun siteColorAtParity(x: Int, y: Int): SiteColor {
        val arrangement = frame.sensorFormat!!.colorFilterArrangement
        val evenX = x and 1 == 0
        val evenY = y and 1 == 0
        return when (arrangement) {
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB ->
                if (evenY) { if (evenX) SiteColor.RED else SiteColor.GREEN }
                else { if (evenX) SiteColor.GREEN else SiteColor.BLUE }
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG ->
                if (evenY) { if (evenX) SiteColor.GREEN else SiteColor.RED }
                else { if (evenX) SiteColor.BLUE else SiteColor.GREEN }
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG ->
                if (evenY) { if (evenX) SiteColor.GREEN else SiteColor.BLUE }
                else { if (evenX) SiteColor.RED else SiteColor.GREEN }
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR ->
                if (evenY) { if (evenX) SiteColor.BLUE else SiteColor.GREEN }
                else { if (evenX) SiteColor.GREEN else SiteColor.RED }
            else -> throw IllegalStateException("Unsupported or non-Bayer CFA arrangement: $arrangement")
        }
    }

    companion object {
        val SAMPLE_BYTE_ORDER: ByteOrder = ByteOrder.LITTLE_ENDIAN
    }
}
