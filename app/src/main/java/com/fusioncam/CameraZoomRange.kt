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

    /**
     * Maps zoom multiplicatively so equal slider distances represent equal
     * zoom factors. This gives finer control near 1x on wide-range cameras.
     */
    fun progressFor(value: Float, steps: Int = DEFAULT_STEPS): Int {
        require(steps > 0)
        val safeValue = clamp(value) ?: minimum
        if (maximum == minimum) return 0
        val logMinimum = kotlin.math.ln(minimum.toDouble())
        val logMaximum = kotlin.math.ln(maximum.toDouble())
        val fraction = (kotlin.math.ln(safeValue.toDouble()) - logMinimum) /
            (logMaximum - logMinimum)
        return kotlin.math.round(fraction * steps).toInt().coerceIn(0, steps)
    }

    fun valueFor(progress: Int, steps: Int = DEFAULT_STEPS): Float {
        require(steps > 0)
        if (maximum == minimum) return minimum
        val fraction = progress.coerceIn(0, steps).toDouble() / steps.toDouble()
        val logMinimum = kotlin.math.ln(minimum.toDouble())
        val logMaximum = kotlin.math.ln(maximum.toDouble())
        return kotlin.math.exp(
            logMinimum + (logMaximum - logMinimum) * fraction
        ).toFloat().coerceIn(minimum, maximum)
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
