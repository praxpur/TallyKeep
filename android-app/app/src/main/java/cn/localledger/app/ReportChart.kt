package cn.localledger.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Drawing uses only caller-provided data; accounting policy stays with the caller. */
class ReportChart : View {
    fun interface Selection {
        fun select(index: Int)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val statistics: Statistics?
    private val months: Array<BigDecimal>?
    private val labels: Array<String>?
    private val color: Int
    private val ink: Int
    private val muted: Int
    private val centerLabel: String
    private var selection: Selection? = null

    constructor(
        context: Context,
        statistics: Statistics,
        color: Int,
        ink: Int,
        centerLabel: String
    ) : super(context) {
        this.statistics = statistics
        this.months = null
        this.labels = null
        this.color = color
        this.ink = ink
        this.muted = ink
        this.centerLabel = centerLabel
        contentDescription = "${centerLabel}分类图，扇区仅表示正分类净额，中心为全部分类净额；负分类金额见分类列表"
        isClickable = true
    }

    constructor(
        context: Context,
        months: Array<BigDecimal>,
        labels: Array<String>?,
        color: Int,
        muted: Int
    ) : super(context) {
        this.statistics = null
        this.months = months
        this.labels = labels
        this.color = color
        this.ink = muted
        this.muted = muted
        this.centerLabel = ""
        contentDescription = "逐月趋势图"
        isClickable = true
    }

    fun setSelection(listener: Selection?) {
        selection = listener
    }

    private fun dp(n: Float): Float = n * resources.displayMetrics.density

    private fun sp(n: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, n, resources.displayMetrics)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (statistics != null) {
            drawRing(canvas, statistics)
        } else {
            drawTrend(canvas)
        }
    }

    private fun drawRing(canvas: Canvas, stats: Statistics) {
        val minDim = min(width, height).toFloat()
        val stroke = max(dp(12f), min(dp(17f), minDim * 0.12f))
        val size = max(0f, minDim - stroke - dp(8f))
        val left = (width - size) / 2f
        val top = (height - size) / 2f
        val bounds = RectF(left, top, left + size, top + size)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.BUTT
        paint.shader = null
        val positive = stats.positiveCategoryTotal()
        if (positive.signum() == 0) {
            paint.color = color
            canvas.drawArc(bounds, 0f, 360f, false, paint)
        } else {
            val secondaryEnd =
                if (color == 0xff0c8f85.toInt() || color == 0xff0d7a5f.toInt() || color == 0xff5dd4b1.toInt()) {
                    0xffe55a42.toInt()
                } else {
                    0xff0c8f85.toInt()
                }
            val palette = intArrayOf(
                color,
                0xffe4b218.toInt(),
                0xffe49110.toInt(),
                0xff2aa6da.toInt(),
                0xff237fd9.toInt(),
                0xffb4cd0e.toInt(),
                secondaryEnd
            )
            var i = 0
            var start = -90f
            for (e in stats.sorted()) {
                if (e.value.signum() <= 0) continue
                var sweep = e.value.divide(positive, 8, RoundingMode.HALF_UP).toFloat() * 360f
                sweep = max(0f, min(sweep, 270f - start))
                paint.color = palette[i++ % palette.size]
                canvas.drawArc(bounds, start, sweep, false, paint)
                start += sweep
            }
        }
        val negative = stats.hasNegativeCategories()
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.color = (ink and 0x00ffffff) or 0xd9000000.toInt()
        paint.textSize = sp(12f)
        canvas.drawText(centerLabel, width / 2f, height / 2f - dp(if (negative) 11f else 3f), paint)
        paint.color = ink
        paint.textSize = sp(14f)
        canvas.drawText(
            stats.total.setScale(2, RoundingMode.HALF_UP).toPlainString(),
            width / 2f,
            height / 2f + dp(if (negative) 5f else 13f),
            paint
        )
        if (negative) {
            paint.color = (muted and 0x00ffffff) or 0xb3000000.toInt()
            paint.textSize = sp(9.5f)
            canvas.drawText("仅正净额占比", width / 2f, height / 2f + dp(21f), paint)
        }
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawTrend(canvas: Canvas) {
        val monthValues = months ?: return
        if (monthValues.isEmpty()) return
        val left = dp(12f)
        val right = width - dp(12f)
        val top = dp(16f)
        val bottom = height - dp(30f)
        val w = right - left
        if (w <= 0 || bottom <= top) return
        val range = Statistics.SignedRange(Array(monthValues.size) { monthValues[it] })
        val h = bottom - top
        paint.shader = null
        if (range.span.signum() == 0) {
            val flatY = top + h * 0.45f
            val fill = Path()
            fill.moveTo(left, bottom)
            fill.lineTo(left, flatY)
            fill.lineTo(right, flatY)
            fill.lineTo(right, bottom)
            fill.close()
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f,
                flatY,
                0f,
                bottom,
                (color and 0x00ffffff) or 0x66000000,
                color and 0x00ffffff,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(fill, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2f)
            paint.color = color
            canvas.drawLine(left, flatY, right, flatY, paint)
        } else {
            val zero = top + h * range.fractionFromTop(BigDecimal.ZERO)
            if (range.min.signum() < 0) {
                paint.color = (muted and 0x00ffffff) or 0x44000000
                paint.strokeWidth = dp(1f)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(left, zero, right, zero, paint)
            } else {
                paint.color = (muted and 0x00ffffff) or 0x26000000
                paint.strokeWidth = dp(1f)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(left, bottom, right, bottom, paint)
            }
            val fill = Path()
            val line = Path()
            for (i in monthValues.indices) {
                val x = left + if (monthValues.size == 1) w / 2f else w * i / (monthValues.size - 1)
                val y = top + h * range.fractionFromTop(monthValues[i])
                if (i == 0) {
                    line.moveTo(x, y)
                    fill.moveTo(x, zero)
                    fill.lineTo(x, y)
                } else {
                    line.lineTo(x, y)
                    fill.lineTo(x, y)
                }
            }
            val last = if (monthValues.size == 1) left + w / 2f else right
            fill.lineTo(last, zero)
            fill.close()
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f,
                top,
                0f,
                max(top + 1f, zero),
                (color and 0x00ffffff) or 0x66000000,
                color and 0x00ffffff,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(fill, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2f)
            paint.color = color
            canvas.drawPath(line, paint)
            paint.style = Paint.Style.FILL
            for (i in monthValues.indices) {
                if (monthValues[i].signum() == 0) continue
                val x = left + if (monthValues.size == 1) w / 2f else w * i / (monthValues.size - 1)
                canvas.drawCircle(x, top + h * range.fractionFromTop(monthValues[i]), dp(2.5f), paint)
            }
            if (range.min.signum() < 0) {
                paint.textSize = sp(9f)
                paint.color = muted
                canvas.drawText("0", left, max(top + dp(9f), min(bottom, zero - dp(3f))), paint)
            }
        }
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = muted
        paint.textSize = sp(11f)
        paint.textAlign = Paint.Align.CENTER
        val labelArray = labels
        if (labelArray != null) {
            var i = 0
            while (i < monthValues.size && i < labelArray.size) {
                val x = left + if (monthValues.size == 1) w / 2f else w * i / (monthValues.size - 1)
                canvas.drawText(labelArray[i], x, height - dp(8f), paint)
                i++
            }
        }
        paint.textAlign = Paint.Align.LEFT
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val sel = selection ?: return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) return true
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        if (statistics != null) {
            val positive = statistics.positiveCategoryTotal()
            if (positive.signum() == 0) return true
            val angle =
                (Math.toDegrees(atan2((event.y - height / 2f).toDouble(), (event.x - width / 2f).toDouble())) + 450) % 360
            var position = 0.0
            val rows = statistics.sorted()
            for (i in rows.indices) {
                val n = rows[i].value
                if (n.signum() <= 0) continue
                position += n.divide(positive, 10, RoundingMode.HALF_UP).toDouble() * 360
                if (angle < position) {
                    performClick()
                    sel.select(i)
                    break
                }
            }
        } else if (months != null && months.isNotEmpty()) {
            val left = dp(8f)
            val w = width - dp(16f)
            val index = if (w <= 0) 0 else ((event.x - left) * (months.size - 1) / w).roundToInt()
            performClick()
            sel.select(max(0, min(months.size - 1, index)))
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
