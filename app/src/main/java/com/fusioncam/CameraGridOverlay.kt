package com.fusioncam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * A non-interactive 3x3 guide drawn above the live preview. It never modifies
 * saved photo or video pixels.
 */
internal class CameraGridOverlay(context: Context) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = 135
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val right = width.toFloat()
        val bottom = height.toFloat()
        CameraGridGeometry.positionsFor(width).forEach { x ->
            canvas.drawLine(x, 0f, x, bottom, gridPaint)
        }
        CameraGridGeometry.positionsFor(height).forEach { y ->
            canvas.drawLine(0f, y, right, y, gridPaint)
        }
    }
}

/** Pure grid geometry, kept separate so spacing can be regression-tested. */
internal object CameraGridGeometry {
    fun positionsFor(length: Int): List<Float> {
        if (length <= 0) return emptyList()
        return listOf(length / 3f, length * 2f / 3f)
    }
}
