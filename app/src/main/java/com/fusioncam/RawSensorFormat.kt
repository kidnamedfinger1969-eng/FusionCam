package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.BlackLevelPattern
import android.util.Size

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
