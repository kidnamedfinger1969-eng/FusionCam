package com.fusioncam

/**
 * Validated CameraX zoom bounds.
 *
 * Some camera implementations can briefly report incomplete zoom state while
 * binding. Keeping range validation in a pure helper prevents invalid values
 * from reaching CameraControl or slider calculations.
 */
internal data class CameraZoomRange private constructor(
    val minimum: Float,
    val maximum: Float
) {
    fun clamp(value: Float): Float? =
        if (value.isFinite()) value.coerceIn(minimum, maximum) else null

    fun progressFor(value: Float, steps: Int = DEFAULT_STEPS): Int {
        require(steps > 0)
        val safeValue = clamp(value) ?: minimum
        if (maximum == minimum) return 0
        return (((safeValue - minimum) / (maximum - minimum)) * steps)
            .toInt()
            .coerceIn(0, steps)
    }

    companion object {
        const val DEFAULT_STEPS = 1000

        fun create(minimum: Float, maximum: Float): CameraZoomRange? {
            if (!minimum.isFinite() || !maximum.isFinite()) return null
            if (minimum <= 0f || maximum < minimum) return null
            return CameraZoomRange(minimum, maximum)
        }
    }
}
