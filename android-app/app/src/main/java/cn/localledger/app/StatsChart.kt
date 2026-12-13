package cn.localledger.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Monthly chart with selectable days and category slices. */
class StatsChart(
    c: Context,
    private val stats: Statistics,
    @Suppress("UNUSED_PARAMETER") ink: Int,
    private val accent: Int,
    private val muted: Int,
    private val pie: Boolean
) : View(c) {
    interface SelectionListener {
        fun onDay(day: Int)
        fun onCategory(category: String)
        fun onCategoryList()
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var listener: SelectionListener? = null

    init {
        isClickable = true
        contentDescription = if (pie) {
            "正分类净额占比图，负分类净额见分类列表，点击扇区查看对应账单"
        } else {
            "每日金额柱状图，点击某一天查看对应账单，也可通过明细按钮选择日期"
        }
    }

    fun setSelectionListener(l: SelectionListener?) {
        listener = l
    }

    private fun dp(x: Float): Float = x * resources.displayMetrics.density

    private fun sp(x: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, x, resources.displayMetrics)

    private fun pieStroke(): Float =
        max(dp(11f), min(dp(18f), min(width, height) * 0.13f))

    private fun pieBounds(): RectF {
        val stroke = pieStroke()
        val size = max(0f, min(width, height) - stroke - dp(8f))
        return RectF((width - size) / 2f, (height - size) / 2f, (width + size) / 2f, (height + size) / 2f)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat()
        val h = height.toFloat()
        val dark =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        if (pie) {
            val positive = stats.positiveCategoryTotal()
            if (positive.signum() == 0) {
                p.color = muted
                p.textSize = sp(13f)
                c.drawText(
                    if (stats.hasNegativeCategories()) "分类净额均不为正，请查看明细" else "暂无分类净额",
                    dp(12f),
                    h / 2f,
                    p
                )
                return
            }
            val r = pieBounds()
            val colors = intArrayOf(
                accent,
                0xffe55a42.toInt(),
                0xffe4b218.toInt(),
                0xffe49110.toInt(),
                0xff2aa6da.toInt(),
                0xff237fd9.toInt(),
                0xffb4cd0e.toInt(),
                0xff0c8f85.toInt()
            )
            var start = -90f
            var i = 0
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.BUTT
            p.strokeWidth = pieStroke()
            for (e in stats.sorted()) {
                if (e.value.signum() <= 0) continue
                var sweep = e.value.divide(positive, 8, RoundingMode.HALF_UP).toFloat() * 360f
                sweep = max(0f, min(sweep, 270f - start))
                p.color = colors[i++ % colors.size]
                c.drawArc(r, start, sweep, false, p)
                start += sweep
            }
            p.style = Paint.Style.FILL
            if (stats.hasNegativeCategories()) {
                p.color = muted
                p.textSize = sp(11f)
                p.textAlign = Paint.Align.CENTER
                c.drawText("仅正净额占比", w / 2f, h / 2f, p)
                p.textAlign = Paint.Align.LEFT
            }
            return
        }
        if (stats.daily.isEmpty()) return
        val left = dp(6f)
        val right = dp(6f)
        val top = dp(15f)
        val bottom = h - dp(28f)
        val usable = w - left - right
        if (usable <= 0 || bottom <= top) return
        val range = Statistics.SignedRange(Array(stats.daily.size) { stats.daily[it] })
        val plotHeight = bottom - top
        val zero = top + plotHeight * range.fractionFromTop(BigDecimal.ZERO)
        p.style = Paint.Style.STROKE
        p.color = (muted and 0x00ffffff) or 0x48000000
        p.strokeWidth = dp(1f)
        c.drawLine(left, zero, w - right, zero, p)
        p.style = Paint.Style.FILL
        val negColor = if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
        val cell = usable / stats.daily.size
        for (i in stats.daily.indices) {
            val value = stats.daily[i]
            if (value.signum() == 0) continue
            val y = top + plotHeight * range.fractionFromTop(value)
            val x = left + cell * i + cell * 0.18f
            p.color = if (value.signum() > 0) accent else negColor
            c.drawRoundRect(
                x,
                min(zero, y),
                x + max(dp(2f), cell * 0.64f),
                max(zero, y),
                dp(3f),
                dp(3f),
                p
            )
        }
        p.color = muted
        p.textSize = sp(9f)
        c.drawText("0", left, max(top + dp(9f), min(bottom, zero - dp(3f))), p)
        p.textSize = sp(11f)
        c.drawText("1日", left, h - dp(6f), p)
        val end = "${stats.daily.size}日"
        c.drawText(end, w - right - p.measureText(end), h - dp(6f), p)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val currentListener = listener ?: return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) return true
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val x = event.x
        val y = event.y
        if (x < 0 || y < 0 || x > width || y > height) return true
        if (pie) {
            val positive = stats.positiveCategoryTotal()
            if (positive.signum() == 0) {
                performClick()
                currentListener.onCategoryList()
                return true
            }
            val r = pieBounds()
            val dx = x - r.centerX()
            val dy = y - r.centerY()
            val radius = hypot(dx.toDouble(), dy.toDouble())
            if (radius > r.width() / 2.0 + dp(20f)) return true
            if (radius < dp(16f)) {
                performClick()
                currentListener.onCategoryList()
                return true
            }
            val angle = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 450) % 360
            var progress = 0.0
            var last: String? = null
            for (entry in stats.sorted()) {
                if (entry.value.signum() <= 0) continue
                last = entry.key
                progress += entry.value.divide(positive, 12, RoundingMode.HALF_UP).toDouble() * 360
                if (angle < progress) {
                    performClick()
                    currentListener.onCategory(last)
                    return true
                }
            }
            if (last != null) {
                performClick()
                currentListener.onCategory(last)
            }
            return true
        }
        val left = dp(6f)
        val usable = width - dp(12f)
        if (usable <= 0) return true
        val day = max(1, min(stats.daily.size, ((x - left) / (usable / stats.daily.size)).toInt() + 1))
        performClick()
        currentListener.onDay(day)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
