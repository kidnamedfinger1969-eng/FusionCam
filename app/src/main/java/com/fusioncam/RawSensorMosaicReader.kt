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
            val black = dynamicBlack ?: staticBlack ?: return null

            val dynamicWhite = metadata?.dynamicWhiteLevel?.toFloat()
                ?.takeIf { it.isFinite() && it > 0f && it > black }
            val staticWhite = format.whiteLevel?.toFloat()
                ?.takeIf { it.isFinite() && it > 0f && it > black }
            val white = dynamicWhite ?: staticWhite ?: return null
            blackLevels[position] = black
            whiteLevels[position] = white
        }
        return Calibration(blackLevels, whiteLevels)
    }

    /** Returns the unsigned 16-bit sensor code at the requested pixel. */
    fun sampleAt(x: Int, y: Int): Int {
        require(x in 0 until frame.width && y in 0 until frame.height) {
            "RAW pixel coordinate is outside the frame."
        }
        val offset = y.toLong() * frame.rowStride + x.toLong() * frame.pixelStride
        require(offset >= 0L && offset + 1L < frame.data.size.toLong()) {
            "RAW pixel address is outside the staged buffer."
        }
        val index = offset.toInt()
        return (frame.data[index].toInt() and 0xff) or
            ((frame.data[index + 1].toInt() and 0xff) shl 8)
    }

    /**
     * Normalizes a sample to 0..1. Camera2 dynamic black levels are ordered
     * R, G_even, G_odd, B; this is a colour-channel order, not a fixed Bayer
     * pixel-position order, so the CFA arrangement must be considered.
     */
    fun normalizedSampleAt(x: Int, y: Int): Float {
        val sample = sampleAt(x, y).toFloat()
        val position = (y and 1) * 2 + (x and 1)
        cachedCalibration?.let { calibration ->
            return ((sample - calibration.blackByPosition[position]) /
                (calibration.whiteByPosition[position] - calibration.blackByPosition[position]))
                .coerceIn(0f, 1f)
        }
        val channel = dynamicBlackLevelChannelAt(x, y)
        val metadata = frame.captureMetadata
        // SENSOR_BLACK_LEVEL_PATTERN is a 2x2 positional pattern, not the
        // R/G_even/G_odd/B channel order used by dynamic black-level metadata.
        // Keep these two calibration layouts distinct or GRBG/GBRG/BGGR frames
        // will subtract the wrong static offset from several CFA sites.
        val staticPatternIndex = (y and 1) * 2 + (x and 1)
        // Prefer valid per-frame calibration, but fall back independently
        // to camera-static values when an optional HAL value is malformed.
        val dynamicBlack = metadata?.dynamicBlackLevel
            ?.takeIf { it.size == 4 }
            ?.get(channel)
            ?.takeIf { it.isFinite() && it >= 0f }
        val staticBlack = frame.sensorFormat?.blackLevelOffsets
            ?.takeIf { it.size == 4 }
            ?.get(staticPatternIndex)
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
        val SAMPLE_BYTE_ORDER: ByteOrder = ByteOrder.LITTLE_ENDIAN
    }
}
