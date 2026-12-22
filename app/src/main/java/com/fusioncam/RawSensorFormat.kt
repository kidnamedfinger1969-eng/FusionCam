package com.fusioncam


import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.BlackLevelPattern
import android.util.Size

/**
 * Conservative estimate of the RAW_SENSOR 16-bit sample payload in MiB.
 * This excludes row padding, JPEG buffers, camera buffers and processing memory.
 * Returns null for invalid dimensions.
 */
internal fun estimateRawSampleMemoryMiB(width: Int, height: Int): Long? {
    if (width <= 0 || height <= 0) return null
    val pixels = width.toLong() * height.toLong()
    // One MiB holds 524,288 16-bit samples. Round up so the UI never
    // understates the payload due to integer truncation.
    return (pixels + 524_287L) / 524_288L
}

/**
 * Camera-static RAW_SENSOR interpretation data. This is required alongside
 * pixel bytes: without CFA order and sensor level calibration, a downstream
 * RAW processor cannot reliably interpret the mosaic.
 *
 * Only primitive values are retained so the descriptor is immutable and safe
 * to keep with frames after the CameraCharacteristics object is released.
 */
internal data class RawSensorFormat(
    val pixelArrayWidth: Int?,
    val pixelArrayHeight: Int?,
    val activeArrayLeft: Int?,
    val activeArrayTop: Int?,
    val activeArrayRight: Int?,
    val activeArrayBottom: Int?,
    val colorFilterArrangement: Int?,
    val blackLevelOffsets: List<Int>?,
    val whiteLevel: Int?,
    val rawOutputWidth: Int,
    val rawOutputHeight: Int
) {
    /**
     * Checks the static descriptor before a RAW consumer uses it for mosaic
     * addressing. Optional HAL fields may be absent, but supplied geometry
     * and calibration values must be internally consistent.
     */
    fun isStructurallyValid(): Boolean {
        if (rawOutputWidth <= 0 || rawOutputHeight <= 0) return false

        if ((pixelArrayWidth == null) != (pixelArrayHeight == null)) return false
        if (pixelArrayWidth != null && (pixelArrayWidth <= 0 || pixelArrayHeight!! <= 0)) {
            return false
        }
        // A RAW output cannot describe more sensor pixels than the physical
        // pixel array. Smaller advertised outputs are valid (for example,
        // cropped or binned modes), so only enforce the upper bound.
        if (pixelArrayWidth != null &&
            (rawOutputWidth > pixelArrayWidth || rawOutputHeight > pixelArrayHeight!!)
        ) return false

        val activeValues = listOf(
            activeArrayLeft, activeArrayTop, activeArrayRight, activeArrayBottom
        )
        if (activeValues.any { it != null } && activeValues.any { it == null }) return false
        if (activeArrayLeft != null) {
            val left = activeArrayLeft!!
            val top = activeArrayTop!!
            val right = activeArrayRight!!
            val bottom = activeArrayBottom!!
            if (left < 0 || top < 0 || right <= left || bottom <= top) return false
            if (pixelArrayWidth != null &&
                (right > pixelArrayWidth || bottom > pixelArrayHeight!!)
            ) return false
        }

        if (blackLevelOffsets != null &&
            (blackLevelOffsets.size != 4 || blackLevelOffsets.any { it < 0 })
        ) return false
        if (whiteLevel != null && whiteLevel <= 0) return false
        return true
    }

    companion object {
        fun from(characteristics: CameraCharacteristics, rawOutputSize: Size): RawSensorFormat {
            val pixelArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            val activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            val blackPattern: BlackLevelPattern? =
                characteristics.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
            // BlackLevelPattern addresses pixels as (column, row).
            // Store the four values in row-major order because the mosaic
            // reader indexes them as row * 2 + column.
            val blackOffsets = blackPattern?.let { pattern ->
                (0..3).map { index ->
                    pattern.getOffsetForIndex(index % 2, index / 2)
                }
            }
            return RawSensorFormat(
                pixelArrayWidth = pixelArray?.width,
                pixelArrayHeight = pixelArray?.height,
                activeArrayLeft = activeArray?.left,
                activeArrayTop = activeArray?.top,
                activeArrayRight = activeArray?.right,
                activeArrayBottom = activeArray?.bottom,
                colorFilterArrangement = characteristics.get(
                    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT
                ),
                blackLevelOffsets = blackOffsets,
                whiteLevel = characteristics.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL),
                rawOutputWidth = rawOutputSize.width,
                rawOutputHeight = rawOutputSize.height
            )
        }
    }
}
