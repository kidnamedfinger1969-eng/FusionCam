package com.fusioncam

import java.nio.ByteBuffer

/**
 * Samples a compact luminance grid from a CameraX Y plane.
 *
 * Coordinates are taken relative to the valid crop rectangle, not blindly
 * from the full allocation. This keeps the scene meter away from pixels that
 * the camera pipeline has excluded from the image. Row and pixel strides are
 * honored, including padded rows and interleaved plane storage.
 */
internal object PreviewLumaSampler {
    const val GRID_COLUMNS = 24
    const val GRID_ROWS = 18

    fun sample(
        buffer: ByteBuffer,
        imageWidth: Int,
        imageHeight: Int,
        rowStride: Int,
        pixelStride: Int,
        cropLeft: Int = 0,
        cropTop: Int = 0,
        cropRight: Int = imageWidth,
        cropBottom: Int = imageHeight
    ): ByteArray? {
        if (imageWidth <= 0 || imageHeight <= 0 || rowStride <= 0 || pixelStride <= 0) {
            return null
        }

        val left = cropLeft.coerceIn(0, imageWidth)
        val top = cropTop.coerceIn(0, imageHeight)
        val right = cropRight.coerceIn(0, imageWidth)
        val bottom = cropBottom.coerceIn(0, imageHeight)
        val cropWidth = right - left
        val cropHeight = bottom - top
        if (cropWidth <= 0 || cropHeight <= 0) return null

        val base = buffer.position()
        val limit = buffer.limit()
        if (base < 0 || base >= limit) return null

        val samples = ByteArray(GRID_COLUMNS * GRID_ROWS)
        var index = 0
        for (row in 0 until GRID_ROWS) {
            val yOffset = ((row + 0.5) * cropHeight / GRID_ROWS)
                .toInt()
                .coerceIn(0, cropHeight - 1)
            val y = top + yOffset
            for (column in 0 until GRID_COLUMNS) {
                val xOffset = ((column + 0.5) * cropWidth / GRID_COLUMNS)
                    .toInt()
                    .coerceIn(0, cropWidth - 1)
                val x = left + xOffset
                val offset = base.toLong() +
                    y.toLong() * rowStride.toLong() +
                    x.toLong() * pixelStride.toLong()
                if (offset < base.toLong() || offset >= limit.toLong()) return null
                samples[index++] = buffer.get(offset.toInt())
            }
        }
        return samples
    }
}
