@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : Activity() {
    private var ui: SettingsUi? = null
    private var root: LinearLayout? = null
    private lateinit var toolbarBar: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private var pageMode = PAGE_HOME
    private var rootIsSubpage = false
    private var categoriesFromBook = false
    private var categoryTabDirection = "expenses"
    private var pausedSinceCreate = false

    private fun date(t: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(t))

    private fun categoryDisplay(db: Ledger, code: String): String =
        CategoryStore.displayName(CategoryStore.byId(db.readableDatabase), code)

    override fun onCreate(b: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(b)
        if (b != null) {
            pageMode = validMode(b.getInt(EXTRA_PAGE_MODE, PAGE_HOME))
            rootIsSubpage = b.getBoolean("rootIsSubpage", false)
            categoriesFromBook = b.getBoolean("categoriesFromBook", false)
            val savedDir = b.getString("categoryTabDirection", "expenses")
            categoryTabDirection = if ("income" == savedDir) "income" else "expenses"
        } else {
            resolveIntent(intent)
        }
        initShell()
        renderPage(0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val prevMode = pageMode
        resolveIntent(intent)
        renderPage(if (pageMode == prevMode) 0 else 1)
    }

    private fun resolveIntent(intent: Intent?) {
        if (intent == null) {
            pageMode = PAGE_HOME
            rootIsSubpage = false
            return
        }
        pageMode = when {
            intent.hasExtra(EXTRA_PAGE_MODE) -> validMode(intent.getIntExtra(EXTRA_PAGE_MODE, PAGE_HOME))
            intent.getBooleanExtra("open_details", false) -> PAGE_AUTO
            else -> PAGE_HOME
        }
        rootIsSubpage = pageMode != PAGE_HOME
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putInt(EXTRA_PAGE_MODE, pageMode)
        state.putBoolean("rootIsSubpage", rootIsSubpage)
        state.putBoolean("categoriesFromBook", categoriesFromBook)
        state.putString("categoryTabDirection", categoryTabDirection)
        super.onSaveInstanceState(state)
    }

    override fun onBackPressed() {
        if (pageMode == PAGE_CATEGORIES && categoriesFromBook) {
            categoriesFromBook = false
            pageMode = PAGE_BOOK
            renderPage(-1)
            return
        }
        if (pageMode != PAGE_HOME && !rootIsSubpage) {
            pageMode = PAGE_HOME
            renderPage(-1)
            return
        }
        super.onBackPressed()
    }

    override fun onPause() {
        pausedSinceCreate = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate) {
            pausedSinceCreate = false
            renderPage(0)
        }
    }

    override fun onRequestPermissionsResult(
        request: Int,
        permissions: Array<String>,
        results: IntArray
    ) {
        super.onRequestPermissionsResult(request, permissions, results)
        SmsCapture.onPermissionResult(this, request, results)
    }

    private fun initShell() {
        val sUi = SettingsUi.create(this)
        ui = sUi
        val r = sUi.applyWindow()
        root = r
        toolbarBar = sUi.toolbar("设置") { handleToolbarBack() }
        r.addView(toolbarBar)
        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.isFillViewport = false
        scroll.clipToPadding = false
        body = sUi.col()
        sUi.pad(body, 16, 8, 16, 24)
        scroll.addView(body)
        r.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(r)
    }

    private fun handleToolbarBack() {
        if (pageMode == PAGE_CATEGORIES && categoriesFromBook) {
            categoriesFromBook = false
            pageMode = PAGE_BOOK
            renderPage(-1)
        } else if (pageMode != PAGE_HOME && !rootIsSubpage) {
            pageMode = PAGE_HOME
            renderPage(-1)
        } else {
            finish()
        }
    }

    private fun openSubpage(mode: Int) {
        val prev = pageMode
        categoriesFromBook = (prev == PAGE_BOOK && mode == PAGE_CATEGORIES)
        pageMode = mode
        renderPage(if (prev == mode) 0 else 1)
    }

    private fun show() {
        renderPage(0)
    }

    private fun renderPage(transitionDirection: Int) {
        if (root == null) initShell()
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        when (pageMode) {
            PAGE_AUTO -> showAutoCapturePage()
            PAGE_BOOK -> showBookPage()
            PAGE_NOTIFY -> showNotifyPage()
            PAGE_CATEGORIES -> showCategoriesPage()
            else -> showSettingsHome()
        }
        UiTransitions.playSlideTransition(scroll, transitionDirection)
    }

    private fun buildPage(title: String, @Suppress("UNUSED_PARAMETER") onBack: Runnable) {
        ui?.setToolbarTitle(toolbarBar, title)
    }

    private fun returnFromSubpage() {
        if (rootIsSubpage) finish()
        else {
            pageMode = PAGE_HOME
            renderPage(-1)
        }
    }

    private fun primaryContainer(): Int = if (ui!!.dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()
    private fun onPrimaryContainer(): Int = if (ui!!.dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()

    private fun segmentedRipple(fillColor: Int, mode: Int): Drawable {
        val sUi = ui!!
        val content = sUi.segmentedShape(fillColor, mode)
        val mask = sUi.segmentedShape(Color.WHITE, mode)
        return RippleDrawable(
            ColorStateList.valueOf(BudgetUiKit.softTint(sUi.accent, sUi.dark)), content, mask
        )
    }

    private fun settingRow(title: String, detail: String?, mode: Int, click: Runnable?): View =
        settingRow(0, ui!!.muted, title, detail, mode, click)

    private fun settingRow(
        iconRes: Int,
        title: String,
        detail: String?,
        mode: Int,
        click: Runnable?
    ): View = settingRow(iconRes, ui!!.muted, title, detail, mode, click)

    private fun settingRow(
        iconRes: Int,
        iconTint: Int,
        title: String,
        detail: String?,
        mode: Int,
        click: Runnable?
    ): View {
        val sUi = ui!!
        val r = sUi.row()
        r.minimumHeight = sUi.dp(56f)
        sUi.pad(r, 16, 10, 14, 10)
        r.background = segmentedRipple(sUi.surface, mode)
        if (iconRes != 0) {
            val icon = ImageView(this)
            icon.setImageResource(iconRes)
            icon.imageTintList = ColorStateList.valueOf(iconTint)
            val ip = LinearLayout.LayoutParams(sUi.dp(24f), sUi.dp(24f))
            ip.rightMargin = sUi.dp(16f)
            r.addView(icon, ip)
        }
        val c = sUi.col()
        c.addView(sUi.label(title, 15, sUi.text, false))
        if (!detail.isNullOrEmpty()) {
            val sub = sUi.label(detail, 12, sUi.muted, false)
            sUi.pad(sub, 0, 2, 0, 0)
            c.addView(sub)
        }
        r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        val chevron = ImageView(this)
        chevron.setImageResource(R.drawable.refund_ic_arrow_right_small)
        chevron.imageTintList = ColorStateList.valueOf(sUi.muted)
        val clp = LinearLayout.LayoutParams(sUi.dp(18f), sUi.dp(18f))
        clp.leftMargin = sUi.dp(8f)
        r.addView(chevron, clp)
        if (click != null) r.setOnClickListener { click.run() }
        return r
    }

    private fun showDialog(builder: MaterialAlertDialogBuilder, positiveDestructive: Boolean) {
        val sUi = ui!!
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(
                if (positiveDestructive) BudgetUiKit.errorColor(sUi) else sUi.accent
            )
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(sUi.muted)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(sUi.accent)
        }
        dialog.show()
    }

    private fun showNotice(message: String) {
        showDialog(
            MaterialAlertDialogBuilder(this).setMessage(message).setPositiveButton("知道了", null),
            false
        )
    }

    private fun showSettingsHome() {
        val sUi = ui!!
        buildPage("设置") { finish() }
        body.addView(settingRow(R.drawable.setting_ref_ic_bookmark_multiple_outline, "账本", "多账本、币种、标签、成员与分类", 0) { openSubpage(PAGE_BOOK) })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_palette_outline, "主题与显示", "主题、字体大小", 1) { AppearanceSettings.show(this) })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_widgets_outline, "首页定制", "卡片布局、可见模块与排序", 1) { HomeCustomization.show(this) { show() } })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_palette_outline, "底栏与明细样式", "底部导航与流水展示偏好", 1) { DisplayPreferences.show(this) { show() } })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_pencil_outline, "记账选项", "再记重置、备注联想、操作栏与快捷记账", 1) {
            SettingsDetailActivity.start(this, SettingsDetailActivity.SCREEN_ENTRY_OPTIONS)
        })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_chart_outline, "报表", "统计维度、周期与报表偏好", 1) { ReportSettings.show(this) { show() } })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_bell_outline, "通知", "提醒设置与通知权限", 1) { openSubpage(PAGE_NOTIFY) })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_shield_lock_outline, "应用锁", "指纹或系统锁屏验证", 1) { AppLock.showSettings(this) })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_widgets_outline, "扩展功能", "桌面小组件", 1) { LedgerWidgets.showSettings(this) })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_widgets_outline, "桌面小组件数据配置", "小组件展示账本、周期与脱敏设置", 1) { WidgetDataConfig.show(this) { show() } })
        sUi.gap(body, 2)
        body.addView(settingRow(R.drawable.setting_ref_ic_information_outline, "关于", getString(R.string.brand_about_title), 2) {
            SettingsDetailActivity.start(this, SettingsDetailActivity.SCREEN_ABOUT)
        })
    }

    private fun showBookPage() {
        val sUi = ui!!
        buildPage("账本") { returnFromSubpage() }
        var activeBookName = BookStore.DEFAULT_BOOK_NAME
        val db = Ledger(this)
        try {
            activeBookName = BookStore.getActiveBook(this, db.readableDatabase).name
        } catch (_: Exception) {
        } finally {
            db.close()
        }
        val current = sUi.row()
        current.minimumHeight = sUi.dp(56f)
        sUi.pad(current, 16, 12, 14, 12)
        current.background = segmentedRipple(sUi.surface, 3)
        val bookBadge = ImageView(this)
        bookBadge.setImageResource(R.drawable.setting_ref_ic_bookmark_multiple_outline)
        bookBadge.imageTintList = ColorStateList.valueOf(onPrimaryContainer())
        bookBadge.background = sUi.shape(primaryContainer(), 18f)
        val badgePad = sUi.dp(8f)
        bookBadge.setPadding(badgePad, badgePad, badgePad, badgePad)
        val bbp = LinearLayout.LayoutParams(sUi.dp(36f), sUi.dp(36f))
        bbp.rightMargin = sUi.dp(14f)
        current.addView(bookBadge, bbp)
        val currentInfo = sUi.col()
        currentInfo.addView(sUi.label("当前账本：$activeBookName", 15, sUi.text, true))
        sUi.gap(currentInfo, 2)
        currentInfo.addView(sUi.label("支持多账本创建、切换、封面配色与回收站管理，点击切换。", 12, sUi.muted, false))
        current.addView(currentInfo, LinearLayout.LayoutParams(0, -2, 1f))
        val currentArrow = ImageView(this)
        currentArrow.setImageResource(R.drawable.refund_ic_arrow_right_small)
        currentArrow.imageTintList = ColorStateList.valueOf(sUi.muted)
        val calp = LinearLayout.LayoutParams(sUi.dp(18f), sUi.dp(18f))
        calp.leftMargin = sUi.dp(8f)
        current.addView(currentArrow, calp)
        current.setOnClickListener { BooksActivity.start(this) }
        body.addView(current)

        body.addView(sUi.sectionTitle("账本与基础数据"))
        body.addView(settingRow("多账本管理与切换", "新建、编辑或切换当前使用账本", 0) { BooksActivity.start(this) })
        sUi.gap(body, 2)
        body.addView(settingRow("多币种与汇率", "管理记账币种与汇率换算", 1) { CurrenciesActivity.start(this) })
        sUi.gap(body, 2)
        body.addView(settingRow("标签管理", "创建与维护账单标签", 1) { TagsActivity.start(this) })
        sUi.gap(body, 2)
        body.addView(settingRow("成员/角色管理", "管理共同记账成员与角色", 2) { MembersActivity.start(this) })

        body.addView(sUi.sectionTitle("分类与规则"))
        body.addView(settingRow("新建账单分类", "自定义分类名称、收支类型与专属图标", 0) {
            SettingsDetailActivity.startCustomCategory(this, null, categoryTabDirection)
        })
        sUi.gap(body, 2)
        body.addView(settingRow("账单分类管理", "编辑系统与自定义分类、调整排序与数据迁移", 1) { openSubpage(PAGE_CATEGORIES) })
        sUi.gap(body, 2)
        body.addView(settingRow("分类层级与回收站", "管理二级分类层级与已删除分类恢复", 1) { CategoryManageActivity.start(this) })
        sUi.gap(body, 2)
        body.addView(settingRow("商户分类规则", "查看或删除你保存的规则", 2) {
            SettingsDetailActivity.start(this, SettingsDetailActivity.SCREEN_CATEGORY_RULES)
        })

        body.addView(sUi.sectionTitle("数据管理"))
        body.addView(settingRow("备份与导入导出", "本机 JSON 备份恢复与第三方账单导入导出", 0) {
            BackupExportActivity.start(this, BackupExportActivity.TAB_BACKUP)
        })
        sUi.gap(body, 2)
        body.addView(settingRow("回收站", "恢复已删除的账单、账本与账户", 2) {
            BillRecycleBin.show(this)
        })

        body.addView(sUi.sectionTitle("专项规则"))
        body.addView(settingRow("报销管理设置", "默认收款账户、统计口径与自动标记分类", 0) {
            ReimbursementSettings.show(this)
        })
        sUi.gap(body, 2)
        body.addView(settingRow("预算结转设置", "配置月度预算结余与超支自动结转规则", 2) {
            BudgetRollover.showSettings(this) {}
        })
    }

    private fun showNotifyPage() {
        val sUi = ui!!
        buildPage("通知") { returnFromSubpage() }
        val notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled()

        body.addView(sUi.sectionTitle("本地提醒"))
        body.addView(settingRow("备份提醒", BackupReminders.intervalSummary(this), 0) {
            BackupReminders.show(this) { show() }
        })
        sUi.gap(body, 2)
        body.addView(settingRow("账户余额与信用还款提醒", "前往账户页面，点击对应账户右上角菜单按账户开启", 2) {
            startActivity(Intent(this, AssetsActivity::class.java))
        })

        body.addView(sUi.sectionTitle("系统通知与识别权限"))
        body.addView(
            settingRow(
                R.drawable.setting_ref_ic_bell_outline,
                if (notificationsAllowed) sUi.accent else BudgetUiKit.errorColor(sUi),
                "应用通知开关",
                if (notificationsAllowed) "系统已允许拾账发送提醒通知" else "系统通知未开启，提醒将无法显示",
                0
            ) { openAppNotificationSettings() }
        )
        sUi.gap(body, 2)
        body.addView(
            settingRow(
                "支付宝通知识别",
                "通过系统通知访问读取支付提醒",
                1
            ) {
                openSystemSettings(
                    Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                    "无法打开通知访问设置，请在系统设置中开启拾账通知读取权限。"
                )
            }
        )
        sUi.gap(body, 2)
        body.addView(
            settingRow(
                "自动记账设置",
                "管理短信、无障碍识别与待确认记录",
                2
            ) { openSubpage(PAGE_AUTO) }
        )
    }

    private fun showAutoCapturePage() {
        val sUi = ui!!
        buildPage("自动记账") { returnFromSubpage() }
        body.addView(sUi.sectionTitle("自动识别配置"))
        body.addView(settingRow("自动记账设置", "配置识别与提示", 0) { AutoSettings.show(this) })
        sUi.gap(body, 2)
        body.addView(settingRow("短信自动记账", "设置号码过滤和短信识别", 1) { SmsCapture.showSettings(this) })
        sUi.gap(body, 2)
        body.addView(settingRow("监听应用、默认分类与草稿箱", "管理应用白名单、默认分类及自动记账草稿", 2) {
            AutoCaptureAdvanced.start(this)
        })

        body.addView(sUi.sectionTitle("系统权限与监听"))
        body.addView(
            settingRow(
                "支付页面识别",
                "识别微信、支付宝及购物应用的支付成功页面",
                0
            ) {
                openSystemSettings(
                    Settings.ACTION_ACCESSIBILITY_SETTINGS,
                    "无法打开无障碍设置，请在系统设置中开启拾账无障碍服务。"
                )
            }
        )
        sUi.gap(body, 2)
        body.addView(
            settingRow(
                "支付宝通知识别",
                "通过通知访问读取支付提醒",
                1
            ) {
                openSystemSettings(
                    Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                    "无法打开通知访问设置，请在系统设置中开启拾账通知读取权限。"
                )
            }
        )
        sUi.gap(body, 2)
        val overlayAllowed = Settings.canDrawOverlays(this)
        body.addView(
            settingRow(
                R.drawable.setting_ref_ic_shield_lock_outline,
                if (overlayAllowed) sUi.accent else sUi.muted,
                "通知识别悬浮提示",
                if (overlayAllowed) "已允许在其他应用上显示" else "为支付宝通知启用悬浮显示权限",
                2
            ) { openOverlaySettings() }
        )

        body.addView(sUi.sectionTitle("待确认识别记录"))
        renderPendingCandidates()
    }

    private fun renderPendingCandidates() {
        val sUi = ui!!
        var count = 0
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery(
                "SELECT id,time,amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time_source FROM candidates ORDER BY observed_at DESC LIMIT 100",
                null
            ).use { c ->
                val actions = ArrayList<Runnable>()
                val titles = ArrayList<String>()
                val descs = ArrayList<String>()
                while (c.moveToNext()) {
                    count++
                    val id = c.getString(0)
                    val amount = c.getString(2)
                    val dir = c.getString(3)
                    val status = c.getString(4)
                    val source = c.getString(5)
                    val merchant = c.getString(6)
                    val suggested = c.getString(7)
                    val reason = c.getString(8)
                    val method = c.getString(9)
                    val duplicate = c.getString(10)
                    val timeSource = c.getString(11)
                    val time = c.getLong(1)
                    val desc = "${date(time)} · 建议分类：${categoryDisplay(db, suggested)}" +
                        (if (merchant.isEmpty()) "" else " · $merchant") +
                        if (duplicate.isEmpty()) "" else " · 疑似重复"
                    titles.add("$source  ${if ("income" == dir) "收入" else "支出"} ¥$amount")
                    descs.add(desc)
                    actions.add(Runnable {
                        confirmCandidate(id, amount, dir, status, source, merchant, suggested, reason, method, duplicate, timeSource, time)
                    })
                }
                for (i in titles.indices) {
                    val mode = if (titles.size == 1) 3 else if (i == 0) 0 else if (i == titles.size - 1) 2 else 1
                    if (i > 0) sUi.gap(body, 2)
                    body.addView(settingRow(titles[i], descs[i], mode, actions[i]))
                }
            }
        } finally {
            db.close()
        }
        if (count == 0) {
            val empty = sUi.col()
            empty.minimumHeight = sUi.dp(56f)
            sUi.pad(empty, 16, 14, 16, 14)
            empty.background = sUi.segmentedShape(sUi.surface, 3)
            empty.addView(sUi.label("暂无待确认记录", 15, sUi.text, true))
            sUi.gap(empty, 3)
            empty.addView(sUi.label("开启自动识别后，识别到的交易会先显示在这里等待确认。", 12, sUi.muted, false))
            body.addView(empty)
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            showNotice("无法打开悬浮窗设置，请在系统设置中为拾账允许显示在其他应用上层。")
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            }
            startActivity(intent)
        } catch (_: Exception) {
            showNotice("无法打开系统通知设置，请在系统设置中管理拾账通知权限。")
        }
    }

    private fun openSystemSettings(action: String, fallbackMessage: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, fallbackMessage, Toast.LENGTH_LONG).show()
        }
    }

    private fun showCategoriesPage() {
        val sUi = ui!!
        buildPage("账单分类管理") { handleToolbarBack() }

        val tabs = sUi.row()
        val tabHolderBg = GradientDrawable()
        tabHolderBg.setColor(sUi.surface)
        tabHolderBg.cornerRadius = sUi.dp(24f).toFloat()
        tabs.background = tabHolderBg
        sUi.pad(tabs, 4, 4, 4, 4)
        val isIncomeTab = "income" == categoryTabDirection
        val dirOptions = arrayOf(arrayOf("expenses", "支出分类"), arrayOf("income", "收入分类"))
        for (opt in dirOptions) {
            val dirKey = opt[0]
            val active = dirKey == categoryTabDirection
            val tab = sUi.label(opt[1], 14, if (active) onPrimaryContainer() else sUi.muted, active)
            tab.gravity = Gravity.CENTER
            sUi.pad(tab, 12, 10, 12, 10)
            if (active) {
                tab.background = sUi.shape(primaryContainer(), 20f)
            }
            tab.setOnClickListener {
                categoryTabDirection = dirKey
                show()
            }
            tabs.addView(tab, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(tabs)
        sUi.gap(body, 12)

        body.addView(
            settingRow(
                R.drawable.reference_ic_action_add,
                sUi.accent,
                "新建账单分类",
                "为${if (isIncomeTab) "收入" else "支出"}添加自定义名称与专属图标",
                0
            ) { SettingsDetailActivity.startCategoryEditor(this, null, categoryTabDirection, true, "") }
        )
        sUi.gap(body, 2)
        body.addView(
            settingRow(
                "分类层级、隐藏与回收站",
                "管理二级大类归属、取消隐藏与恢复已删分类",
                2
            ) { CategoryManageActivity.start(this) }
        )

        val allInDir: List<CategoryStore.Category>
        val parentIds = HashMap<String, String>()
        val billCounts = HashMap<String, Int>()
        val customizedMap = HashMap<String, Boolean>()
        val db = Ledger(this)
        try {
            val wdb = db.writableDatabase
            CategoryManageActivity.ensure(wdb)
            allInDir = CategoryStore.list(wdb, categoryTabDirection)
            wdb.rawQuery("SELECT category_id, parent_id FROM category_hierarchy", null).use { cur ->
                while (cur.moveToNext()) {
                    parentIds[cur.getString(0)] = cur.getString(1) ?: ""
                }
            }
            wdb.rawQuery("SELECT raw FROM bills", null).use { cur ->
                while (cur.moveToNext()) {
                    try {
                        val cid = JSONObject(cur.getString(0)).optString("category", "")
                        if (cid.isNotEmpty()) billCounts[cid] = (billCounts[cid] ?: 0) + 1
                    } catch (_: JSONException) {
                    }
                }
            }
            for (cat in allInDir) {
                if (!cat.custom && CategoryStore.isSystemCustomized(wdb, cat.id)) {
                    customizedMap[cat.id] = true
                }
            }
        } finally {
            db.close()
        }

        body.addView(sUi.sectionTitle("分类列表与排序（共 ${allInDir.size} 项）"))
        if (allInDir.isEmpty()) {
            val empty = sUi.col()
            empty.minimumHeight = sUi.dp(56f)
            sUi.pad(empty, 16, 14, 16, 14)
            empty.background = sUi.segmentedShape(sUi.surface, 3)
            empty.addView(sUi.label("暂无可用分类", 14, sUi.text, true))
            sUi.gap(empty, 4)
            empty.addView(sUi.label("可点击上方“新建账单分类”或前往回收站恢复分类。", 12, sUi.muted, false))
            body.addView(empty)
            return
        }

        for (i in allInDir.indices) {
            val cat = allInDir[i]
            val pos = if (allInDir.size == 1) 3 else if (i == 0) 0 else if (i == allInDir.size - 1) 2 else 1
            val parentId = parentIds[cat.id] ?: ""
            val siblings = siblingsInGroup(allInDir, parentIds, parentId)
            val sibIdx = siblings.indexOf(cat.id)
            val customized = customizedMap[cat.id] == true
            val used = billCounts[cat.id] ?: 0
            body.addView(
                categoryManageRow(
                    cat,
                    isIncomeTab,
                    parentId.isNotEmpty(),
                    customized,
                    used,
                    pos,
                    siblings,
                    sibIdx
                )
            )
            if (i < allInDir.size - 1) sUi.gap(body, 2)
        }
    }

    private fun categoryManageRow(
        cat: CategoryStore.Category,
        isIncomeTab: Boolean,
        isChild: Boolean,
        customized: Boolean,
        billCount: Int,
        segMode: Int,
        siblings: List<String>,
        sibIdx: Int
    ): View {
        val sUi = ui!!
        val row = sUi.row()
        row.minimumHeight = sUi.dp(56f)
        sUi.pad(row, if (isChild) 28 else 16, 10, 12, 10)
        row.background = segmentedRipple(sUi.surface, segMode)

        val icon = ImageView(this)
        icon.setImageResource(ReferenceCategoryIcon.resource(cat.iconKey, cat.name, isIncomeTab))
        icon.imageTintList = ColorStateList.valueOf(if (cat.custom || customized) sUi.accent else sUi.muted)
        val ip = LinearLayout.LayoutParams(sUi.dp(24f), sUi.dp(24f))
        ip.rightMargin = sUi.dp(14f)
        row.addView(icon, ip)

        val info = sUi.col()
        info.addView(sUi.label(if (isChild) "↳ ${cat.name}" else cat.name, 15, sUi.text, false))
        val kindTag = if (cat.custom) "自定义" else if (customized) "系统(已修改)" else "系统默认"
        val dirTag = if ("all" == cat.direction) "通用" else if ("income" == cat.direction) "收入" else "支出"
        val subText = "$kindTag · $dirTag" + if (billCount > 0) " · $billCount 笔账单" else ""
        val sub = sUi.label(subText, 12, sUi.muted, false)
        sUi.pad(sub, 0, 2, 0, 0)
        info.addView(sub)
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        if (sibIdx > 0) {
            row.addView(orderChip("↑") { applySiblingOrder(siblings, sibIdx, sibIdx - 1) })
        }
        if (sibIdx >= 0 && sibIdx < siblings.size - 1) {
            row.addView(orderChip("↓") { applySiblingOrder(siblings, sibIdx, sibIdx + 1) })
        }

        row.setOnClickListener { showCategoryActionsDialog(cat, customized, siblings, sibIdx) }
        return row
    }

    private fun orderChip(textLabel: String, onClick: Runnable): View {
        val sUi = ui!!
        val btn = sUi.label(textLabel, 13, sUi.accent, true)
        btn.gravity = Gravity.CENTER
        btn.background = sUi.shape(primaryContainer(), 8f)
        btn.setTextColor(onPrimaryContainer())
        val lp = LinearLayout.LayoutParams(sUi.dp(28f), sUi.dp(28f))
        lp.leftMargin = sUi.dp(6f)
        btn.layoutParams = lp
        btn.setOnClickListener { onClick.run() }
        return btn
    }

    private fun applySiblingOrder(siblings: List<String>, fromIdx: Int, toIdx: Int) {
        if (fromIdx < 0 || toIdx < 0 || fromIdx >= siblings.size || toIdx >= siblings.size) return
        val ordered = ArrayList(siblings)
        val moved = ordered.removeAt(fromIdx)
        ordered.add(toIdx, moved)
        val db = Ledger(this)
        try {
            CategoryStore.reorderSiblings(db.writableDatabase, ordered)
        } finally {
            db.close()
        }
        show()
    }

    private fun showCategoryActionsDialog(
        cat: CategoryStore.Category,
        customized: Boolean,
        siblings: List<String>,
        sibIdx: Int
    ) {
        val sUi = ui!!
        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()

        labels.add("编辑名称、方向与图标")
        actions.add(Runnable {
            SettingsDetailActivity.startCategoryEditor(this, cat.id, categoryTabDirection, true, null)
        })

        if (!cat.custom && customized) {
            labels.add("恢复系统默认")
            actions.add(Runnable { CategoryEditorUi.confirmResetSystemCategory(this, sUi, cat) { show() } })
        }
        if (sibIdx > 0) {
            labels.add("置顶")
            actions.add(Runnable { applySiblingOrder(siblings, sibIdx, 0) })
            labels.add("上移")
            actions.add(Runnable { applySiblingOrder(siblings, sibIdx, sibIdx - 1) })
        }
        if (sibIdx >= 0 && sibIdx < siblings.size - 1) {
            labels.add("下移")
            actions.add(Runnable { applySiblingOrder(siblings, sibIdx, sibIdx + 1) })
        }
        labels.add("迁移原分类数据到其他分类...")
        actions.add(Runnable { CategoryEditorUi.showMigrateDialog(this, sUi, cat) { show() } })

        if ("other" != cat.id) {
            labels.add("隐藏分类")
            actions.add(Runnable {
                val db = Ledger(this)
                try {
                    CategoryEditorUi.setCategoryHidden(db.writableDatabase, cat.id, true)
                } finally {
                    db.close()
                }
                show()
            })
        }
        if (cat.custom) {
            labels.add("移入回收站")
            actions.add(Runnable { CategoryEditorUi.confirmDeleteOrTrash(this, sUi, cat, true) { show() } })
            labels.add("永久删除并迁移...")
            actions.add(Runnable { CategoryEditorUi.confirmDeleteOrTrash(this, sUi, cat, false) { show() } })
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(cat.name)
            .setItems(labels.toTypedArray()) { _, which -> actions[which].run() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmCandidate(
        id: String,
        amount: String,
        direction: String,
        status: String,
        source: String,
        merchant: String,
        suggested: String,
        reason: String,
        method: String,
        duplicate: String,
        timeSource: String,
        time: Long
    ) {
        CandidateConfirmDialog.show(
            this, id, amount, direction, status, source, merchant, suggested,
            reason, method, duplicate, timeSource, time
        ) { show() }
    }

    companion object {
        const val EXTRA_PAGE_MODE = "page_mode"
        const val PAGE_HOME = 0
        const val PAGE_AUTO = 1
        const val PAGE_BOOK = 2
        const val PAGE_NOTIFY = 3
        const val PAGE_CATEGORIES = 4

        @JvmStatic
        fun start(context: Context, mode: Int) {
            context.startActivity(Intent(context, SettingsActivity::class.java).putExtra(EXTRA_PAGE_MODE, mode))
        }

        private fun validMode(value: Int): Int =
            if (value in PAGE_HOME..PAGE_CATEGORIES) value else PAGE_HOME

        private fun siblingsInGroup(
            allInDir: List<CategoryStore.Category>,
            parentIds: Map<String, String>,
            parentId: String?
        ): List<String> {
            val list = ArrayList<String>()
            val targetParent = parentId ?: ""
            for (c in allInDir) {
                val p = parentIds[c.id] ?: ""
                if (targetParent == p) list.add(c.id)
            }
            return list
        }
    }
}
