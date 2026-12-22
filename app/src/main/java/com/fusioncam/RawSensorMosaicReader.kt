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
        // Each RAW_SENSOR sample occupies two bytes. Pixel-stride padding
        // may exist between samples, but the final pixel needs no trailing pad.
        val requiredRowBytes = (frame.width - 1L) * frame.pixelStride + 2L
        require(frame.rowStride.toLong() >= requiredRowBytes) {
            "RAW frame row stride cannot contain the final 16-bit sample."
        }
        val required = frame.rowStride.toLong() * (frame.height - 1L) +
            requiredRowBytes
        require(required <= frame.data.size.toLong()) { "RAW frame buffer is truncated." }
        val format = frame.sensorFormat
            ?: throw IllegalArgumentException("RAW frame has no sensor format metadata.")
        require(format.isStructurallyValid()) {
            "RAW sensor format metadata is structurally invalid."
        }
        require(format.rawOutputWidth == frame.width &&
            format.rawOutputHeight == frame.height
        ) {
            "RAW frame dimensions do not match the sensor format."
        }
        require(format.colorFilterArrangement?.let { it in SUPPORTED_BAYER_ARRANGEMENTS } == true) {
            "RAW frame has no supported Bayer CFA arrangement."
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
        }
    }

    /** Normalizes a sample to 0..1 using per-frame calibration when available. */
    fun normalizedSampleAt(x: Int, y: Int): Float {
        require(x in 0 until frame.width && y in 0 until frame.height) {
            "RAW pixel coordinate is outside the frame."
        }
        val sample = sampleAtUnchecked(x, y).toFloat()
        val position = (y and 1) * 2 + (x and 1)
        cachedCalibration?.let { calibration ->
            val black = calibration.blackByPosition[position]
            val white = calibration.whiteByPosition[position]
            if (black.isFinite() && white.isFinite() && white > black) {
                return ((sample - black) / (white - black)).coerceIn(0f, 1f)
            }
        }
        val channel = dynamicBlackLevelChannelAt(x, y)
        val metadata = frame.captureMetadata
        // Static SENSOR_BLACK_LEVEL_PATTERN values are positional, while
        // dynamic black levels use R, G_even, G_odd, B channel order.
        val dynamicBlack = metadata?.dynamicBlackLevel
            ?.takeIf { it.size == 4 }
            ?.get(channel)
            ?.takeIf { it.isFinite() && it >= 0f }
        val staticBlack = frame.sensorFormat?.blackLevelOffsets
            ?.takeIf { it.size == 4 }
            ?.get(position)
            ?.toFloat()
            ?.takeIf { it.isFinite() && it >= 0f }
        val black = dynamicBlack ?: staticBlack
            ?: throw IllegalStateException("RAW black-level calibration is unavailable.")

        val dynamicWhite = metadata?.dynamicWhiteLevel?.toFloat()
            ?.takeIf { it.isFinite() && it > 0f && it > black }
        val staticWhite = frame.sensorFormat?.whiteLevel?.toFloat()
            ?.takeIf { it.isFinite() && it > 0f && it > black }
        val white = dynamicWhite ?: staticWhite
            ?: throw IllegalStateException("RAW white-level calibration is unavailable or invalid.")
        return ((sample - black) / (white - black)).coerceIn(0f, 1f)
    }

    /** Maps a CFA site to Camera2's R, G_even, G_odd, B calibration order. */
    private fun dynamicBlackLevelChannelAt(x: Int, y: Int): Int = when (colorAt(x, y)) {
        SiteColor.RED -> 0
        SiteColor.GREEN -> if (y % 2 == 0) 1 else 2
        SiteColor.BLUE -> 3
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
        private val SUPPORTED_BAYER_ARRANGEMENTS = setOf(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
        )

        val SAMPLE_BYTE_ORDER: ByteOrder = ByteOrder.LITTLE_ENDIAN
    }
}
