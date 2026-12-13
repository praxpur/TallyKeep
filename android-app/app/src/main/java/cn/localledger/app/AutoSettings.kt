package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.widget.LinearLayout
import com.google.android.material.materialswitch.MaterialSwitch

/** Controls the existing automatic recognition services without revoking Android permissions. */
internal object AutoSettings {
    private const val PREFS = "automatic_capture"

    @JvmStatic
    fun enabled(c: Context, key: String): Boolean =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(key, true)

    @JvmStatic
    fun pageEnabled(c: Context, packageName: String): Boolean =
        enabled(c, "page") && enabled(c, "page:$packageName")

    @JvmStatic
    fun show(a: Activity) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_AUTO_SETTINGS)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        val prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        body.addView(
            ui.infoCard(
                R.drawable.setting_ref_ic_bell_outline,
                "自动识别说明",
                "关闭识别后保留已有草稿；系统无障碍与通知权限需在系统设置中管理。"
            )
        )

        val pageKeys = arrayOf(
            "page",
            "page:com.tencent.mm",
            "page:com.eg.android.AlipayGphone",
            "page:com.taobao.taobao",
            "page:com.sankuai.meituan",
            "page:com.sankuai.meituan.takeoutnew",
            "page:com.jingdong.app.mall",
            "page:com.xunmeng.pinduoduo",
            "page:cn.qimate.bike"
        )
        val pageTitles = arrayOf(
            "支付页面识别", "识别微信页面", "识别支付宝页面", "识别淘宝页面",
            "识别美团页面", "识别美团外卖页面", "识别京东页面", "识别拼多多页面",
            "识别7MA出行页面"
        )
        val notifyKeys = arrayOf("notification", "popup")
        val notifyTitles = arrayOf("识别支付宝通知", "识别后显示悬浮提示")

        body.addView(ui.sectionTitle("支付页面识别"))
        val pageSwitches = arrayOfNulls<MaterialSwitch>(pageKeys.size)
        val pageGroup = ui.col()
        for (i in pageKeys.indices) {
            val mode = if (i == 0) 0 else if (i == pageKeys.size - 1) 2 else 1
            val sub = if (i == 0) "总开关，关闭后暂停所有应用支付页面识别" else null
            pageSwitches[i] = ui.switchRow(pageGroup, pageTitles[i], sub, prefs.getBoolean(pageKeys[i], true), mode)
            if (i < pageKeys.size - 1) ui.gap(pageGroup, 2)
        }
        body.addView(pageGroup)

        body.addView(ui.sectionTitle("通知与悬浮提示"))
        val notifySwitches = arrayOfNulls<MaterialSwitch>(notifyKeys.size)
        val notifyGroup = ui.col()
        for (i in notifyKeys.indices) {
            val mode = if (i == 0) 0 else 2
            notifySwitches[i] = ui.switchRow(notifyGroup, notifyTitles[i], null, prefs.getBoolean(notifyKeys[i], true), mode)
            if (i < notifyKeys.size - 1) ui.gap(notifyGroup, 2)
        }
        body.addView(notifyGroup)

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val edit = prefs.edit()
                for (i in pageKeys.indices) edit.putBoolean(pageKeys[i], pageSwitches[i]!!.isChecked)
                for (i in notifyKeys.indices) edit.putBoolean(notifyKeys[i], notifySwitches[i]!!.isChecked)
                edit.apply()
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }
}
