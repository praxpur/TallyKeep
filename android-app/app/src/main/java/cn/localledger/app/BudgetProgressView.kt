package cn.localledger.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Budget progress bar with rounded Material 3 track/fill and optional
 * current-time pace tick marker matching 小星记账's budget progress indicator.
 */
class BudgetProgressView(
    context: Context,
    trackColor: Int,
    fillColor: Int,
    markerColor: Int
) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var progress = 0f
    private var pace = -1f

    init {
        trackPaint.color = trackColor
        fillPaint.color = fillColor
        markerPaint.color = markerColor
        markerPaint.strokeCap = Paint.Cap.ROUND
        val d = context.resources.displayMetrics.density
        markerPaint.strokeWidth = max(2f * d, 2f)
    }

    fun setColors(trackColor: Int, fillColor: Int, markerColor: Int) {
        trackPaint.color = trackColor
        fillPaint.color = fillColor
        markerPaint.color = markerColor
        invalidate()
    }

    fun setValues(permille: Int, paceFraction: Float) {
        this.progress = max(0f, min(1f, permille / 1000f))
        this.pace = paceFraction
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val d = resources.displayMetrics.density
        val barHeight = min(h.toFloat(), max(4f * d, h * 0.45f))
        val top = (h - barHeight) / 2f
        val radius = barHeight / 2f

        rect.set(0f, top, w.toFloat(), top + barHeight)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        if (progress > 0f) {
            val fillRight = max(barHeight, w * progress)
            rect.set(0f, top, min(w.toFloat(), fillRight), top + barHeight)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
        }

        if (pace in 0f..1f) {
            val stroke = markerPaint.strokeWidth
            val half = stroke / 2f
            val x = max(half, min(w - half, w * pace))
            canvas.drawLine(x, half, x, h - half, markerPaint)
        }
    }
}
