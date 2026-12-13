package cn.localledger.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reveals a trailing delete action while leaving deletion to the confirmation dialog. */
@SuppressLint("ViewConstructor")
class SwipeDeleteRow(context: Context, private val content: View, onDelete: Runnable?) : FrameLayout(context) {
    private val deleteAction: TextView
    private val actionWidth: Int = dp(ACTION_WIDTH_DP)
    private val touchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var startTranslation = 0f
    private var dragging = false

    init {
        val onErrorContainer = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorOnErrorContainer,
            Color.WHITE
        )
        val errorContainer = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorErrorContainer,
            0xffba1a1a.toInt()
        )
        val cornerRadius = dp(CARD_RADIUS_DP).toFloat()

        deleteAction = TextView(context)
        deleteAction.text = "删除"
        deleteAction.textSize = 14f
        deleteAction.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        deleteAction.gravity = Gravity.CENTER
        deleteAction.contentDescription = "删除这笔账单"
        deleteAction.setTextColor(onErrorContainer)

        val background = GradientDrawable()
        background.setColor(errorContainer)
        background.cornerRadius = cornerRadius
        val mask = GradientDrawable()
        mask.setColor(Color.WHITE)
        mask.cornerRadius = cornerRadius
        val rippleColor = Color.argb(
            40,
            Color.red(onErrorContainer),
            Color.green(onErrorContainer),
            Color.blue(onErrorContainer)
        )
        deleteAction.background = RippleDrawable(ColorStateList.valueOf(rippleColor), background, mask)
        deleteAction.visibility = INVISIBLE

        addView(deleteAction, LayoutParams(actionWidth - dp(ACTION_GAP_DP), LayoutParams.MATCH_PARENT, Gravity.END))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        deleteAction.setOnClickListener {
            settle(false)
            onDelete?.run()
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).roundToInt()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                content.animate().cancel()
                startX = event.x
                startY = event.y
                startTranslation = content.translationX
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - startX
                val dy = event.y - startY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy) && (dx < 0 || startTranslation < 0)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val translation = startTranslation + event.x - startX
                deleteAction.visibility = VISIBLE
                content.translationX = max(-actionWidth.toFloat(), min(0f, translation))
                return true
            }
            MotionEvent.ACTION_UP -> settle(content.translationX <= -actionWidth / 2f)
            MotionEvent.ACTION_CANCEL -> settle(startTranslation <= -actionWidth / 2f)
            else -> return true
        }
        dragging = false
        parent?.requestDisallowInterceptTouchEvent(false)
        return true
    }

    private fun settle(open: Boolean) {
        content.animate().cancel()
        if (open) deleteAction.visibility = VISIBLE
        content.animate().translationX(if (open) -actionWidth.toFloat() else 0f).setDuration(150)
            .withEndAction { deleteAction.visibility = if (open) VISIBLE else INVISIBLE }
            .start()
    }

    companion object {
        private const val ACTION_WIDTH_DP = 84
        private const val ACTION_GAP_DP = 4
        private const val CARD_RADIUS_DP = 16
    }
}
