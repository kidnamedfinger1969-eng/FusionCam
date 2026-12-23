package com.fusioncam

/**
 * Platform-independent geometry for turning camera face bounds into a stable
 * automatic-exposure target. Coordinates use the camera sensor active array.
 */
internal data class FaceObservation(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val score: Int
)

internal data class FaceSensorBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

internal data class FaceMeteringRegion(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

internal object OfflineFaceMetering {
    private const val MIN_FACE_SCORE = 50
    private const val HORIZONTAL_PADDING = 0.22
    private const val VERTICAL_PADDING = 0.28
    private const val MIN_REGION_FRACTION = 0.025
    private const val MATERIAL_CENTER_SHIFT = 0.05
    private const val MATERIAL_SIZE_CHANGE = 0.08

    fun supportsAutofocusRegion(
        hasRequestKey: Boolean,
        maxRegions: Int,
        hasContinuousOrAutoMode: Boolean
    ): Boolean = hasRequestKey && maxRegions > 0 && hasContinuousOrAutoMode

    fun selectRegion(
        faces: List<FaceObservation>,
        sensor: FaceSensorBounds
    ): FaceMeteringRegion? {
        val sensorWidth = sensor.right - sensor.left
        val sensorHeight = sensor.bottom - sensor.top
        if (sensorWidth <= 0 || sensorHeight <= 0) return null

        val selected = faces.asSequence()
            .filter { it.score >= MIN_FACE_SCORE }
            .mapNotNull { face ->
                val left = face.left.coerceIn(sensor.left, sensor.right)
                val top = face.top.coerceIn(sensor.top, sensor.bottom)
                val right = face.right.coerceIn(sensor.left, sensor.right)
                val bottom = face.bottom.coerceIn(sensor.top, sensor.bottom)
                val width = right - left
                val height = bottom - top
                if (width <= 0 || height <= 0) null
                else face to (width.toLong() * height.toLong())
            }
            .maxWithOrNull(compareBy<Pair<FaceObservation, Long>> { it.second }
                .thenBy { it.first.score })?.first
            ?: return null

        val faceLeft = selected.left.coerceIn(sensor.left, sensor.right)
        val faceTop = selected.top.coerceIn(sensor.top, sensor.bottom)
        val faceRight = selected.right.coerceIn(sensor.left, sensor.right)
        val faceBottom = selected.bottom.coerceIn(sensor.top, sensor.bottom)
        val faceWidth = faceRight - faceLeft
        val faceHeight = faceBottom - faceTop
        if (faceWidth <= 0 || faceHeight <= 0) return null

        val padX = maxOf((faceWidth * HORIZONTAL_PADDING).toInt(),
            (sensorWidth * MIN_REGION_FRACTION).toInt())
        val padY = maxOf((faceHeight * VERTICAL_PADDING).toInt(),
            (sensorHeight * MIN_REGION_FRACTION).toInt())

        return FaceMeteringRegion(
            left = (faceLeft - padX).coerceAtLeast(sensor.left),
            top = (faceTop - padY).coerceAtLeast(sensor.top),
            right = (faceRight + padX).coerceAtMost(sensor.right),
            bottom = (faceBottom + padY).coerceAtMost(sensor.bottom)
        ).takeIf { it.right > it.left && it.bottom > it.top }
    }

    /**
     * Ignore small face-box jitter from frame to frame, but react when the
     * subject meaningfully moves or the detected face changes size.
     */
    fun isMateriallyDifferent(
        previous: FaceMeteringRegion?,
        next: FaceMeteringRegion?,
        sensor: FaceSensorBounds
    ): Boolean {
        if (previous == null || next == null) return previous != next
        val sensorWidth = (sensor.right - sensor.left).coerceAtLeast(1)
        val sensorHeight = (sensor.bottom - sensor.top).coerceAtLeast(1)
        val previousCenterX = (previous.left + previous.right) / 2.0
        val previousCenterY = (previous.top + previous.bottom) / 2.0
        val nextCenterX = (next.left + next.right) / 2.0
        val nextCenterY = (next.top + next.bottom) / 2.0
        val centerShiftX = kotlin.math.abs(nextCenterX - previousCenterX) / sensorWidth
        val centerShiftY = kotlin.math.abs(nextCenterY - previousCenterY) / sensorHeight
        val previousWidth = previous.right - previous.left
        val previousHeight = previous.bottom - previous.top
        val nextWidth = next.right - next.left
        val nextHeight = next.bottom - next.top
        val widthChange = kotlin.math.abs(nextWidth - previousWidth).toDouble() / sensorWidth
        val heightChange = kotlin.math.abs(nextHeight - previousHeight).toDouble() / sensorHeight

        return centerShiftX >= MATERIAL_CENTER_SHIFT ||
            centerShiftY >= MATERIAL_CENTER_SHIFT ||
            widthChange >= MATERIAL_SIZE_CHANGE ||
            heightChange >= MATERIAL_SIZE_CHANGE
    }
}
