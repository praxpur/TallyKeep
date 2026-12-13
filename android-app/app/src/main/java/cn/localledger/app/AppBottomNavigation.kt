package cn.localledger.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.roundToInt

/** Shared three-destination navigation; the Material view owns its selection animation. */
class AppBottomNavigation(context: Context, dark: Boolean, initial: Int) : BottomNavigationView(context) {

    fun interface DestinationListener {
        fun onDestination(destination: Int)
    }

    private var settingSelection = false
    private var listener: DestinationListener? = null
    private var pending: Runnable? = null

    init {
        // The host supplies the system navigation inset below this fixed-height bar.
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets -> insets }
        setBackgroundColor(if (dark) 0xff1d2024.toInt() else 0xffeceef4.toInt())
        minimumHeight = dp(56)
        elevation = 0f
        val order = resolveOrder(DisplayPreferences.getBottomBarOrder(context))
        for (i in order.indices) {
            addDestination(order[i], i)
        }
        visibility = if (DisplayPreferences.isShowBottomBar(context)) View.VISIBLE else View.GONE
        labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_UNLABELED
        isItemHorizontalTranslationEnabled = false
        itemIconSize = dp(24)
        isItemActiveIndicatorEnabled = true
        itemActiveIndicatorWidth = dp(56)
        itemActiveIndicatorHeight = dp(32)
        itemActiveIndicatorShapeAppearance = ShapeAppearanceModel.builder().setAllCornerSizes(dp(16).toFloat()).build()
        itemActiveIndicatorColor = ColorStateList.valueOf(if (dark) 0xff3b4858.toInt() else 0xffd6e4f7.toInt())
        val checked = if (dark) 0xffd6e4f7.toInt() else 0xff3b4858.toInt()
        val normal = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        val tint = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(checked, normal))
        itemIconTintList = tint
        itemTextColor = tint
        selectedItemId = initial
        setOnItemSelectedListener { item ->
            if (settingSelection) return@setOnItemSelectedListener true
            cancelPending()
            val currentListener = listener ?: return@setOnItemSelectedListener false
            currentListener.onDestination(item.itemId)
            true
        }
        setOnItemReselectedListener { cancelPending() }
    }

    private fun addDestination(id: Int, orderIndex: Int) {
        when (id) {
            HOME -> menu.add(0, HOME, orderIndex, "首页")
                .setIcon(icon(R.drawable.reference_ic_home, R.drawable.reference_ic_home_outline))
            ACCOUNT -> menu.add(0, ACCOUNT, orderIndex, "账户")
                .setIcon(icon(R.drawable.reference_ic_account, R.drawable.reference_ic_account_outline))
            REPORT -> menu.add(0, REPORT, orderIndex, "报表")
                .setIcon(icon(R.drawable.reference_ic_chart, R.drawable.reference_ic_chart_outline))
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).roundToInt()
    }

    private fun icon(checked: Int, unchecked: Int): Drawable {
        val state = StateListDrawable()
        state.addState(intArrayOf(android.R.attr.state_checked), ContextCompat.getDrawable(context, checked))
        state.addState(intArrayOf(), ContextCompat.getDrawable(context, unchecked))
        return state
    }

    fun setDestinationListener(value: DestinationListener?) {
        listener = value
    }

    fun afterSelection(action: Runnable) {
        cancelPending()
        val runnable = Runnable {
            pending = null
            action.run()
        }
        pending = runnable
        postDelayed(runnable, 220)
    }

    fun cancelPending() {
        val p = pending
        if (p != null) {
            removeCallbacks(p)
            pending = null
        }
    }

    fun selectSilently(destination: Int) {
        settingSelection = true
        try {
            selectedItemId = destination
        } finally {
            settingSelection = false
        }
    }

    companion object {
        const val HOME = 1001
        const val ACCOUNT = 1002
        const val REPORT = 1003

        private fun resolveOrder(order: String): IntArray {
            return when (order) {
                DisplayPreferences.BAR_HOME_REPORT_ACCOUNT -> intArrayOf(HOME, REPORT, ACCOUNT)
                DisplayPreferences.BAR_ACCOUNT_HOME_REPORT -> intArrayOf(ACCOUNT, HOME, REPORT)
                else -> intArrayOf(HOME, ACCOUNT, REPORT)
            }
        }
    }
}
