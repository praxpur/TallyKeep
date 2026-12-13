package cn.localledger.app

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Shared 明细 / 账本 / 账户 switcher shown under the recycle bin toolbar.
 * Mirrors the three recycle bins of the reference app; switching replaces the activity
 * instead of stacking pages so the back stack stays one level deep.
 */
object RecycleBinTabs {
    const val TAB_BILLS = 0
    const val TAB_BOOKS = 1
    const val TAB_ACCOUNTS = 2

    @JvmStatic
    fun build(activity: Activity, ui: SettingsUi, selectedTab: Int): LinearLayout {
        val strip = ui.row()
        strip.gravity = Gravity.CENTER
        ui.pad(strip, 12, 2, 12, 6)
        addTab(activity, ui, strip, "账单回收站", "明细", selectedTab == TAB_BILLS, TAB_BILLS)
        addTab(activity, ui, strip, "账本回收站", "账本", selectedTab == TAB_BOOKS, TAB_BOOKS)
        addTab(activity, ui, strip, "账户回收站", "账户", selectedTab == TAB_ACCOUNTS, TAB_ACCOUNTS)
        return strip
    }

    private fun addTab(
        activity: Activity,
        ui: SettingsUi,
        strip: LinearLayout,
        description: String,
        text: String,
        selected: Boolean,
        tab: Int
    ) {
        if (strip.childCount > 0) {
            val spacer = View(activity)
            strip.addView(spacer, LinearLayout.LayoutParams(ui.dp(6f), 1))
        }
        val label = ui.label(text, 14, if (selected) ui.accent else ui.muted, selected)
        label.gravity = Gravity.CENTER
        label.isSingleLine = true
        label.contentDescription = description
        label.background = ui.shape(if (selected) ui.accentSoft else BudgetUiKit.surfaceHighColor(ui), 18f)
        ui.pad(label, 10, 9, 10, 9)
        label.setOnClickListener {
            if (!selected) open(activity, tab)
        }
        strip.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun open(activity: Activity?, tab: Int) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        when (tab) {
            TAB_BOOKS -> BookRecycleBinActivity.start(activity)
            TAB_ACCOUNTS -> AccountRecycleBinActivity.start(activity)
            else -> BillRecycleBinActivity.start(activity)
        }
        activity.finish()
    }
}
