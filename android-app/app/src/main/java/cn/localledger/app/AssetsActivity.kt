@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Account balances change only for explicitly linked, versioned postings or manual reconciliation. */
class AssetsActivity : Activity() {
    companion object {
        const val EXTRA_SUBPAGE = "subpage"
        const val EXTRA_SUBPAGE_ONLY = "subpage_only"
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val SUBPAGE_DETAIL = "detail"
        const val SUBPAGE_MANAGE = "manage"
        const val SUBPAGE_CHART = "chart"
        const val SUBPAGE_MANAGEMENT = "management"

        @JvmStatic
        fun openSubpage(context: Context, subpage: String, accountId: String?) {
            val intent = Intent(context, AssetsActivity::class.java)
            intent.putExtra(EXTRA_SUBPAGE, subpage)
            intent.putExtra(EXTRA_SUBPAGE_ONLY, true)
            if (accountId != null) intent.putExtra(EXTRA_ACCOUNT_ID, accountId)
            context.startActivity(intent)
        }
    }

    private var content: LinearLayout? = null
    private lateinit var overviewContainer: LinearLayout
    private lateinit var subpageContainer: LinearLayout
    private lateinit var stage: FrameLayout
    private var drawerCaption: TextView? = null
    private var accountController: AccountOverviewController? = null
    private var ink = 0
    private var muted = 0
    private var bg = 0
    private var surface = 0
    private var surfaceContainer = 0
    private var surfaceHigh = 0
    private var accent = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0
    private var subpageOnly = false
    private var managementScreen = false
    private var accountChartPage = false
    private var accountManagePage = false
    private var detailFromManagement = false
    private var assetsByGroup = false
    private var liabilitiesByGroup = false
    private var assetsPercent = false
    private var liabilitiesPercent = false
    private var hasShownInitialPage = false
    private var pausedSinceCreate = false
    private var detailAccountId: String? = null
    private var detailSearch = ""
    private var accountDrawer: DrawerLayout? = null
    private var accountNav: AppBottomNavigation? = null

    private fun dp(n: Int): Int = (n * resources.displayMetrics.density).roundToInt()

    private fun text(s: String, size: Int, color: Int): TextView =
        TextView(this).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color)
        }

    private fun col(): LinearLayout =
        LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun isNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applyPalette(@Suppress("UNUSED_PARAMETER") managementPalette: Boolean) {
        val dark = isNight()
        bg = if (dark) 0xff101418.toInt() else 0xfff8f9ff.toInt()
        surface = if (dark) 0xff191c20.toInt() else 0xfff2f3f9.toInt()
        surfaceContainer = if (dark) 0xff1d2024.toInt() else 0xffeceef4.toInt()
        surfaceHigh = if (dark) 0xff272a2f.toInt() else 0xffe6e8ee.toInt()
        ink = if (dark) 0xffe1e2e8.toInt() else 0xff191c20.toInt()
        muted = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        accent = if (dark) 0xffa0cafd.toInt() else 0xff35618e.toInt()
        primaryContainer = if (dark) 0xff184974.toInt() else 0xffd1e4ff.toInt()
        onPrimaryContainer = if (dark) 0xffd1e4ff.toInt() else 0xff184974.toInt()
        amountGreen = if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
        amountRed = if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if (dark) {
            0
        } else {
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    override fun onCreate(state: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(state)
        val restoredHideAmounts = state != null && state.getBoolean("hideAmounts", false)
        val restoredCollapsed = state?.getStringArrayList("collapsedGroups")
        if (state != null) {
            subpageOnly = state.getBoolean("subpageOnly", false)
            assetsByGroup = state.getBoolean("assetsByGroup", false)
            liabilitiesByGroup = state.getBoolean("liabilitiesByGroup", false)
            assetsPercent = state.getBoolean("assetsPercent", false)
            liabilitiesPercent = state.getBoolean("liabilitiesPercent", false)
        } else if (intent != null) {
            subpageOnly = intent.getBooleanExtra(EXTRA_SUBPAGE_ONLY, false)
        }
        initShell(restoredHideAmounts, restoredCollapsed)
        routeIntent(intent, state)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent != null && intent.hasExtra(EXTRA_SUBPAGE_ONLY)) {
            subpageOnly = intent.getBooleanExtra(EXTRA_SUBPAGE_ONLY, false)
        }
        routeIntent(intent, null)
    }

    private fun routeIntent(intent: Intent?, state: Bundle?) {
        if (state != null) {
            detailFromManagement = state.getBoolean("detailFromManagement", false)
            detailSearch = state.getString("detailSearch", "") ?: ""
            val detail = state.getString("detailAccountId")
            when {
                detail != null -> showAccountDetail(detail)
                state.getBoolean("accountChartPage", false) -> showAccountChart()
                state.getBoolean("managementScreen", false) -> showManagement()
                state.getBoolean("accountManagePage", false) -> accountManage()
                else -> show()
            }
            return
        }
        val subpage = intent?.getStringExtra(EXTRA_SUBPAGE)
        when {
            SUBPAGE_DETAIL == subpage -> {
                val accId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
                if (accId != null) showAccountDetail(accId) else show()
            }
            SUBPAGE_MANAGE == subpage -> accountManage()
            SUBPAGE_CHART == subpage -> showAccountChart()
            SUBPAGE_MANAGEMENT == subpage || (intent != null && intent.getBooleanExtra("open_management", false)) -> showManagement()
            else -> show()
        }
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putBoolean("subpageOnly", subpageOnly)
        state.putBoolean("hideAmounts", accountController?.isHideAmounts == true)
        state.putBoolean("assetsByGroup", assetsByGroup)
        state.putBoolean("liabilitiesByGroup", liabilitiesByGroup)
        state.putBoolean("assetsPercent", assetsPercent)
        state.putBoolean("liabilitiesPercent", liabilitiesPercent)
        state.putBoolean("accountChartPage", accountChartPage)
        state.putBoolean("accountManagePage", accountManagePage)
        state.putBoolean("detailFromManagement", detailFromManagement)
        state.putBoolean("managementScreen", managementScreen)
        state.putString("detailAccountId", detailAccountId)
        state.putString("detailSearch", detailSearch)
        state.putStringArrayList(
            "collapsedGroups",
            accountController?.collapsedGroupsList() ?: ArrayList()
        )
        super.onSaveInstanceState(state)
    }

    private fun initShell(hideAmounts: Boolean, collapsedGroups: ArrayList<String>?) {
        applyPalette(false)
        val dark = isNight()

        val drawer = DrawerLayout(this)
        accountDrawer = drawer
        drawer.setBackgroundColor(bg)
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                refreshDrawerBillCount()
            }
        })

        stage = FrameLayout(this)
        drawer.addView(stage, DrawerLayout.LayoutParams(-1, -1))

        overviewContainer = col()
        overviewContainer.setBackgroundColor(bg)
        val navigationInset = View(this)
        navigationInset.setBackgroundColor(if (dark) 0xff1d2024.toInt() else 0xffeceef4.toInt())
        SystemBars.applyWithBottomNavigation(overviewContainer, navigationInset)

        val controller = AccountOverviewController(this, object : AccountOverviewController.Host {
            override fun onOpenDrawer() {
                accountDrawer?.openDrawer(GravityCompat.START)
            }

            override fun onOpenAccountDetail(accountId: String) {
                detailFromManagement = false
                showAccountDetail(accountId)
            }

            override fun onOpenAccountManage() {
                accountManage()
            }

            override fun onOpenAccountChart() {
                showAccountChart()
            }

            override fun onOpenBudgetManagement() {
                showManagement()
            }

            override fun onAccountsMutated() {
                LedgerWidgets.refreshAllAsync(this@AssetsActivity)
            }
        })
        accountController = controller
        controller.setHideAmounts(hideAmounts)
        controller.restoreCollapsedGroups(collapsedGroups)
        overviewContainer.addView(controller.view(), LinearLayout.LayoutParams(-1, 0, 1f))
        overviewContainer.addView(accountNavigation(dark), LinearLayout.LayoutParams(-1, dp(56)))
        overviewContainer.addView(navigationInset, LinearLayout.LayoutParams(-1, 0))
        stage.addView(overviewContainer, FrameLayout.LayoutParams(-1, -1))

        subpageContainer = col()
        subpageContainer.setBackgroundColor(bg)
        subpageContainer.visibility = View.GONE
        SystemBars.apply(subpageContainer)
        stage.addView(subpageContainer, FrameLayout.LayoutParams(-1, -1))

        val side = accountDrawerContent()
        SystemBars.apply(side)
        drawer.addView(side, DrawerLayout.LayoutParams(dp(308), -1, Gravity.START))
        setContentView(drawer)
    }

    private fun refreshDrawerBillCount() {
        val caption = drawerCaption ?: return
        var count = 0L
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery("SELECT count(*) FROM bills", null).use { c ->
                if (c.moveToFirst()) count = c.getLong(0)
            }
        } finally {
            db.close()
        }
        caption.text = "已记录 $count 笔账单"
    }

    private fun prepareSubpage(managementPalette: Boolean) {
        applyPalette(managementPalette)
        overviewContainer.visibility = View.GONE
        subpageContainer.visibility = View.VISIBLE
        subpageContainer.setBackgroundColor(bg)
        subpageContainer.removeAllViews()
        accountDrawer?.let {
            it.closeDrawers()
            it.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        }
    }

    private fun returnFromRootSubpage() {
        if (subpageOnly) {
            finish()
            return
        }
        showOverview(true)
    }

    /** Account list is derived from existing manually reconciled balances. */
    private fun show() {
        showOverview(false)
    }

    private fun showOverview(animate: Boolean) {
        val wasSubpage = managementScreen || accountChartPage || accountManagePage || detailAccountId != null
        managementScreen = false
        accountChartPage = false
        accountManagePage = false
        detailAccountId = null
        detailSearch = ""
        applyPalette(false)
        overviewContainer.setBackgroundColor(bg)
        overviewContainer.visibility = View.VISIBLE
        subpageContainer.visibility = View.GONE
        subpageContainer.removeAllViews()
        content = null
        accountDrawer?.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
        accountController?.refresh()
        accountNav?.selectSilently(AppBottomNavigation.ACCOUNT)
        val dir = if (hasShownInitialPage && animate && wasSubpage) -1 else 0
        hasShownInitialPage = true
        UiTransitions.playSlideTransition(overviewContainer, dir)
    }

    private fun accountDrawerItem(icon: Int, title: String, action: () -> Unit): View {
        val entry = LinearLayout(this)
        entry.gravity = Gravity.CENTER_VERTICAL
        entry.setPadding(dp(16), 0, dp(16), 0)
        entry.minimumHeight = dp(56)
        val image = ImageView(this)
        image.setImageResource(icon)
        image.setColorFilter(ink)
        entry.addView(image, LinearLayout.LayoutParams(dp(24), dp(24)))
        val label = text(title, 14, ink)
        val lp = LinearLayout.LayoutParams(0, -2, 1f)
        lp.leftMargin = dp(12)
        entry.addView(label, lp)
        entry.setOnClickListener {
            accountDrawer?.closeDrawer(GravityCompat.START)
            action()
        }
        return entry
    }

    private fun accountDrawerContent(): View {
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.setBackgroundColor(surface)
        val panel = col()
        panel.setPadding(0, 0, 0, dp(24))
        val dark = isNight()
        val caption = text("本地账本", 13, muted)
        drawerCaption = caption
        panel.addView(DrawerBrandHelper.createHeader(this, ink, muted, dark, caption))
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_auto, "自动记账") { SettingsActivity.start(this, SettingsActivity.PAGE_AUTO) })
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_cycle, "周期记账") { startActivity(Intent(this, RecurringActivity::class.java)) })
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_ysyf, "应收应付") { PreActivity.start(this) })
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_setting, "设置") { SettingsActivity.start(this, SettingsActivity.PAGE_HOME) })
        val data = text("数据", 12, muted)
        data.setPadding(dp(24), dp(16), dp(16), dp(4))
        panel.addView(data)
        panel.addView(accountDrawerItem(R.drawable.reference_ic_local_export, "备份与导入导出") { BackupExportActivity.start(this, BackupExportActivity.TAB_BACKUP) })
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_delete, "回收站") { BillRecycleBin.show(this) })
        val tools = text("账单工具", 12, muted)
        tools.setPadding(dp(24), dp(16), dp(16), dp(4))
        panel.addView(tools)
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_bx, "退款记录") { Refunds.list(this) { show() } })
        panel.addView(accountDrawerItem(R.drawable.setting_ref_ic_pencil_outline, "批量编辑") { BatchBills.show(this) { show() } })
        val assetTools = text("资产与账户", 12, muted)
        assetTools.setPadding(dp(24), dp(16), dp(16), dp(4))
        panel.addView(assetTools)
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_ysyf, "资产趋势与分布") { AccountChartActivity.start(this) })
        panel.addView(accountDrawerItem(R.drawable.account_ref_sort, "账户与分组排序") { AccountSortActivity.start(this) })
        panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_bx, "借贷往来管理") { LoansActivity.start(this) })
        panel.addView(accountDrawerItem(R.drawable.account_ref_cash, "多币种与汇率") { CurrenciesActivity.start(this) })
        scroll.addView(panel)
        return scroll
    }

    private fun accountNavigation(dark: Boolean): View {
        val bar = AppBottomNavigation(this, dark, AppBottomNavigation.ACCOUNT)
        accountNav = bar
        bar.setDestinationListener { destination ->
            if (destination == AppBottomNavigation.ACCOUNT) return@setDestinationListener
            bar.afterSelection {
                if (isFinishing || isDestroyed) return@afterSelection
                val intent = Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                intent.putExtra("navigation_target", destination)
                startActivity(intent)
                finish()
                UiTransitions.applyFadeTransition(this)
            }
        }
        return bar
    }

    private fun accountShape(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun segmentedShape(color: Int, mode: Int): GradientDrawable {
        val top = dp(if (mode == 0 || mode == 3) 16 else 4).toFloat()
        val bottom = dp(if (mode == 2 || mode == 3) 16 else 4).toFloat()
        return GradientDrawable().apply {
            setColor(color)
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        }
    }

    private fun emptyLottieView(
        titleText: String,
        subText: String?,
        animDp: Int,
        actionText: String?,
        action: (() -> Unit)?
    ): View {
        val box = col()
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(24), dp(36), dp(24), dp(36))
        val anim = LottieAnimationView(this)
        anim.setAnimation("reference_puzzle.json")
        anim.repeatCount = LottieDrawable.INFINITE
        anim.playAnimation()
        box.addView(anim, LinearLayout.LayoutParams(dp(animDp), dp(animDp)))
        val title = text(titleText, 16, ink)
        title.setTypeface(null, Typeface.BOLD)
        title.gravity = Gravity.CENTER
        title.setPadding(0, dp(8), 0, 0)
        box.addView(title)
        if (!subText.isNullOrEmpty()) {
            val sub = text(subText, 13, muted)
            sub.gravity = Gravity.CENTER
            sub.setPadding(0, dp(4), 0, 0)
            box.addView(sub)
        }
        if (actionText != null && action != null) {
            val pill = text(actionText, 13, onPrimaryContainer)
            pill.setTypeface(null, Typeface.BOLD)
            pill.gravity = Gravity.CENTER
            pill.background = accountShape(primaryContainer, 16)
            pill.setPadding(dp(16), 0, dp(16), 0)
            pill.setOnClickListener { action() }
            val lp = LinearLayout.LayoutParams(-2, dp(32))
            lp.topMargin = dp(16)
            box.addView(pill, lp)
        }
        return box
    }

    private fun displayMoney(n: BigDecimal): String =
        if (accountController?.isHideAmounts == true) "••••" else money(n)

    private fun iconButton(resource: Int, description: String, click: () -> Unit): View {
        val view = ImageView(this)
        view.setImageResource(resource)
        view.setColorFilter(muted)
        view.setPadding(dp(14), dp(14), dp(14), dp(14))
        view.contentDescription = description
        view.setOnClickListener { click() }
        return view
    }

    private fun openAccountDialog(item: Array<String>?) {
        AccountOverviewController.showAccountDialog(this, item) {
            LedgerWidgets.refreshAllAsync(this)
            val detail = detailAccountId
            when {
                detail != null -> showAccountDetail(detail)
                accountManagePage -> accountManage()
                else -> show()
            }
        }
    }

    private fun accountManage() {
        val dir = if (!hasShownInitialPage) 0 else if (detailAccountId != null) -1 else if (accountManagePage) 0 else 1
        accountManagePage = true
        managementScreen = false
        accountChartPage = false
        detailAccountId = null
        detailSearch = ""
        prepareSubpage(false)
        val toolbar = LinearLayout(this)
        toolbar.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(iconButton(R.drawable.account_ref_back, "返回账户") { returnFromRootSubpage() }, LinearLayout.LayoutParams(dp(56), dp(56)))
        val title = text("账户管理", 18, ink)
        title.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(title, LinearLayout.LayoutParams(0, dp(56), 1f))
        toolbar.addView(iconButton(R.drawable.account_ref_sort, "账户与分组排序") { AccountSortActivity.start(this) }, LinearLayout.LayoutParams(dp(48), dp(56)))
        toolbar.addView(iconButton(R.drawable.account_ref_add, "新增账户") { openAccountDialog(null) }, LinearLayout.LayoutParams(dp(48), dp(56)))
        subpageContainer.addView(toolbar)
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        subpageContainer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val colView = col()
        content = colView
        colView.setPadding(dp(16), dp(8), dp(16), dp(24))
        scroll.addView(colView)
        val items = ArrayList<Array<String>>()
        val ledger = Ledger(this)
        try {
            ledger.readableDatabase.rawQuery(
                "SELECT id,name,account_group,bank,icon,balance FROM asset_accounts ORDER BY sort_order,rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    items.add(Array(6) { j -> c.getString(j) ?: "" })
                }
            }
        } finally {
            ledger.close()
        }
        if (items.isEmpty()) {
            colView.addView(emptyLottieView("暂无账户", "点击右上角新增账户", 180, "新增账户") { openAccountDialog(null) })
        } else {
            for (idx in items.indices) {
                val item = items[idx]
                val mode = if (items.size == 1) 3 else if (idx == 0) 0 else if (idx == items.size - 1) 2 else 1
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.minimumHeight = dp(60)
                row.setPadding(dp(16), dp(8), dp(16), dp(8))
                row.background = segmentedShape(surface, mode)
                val resource = AccountOverviewController.accountIconResource(item[4])
                if (item[4].isEmpty() || resource != 0) {
                    val image = ImageView(this)
                    image.setImageResource(if (resource == 0) R.drawable.account_ref_cash else resource)
                    row.addView(image, LinearLayout.LayoutParams(dp(24), dp(24)))
                } else {
                    val icon = text(item[4], 14, accent)
                    icon.gravity = Gravity.CENTER
                    row.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
                }
                val labels = col()
                val lp = LinearLayout.LayoutParams(0, -2, 1f)
                lp.leftMargin = dp(12)
                row.addView(labels, lp)
                val nameView = text(item[1], 14, ink)
                nameView.setTypeface(null, Typeface.BOLD)
                labels.addView(nameView)
                val sub = text(item[2] + if (item[3].isEmpty()) "" else " · ${item[3]}", 12, muted)
                sub.setPadding(0, dp(4), 0, 0)
                labels.addView(sub)
                val more = ImageView(this)
                more.setImageResource(R.drawable.account_ref_sort)
                more.setColorFilter(muted)
                more.setPadding(dp(8), dp(8), dp(8), dp(8))
                more.contentDescription = "管理或长按排序 ${item[1]}"
                more.setOnClickListener { accountActions(item) }
                row.addView(more, LinearLayout.LayoutParams(dp(40), dp(40)))
                val startDrag = View.OnLongClickListener {
                    row.startDragAndDrop(
                        ClipData.newPlainText("account", item[0]),
                        View.DragShadowBuilder(row),
                        item[0],
                        0
                    )
                }
                row.setOnLongClickListener(startDrag)
                more.setOnLongClickListener(startDrag)
                row.setOnDragListener { view, event ->
                    val localState = event.localState as? String ?: return@setOnDragListener false
                    when (event.action) {
                        DragEvent.ACTION_DRAG_STARTED -> true
                        DragEvent.ACTION_DROP -> {
                            moveAccountTo(localState, item[0], event.y > view.height / 2f)
                            true
                        }
                        else -> true
                    }
                }
                row.setOnClickListener {
                    detailFromManagement = true
                    showAccountDetail(item[0])
                }
                colView.addView(row)
                if (idx < items.size - 1) gap(2)
            }
        }
        hasShownInitialPage = true
        UiTransitions.playSlideTransition(subpageContainer, dir)
    }

    private fun leaveAccountDetail() {
        if (detailFromManagement) {
            detailFromManagement = false
            accountManage()
        } else {
            returnFromRootSubpage()
        }
    }

    private fun showManagement() {
        val dir = if (!hasShownInitialPage) 0 else if (managementScreen) 0 else 1
        managementScreen = true
        accountChartPage = false
        accountManagePage = false
        detailAccountId = null
        detailSearch = ""
        prepareSubpage(true)
        val toolbar = LinearLayout(this)
        toolbar.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(iconButton(R.drawable.account_ref_back, "返回账户") { returnFromRootSubpage() }, LinearLayout.LayoutParams(dp(56), dp(56)))
        val title = text("预算与周期", 18, ink)
        title.setTypeface(null, Typeface.BOLD)
        title.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(title, LinearLayout.LayoutParams(0, dp(56), 1f))
        subpageContainer.addView(toolbar)
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        subpageContainer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val colView = col()
        content = colView
        colView.setPadding(dp(16), dp(8), dp(16), dp(32))
        scroll.addView(colView)
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            AccountOverviewController.initTables(db)
            line("预算与目标", "创建") { startActivity(Intent(this, BudgetsActivity::class.java).putExtra("create", true)) }
            val month = SimpleDateFormat("yyyy-MM", Locale.CHINA).format(Calendar.getInstance().time)
            var budget: BigDecimal? = null
            db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", arrayOf(month)).use { c ->
                if (c.moveToFirst()) budget = BigDecimal(c.getString(0))
            }
            var primarySummary = "尚未设置本月预算与目标，点击管理或创建"
            try {
                val defs = BudgetStore.list(db, month)
                val scopedCount = defs.size
                if (defs.isNotEmpty()) {
                    val first = defs[0]
                    primarySummary = "$scopedCount 项预算与目标 · 「${first.name}」${if (first.overspent()) "超支 ¥" else "剩余 ¥"}${money(first.remaining().abs())}"
                }
            } catch (_: Exception) {
            }
            val budgetCards = ArrayList<Array<String>>()
            val budgetClicks = ArrayList<() -> Unit>()
            budgetCards.add(arrayOf("预算与目标（$month）", primarySummary))
            budgetClicks.add { startActivity(Intent(this, BudgetsActivity::class.java).putExtra("month", month)) }
            val curBudget = budget
            if (curBudget != null) {
                budgetCards.add(arrayOf("$month  旧版月度预算 ¥${money(curBudget)}", "可在「预算与目标」顶部一键迁移为新版预算，或点击调整"))
                budgetClicks.add { budgetDialog() }
            }
            db.rawQuery("SELECT month,amount FROM monthly_budgets WHERE month<>? ORDER BY month", arrayOf(month)).use { c ->
                while (c.moveToNext()) {
                    val m = c.getString(0)
                    budgetCards.add(arrayOf("$m  旧版预算 ¥${money(BigDecimal(c.getString(1)))}", "其他月份的旧版月度预算 · 点击管理"))
                    budgetClicks.add { startActivity(Intent(this, BudgetsActivity::class.java).putExtra("month", m)) }
                }
            }
            for (i in budgetCards.indices) {
                val mode = if (budgetCards.size == 1) 3 else if (i == 0) 0 else if (i == budgetCards.size - 1) 2 else 1
                boxSegmented(budgetCards[i][0], budgetCards[i][1], mode, budgetClicks[i])
                if (i < budgetCards.size - 1) gap(2)
            }
            gap(16)
            boxSegmented("分期管理", "逐期确认生成账单", 0) { startActivity(Intent(this, InstallmentsActivity::class.java)) }
            gap(2)
            boxSegmented("周期记账", "日、周、月、季、年任务与自动执行", 2) { startActivity(Intent(this, RecurringActivity::class.java)) }
        } finally {
            ledger.close()
        }
        hasShownInitialPage = true
        UiTransitions.playSlideTransition(subpageContainer, dir)
    }

    private fun refreshVisiblePage() {
        val detail = detailAccountId
        when {
            detail != null -> showAccountDetail(detail)
            accountChartPage -> showAccountChart()
            managementScreen -> showManagement()
            accountManagePage -> accountManage()
            !subpageOnly -> show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate) {
            pausedSinceCreate = false
            refreshVisiblePage()
        }
        if (!subpageOnly && !managementScreen && !accountChartPage && !accountManagePage && detailAccountId == null) {
            accountNav?.selectSilently(AppBottomNavigation.ACCOUNT)
        }
    }

    override fun onPause() {
        pausedSinceCreate = true
        accountNav?.cancelPending()
        super.onPause()
    }

    override fun onBackPressed() {
        if (accountChartPage) {
            returnFromRootSubpage()
            return
        }
        if (detailAccountId != null) {
            leaveAccountDetail()
            return
        }
        if (accountManagePage) {
            returnFromRootSubpage()
            return
        }
        val drawer = accountDrawer
        if (!managementScreen && drawer != null && drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.closeDrawer(GravityCompat.START)
            return
        }
        if (managementScreen) {
            returnFromRootSubpage()
            return
        }
        super.onBackPressed()
    }

    private fun money(n: BigDecimal): String = n.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun gap(h: Int) {
        content?.addView(View(this), LinearLayout.LayoutParams(1, dp(h)))
    }

    private fun line(title: String, action: String, click: () -> Unit) {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(4), dp(8), dp(4), dp(8))
        val t = text(title, 15, accent)
        t.setTypeface(null, Typeface.BOLD)
        row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        val a = text(action, 13, onPrimaryContainer)
        a.setTypeface(null, Typeface.BOLD)
        a.gravity = Gravity.CENTER
        a.background = accountShape(primaryContainer, 16)
        a.setPadding(dp(14), 0, dp(14), 0)
        a.setOnClickListener { click() }
        row.addView(a, LinearLayout.LayoutParams(-2, dp(32)))
        content?.addView(row)
    }

    private fun boxSegmented(title: String, detail: String, mode: Int, click: (() -> Unit)?) {
        val card = col()
        card.setPadding(dp(16), dp(14), dp(16), dp(14))
        card.background = segmentedShape(surface, mode)
        val t = text(title, 15, ink)
        t.setTypeface(null, Typeface.BOLD)
        card.addView(t)
        val sub = text(detail, 12, muted)
        sub.setPadding(0, dp(6), 0, 0)
        card.addView(sub)
        if (click != null) card.setOnClickListener { click() }
        content?.addView(card, LinearLayout.LayoutParams(-1, -2))
    }

    private fun field(form: LinearLayout, hint: String, value: String, number: Boolean): EditText {
        val e = EditText(this)
        e.setSingleLine(true)
        e.hint = hint
        e.setText(value)
        if (number) {
            e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        form.addView(e)
        return e
    }

    private fun loadAccount(id: String): Array<String>? {
        val ledger = Ledger(this)
        try {
            ledger.readableDatabase.rawQuery(
                "SELECT id,name,account_group,bank,icon,balance FROM asset_accounts WHERE id=?",
                arrayOf(id)
            ).use { c ->
                if (!c.moveToFirst()) return null
                return Array(6) { i -> c.getString(i) ?: "" }
            }
        } finally {
            ledger.close()
        }
    }

    private fun showAccountDetail(id: String) {
        val item = loadAccount(id)
        if (item == null) {
            Toast.makeText(this, "账户不存在", Toast.LENGTH_SHORT).show()
            returnFromRootSubpage()
            return
        }
        val dir = if (!hasShownInitialPage) 0 else if (id == detailAccountId) 0 else 1
        if (detailAccountId != null && detailAccountId != id) detailSearch = ""
        detailAccountId = id
        managementScreen = false
        accountChartPage = false
        accountManagePage = false
        prepareSubpage(false)
        val toolbar = LinearLayout(this)
        toolbar.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(iconButton(R.drawable.account_ref_back, "返回") { leaveAccountDetail() }, LinearLayout.LayoutParams(dp(56), dp(56)))
        val title = text(item[1], 18, ink)
        title.setTypeface(null, Typeface.BOLD)
        title.isSingleLine = true
        title.ellipsize = TextUtils.TruncateAt.END
        title.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(title, LinearLayout.LayoutParams(0, dp(56), 1f))
        toolbar.addView(iconButton(R.drawable.reference_ic_action_search, "搜索账户明细") { searchAccountDetails(id) }, LinearLayout.LayoutParams(dp(48), dp(56)))
        toolbar.addView(iconButton(R.drawable.account_ref_more, "账户选项") { accountDetailMenu(id) }, LinearLayout.LayoutParams(dp(48), dp(56)))
        subpageContainer.addView(toolbar)
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        subpageContainer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val colView = col()
        content = colView
        colView.setPadding(dp(16), dp(8), dp(16), dp(24))
        scroll.addView(colView)

        val total = col()
        total.setPadding(dp(18), dp(16), dp(18), dp(16))
        total.minimumHeight = dp(128)
        total.background = accountShape(primaryContainer, 24)
        val balanceLabel = text("已入账余额", 12, onPrimaryContainer)
        balanceLabel.alpha = 0.85f
        total.addView(balanceLabel)
        val amount = text(displayMoney(BigDecimal(item[5])), 26, onPrimaryContainer)
        amount.setTypeface(null, Typeface.BOLD)
        val amountParams = LinearLayout.LayoutParams(-1, 0, 1f)
        amountParams.topMargin = dp(8)
        total.addView(amount, amountParams)
        val balanceHelp = text("已关联账单会更新余额", 12, onPrimaryContainer)
        balanceHelp.alpha = 0.85f
        total.addView(balanceHelp)
        val accountMonth = text("", 12, onPrimaryContainer)
        accountMonth.alpha = 0.9f
        accountMonth.setPadding(0, dp(4), 0, 0)
        total.addView(accountMonth)
        total.setOnClickListener { reconcileAccount(id) }
        colView.addView(total)
        gap(12)

        val reservedLedger = Ledger(this)
        try {
            val reserved = AccountBalances.reserved(reservedLedger.writableDatabase, id)
            if (reserved.signum() > 0) {
                colView.addView(accountDetailRow("未入账分期占额 ¥${money(reserved)}", "账户总览已计入此占额；核对余额时仍核对已入账余额。", 3, null))
                gap(12)
            }
        } finally {
            reservedLedger.close()
        }

        var creditAccount = "信用账户" == item[2] || "信用卡" == item[2]
        val attrLines = ArrayList<String>()
        val profileLedger = Ledger(this)
        try {
            val db = profileLedger.writableDatabase
            val profile = AccountProfiles.read(db, id)
            if (profile.has("account_type")) {
                creditAccount = "credit" == profile.optString("account_type")
            } else if (AccountCreditSettings.read(db, id).length() > 0) {
                creditAccount = true
            }
            val expiry = AccountExpiry.descriptions(db)[id]
            if (expiry != null) attrLines.add(expiry)
            val currency = profile.optString("currency", "")
            attrLines.add(if (currency == "CNY") "币种  人民币（CNY）" else "币种  未设置")
            val cardNum = profile.optString("card_number", "")
            if (cardNum.isNotEmpty()) attrLines.add("卡号  $cardNum")
            if (!profile.optBoolean("include_in_net", true)) attrLines.add("状态  不计入净资产")
            if (profile.optBoolean("hidden", false)) attrLines.add("状态  已隐藏账户")
            val remark = profile.optString("remark", "")
            if (remark.isNotEmpty()) attrLines.add("备注  $remark")
        } catch (_: Exception) {
            Toast.makeText(this, "账户资料读取失败", Toast.LENGTH_SHORT).show()
        } finally {
            profileLedger.close()
        }

        val info = col()
        info.setPadding(dp(16), dp(12), dp(16), dp(12))
        info.background = segmentedShape(surface, if (attrLines.isEmpty()) 3 else 0)
        val group = text("分组  ${item[2]}", 14, ink)
        group.setTypeface(null, Typeface.BOLD)
        info.addView(group)
        if (item[3].isNotEmpty()) {
            val bank = text("银行或机构  ${item[3]}", 12, muted)
            bank.setPadding(0, dp(4), 0, 0)
            info.addView(bank)
        }
        colView.addView(info)
        if (attrLines.isNotEmpty()) {
            gap(2)
            val attrCard = col()
            attrCard.setPadding(dp(16), dp(12), dp(16), dp(12))
            attrCard.background = segmentedShape(surface, 2)
            for (i in attrLines.indices) {
                val tv = text(attrLines[i], 12, muted)
                if (i > 0) tv.setPadding(0, dp(4), 0, 0)
                attrCard.addView(tv)
            }
            colView.addView(attrCard)
        }
        gap(12)

        if (creditAccount) {
            val creditLedger = Ledger(this)
            try {
                val data = AccountCreditSettings.read(creditLedger.writableDatabase, id)
                val detail = StringBuilder()
                if (data.optString("credit_limit", "").isNotEmpty()) {
                    detail.append("额度 ¥").append(data.optString("credit_limit"))
                }
                if (data.optInt("billing_day", 0) > 0) {
                    if (detail.isNotEmpty()) detail.append(" · ")
                    detail.append("账单日 ").append(data.optInt("billing_day")).append(" 日")
                }
                if (data.optInt("repay_value", 0) > 0) {
                    if (detail.isNotEmpty()) detail.append(" · ")
                    if ("offset" == data.optString("repay_mode")) {
                        detail.append("账单日后 ").append(data.optInt("repay_value")).append(" 天还款")
                    } else {
                        detail.append("还款日 ").append(data.optInt("repay_value")).append(" 日")
                    }
                }
                if (data.optString("expiry_month", "").isNotEmpty()) {
                    if (detail.isNotEmpty()) detail.append(" · ")
                    detail.append("到期 ").append(data.optString("expiry_month"))
                }
                if (detail.isNotEmpty()) {
                    val creditInfo = text(detail.toString(), 12, muted)
                    creditInfo.setPadding(dp(4), 0, dp(4), dp(4))
                    colView.addView(creditInfo)
                }
            } catch (_: Exception) {
                Toast.makeText(this, "信用账户资料读取失败", Toast.LENGTH_SHORT).show()
            } finally {
                creditLedger.close()
            }
            val creditNote = text("账内应还需先核对信用期初和账期规则；未核对的金额不代替银行账单。", 12, muted)
            creditNote.setPadding(dp(4), 0, dp(4), dp(8))
            colView.addView(creditNote)
            val openingSummary = run {
                val l = Ledger(this)
                try {
                    CreditOpening.summary(l.writableDatabase, id)
                } catch (_: Exception) {
                    "期初记录读取失败"
                } finally {
                    l.close()
                }
            }
            colView.addView(accountDetailRow("信用期初构成", openingSummary, 0) {
                CreditOpening.configure(this, id) { showAccountDetail(id) }
            })
            gap(2)
            val policySummary = run {
                val l = Ledger(this)
                try {
                    CreditPolicy.summary(l.writableDatabase, id)
                } catch (_: Exception) {
                    "规则读取失败"
                } finally {
                    l.close()
                }
            }
            colView.addView(accountDetailRow("信用账期规则", policySummary, 1) {
                CreditPolicy.configure(this, id) { showAccountDetail(id) }
            })
            gap(2)
            colView.addView(accountDetailRow("信用账期与还款", "查看账内出账、应还分配与溢缴款", 2) {
                startActivity(Intent(this, CreditStatementsActivity::class.java).putExtra("account_id", id))
            })
            gap(12)
        }

        val detailTitle = text("账户明细", 15, accent)
        detailTitle.setTypeface(null, Typeface.BOLD)
        detailTitle.setPadding(dp(4), dp(8), dp(4), dp(8))
        colView.addView(detailTitle)

        var monthIncome = BigDecimal.ZERO
        var monthExpense = BigDecimal.ZERO
        var hasRefund = false
        val monthStart = Calendar.getInstance()
        monthStart.set(Calendar.DAY_OF_MONTH, 1)
        monthStart.set(Calendar.HOUR_OF_DAY, 0)
        monthStart.set(Calendar.MINUTE, 0)
        monthStart.set(Calendar.SECOND, 0)
        monthStart.set(Calendar.MILLISECOND, 0)
        val monthEnd = monthStart.clone() as Calendar
        monthEnd.add(Calendar.MONTH, 1)

        val matchingBills = ArrayList<JSONObject>()
        val billTexts = ArrayList<Array<String>>()
        val billPositives = ArrayList<Boolean>()
        val billLedger = Ledger(this)
        try {
            val rdb = billLedger.readableDatabase
            val categoryMap = CategoryStore.byId(rdb)
            rdb.rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC,id", null).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        val transfer = "transfer" == bill.optString("transactionType")
                        val from = transfer && id == bill.optString("fromAccountId", "")
                        val to = transfer && id == bill.optString("toAccountId", "")
                        if (if (transfer) !from && !to else id != bill.optString("accountId", "")) continue
                        if (bill.optString("refundOf", "").isNotEmpty()) hasRefund = true
                        val billTime = bill.optLong("transactionTime")
                        if (billTime >= monthStart.timeInMillis && billTime < monthEnd.timeInMillis) {
                            monthIncome = monthIncome.add(BillAccounting.income(bill))
                            monthExpense = monthExpense.add(BillAccounting.expense(bill))
                        }
                        if (detailSearch.isNotEmpty() &&
                            !bill.toString().lowercase(Locale.ROOT).contains(detailSearch.lowercase(Locale.ROOT)) &&
                            !TransferDetails.matchesAccountNames(this, bill, detailSearch)
                        ) {
                            continue
                        }
                        var who = if (transfer) {
                            if ("credit_repayment" == bill.optString("transferKind")) {
                                if (from) "信用还款 · 转出" else "信用还款 · 转入"
                            } else {
                                if (from) "账户互转 · 转出" else "账户互转 · 转入"
                            }
                        } else {
                            bill.optString("merchant_name", "")
                        }
                        if (who.isEmpty()) who = CategoryStore.displayName(categoryMap, bill.optString("category", "other"))
                        val direction = bill.optString("transactionType")
                        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(bill.optLong("transactionTime")))
                        val positive = if (transfer) !from else "income" == direction
                        val labelTitle = (if (BillAccounting.refund(bill)) "退款 · " else "") + who
                        val amountStr = (if (positive) "+" else "−") + "¥" + bill.optString("amount")
                        matchingBills.add(bill)
                        billTexts.add(arrayOf(labelTitle, time, amountStr))
                        billPositives.add(positive)
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            billLedger.close()
        }
        accountMonth.text = "本月收入 ¥${money(monthIncome)}  支出 ¥${money(monthExpense)}（仅已关联账单）" +
            if (hasRefund) "\n${BillAccounting.POLICY_NOTE}" else ""
        if (matchingBills.isEmpty()) {
            colView.addView(
                emptyLottieView(
                    if (detailSearch.isEmpty()) "暂无明确关联的账单" else "没有符合条件的账单",
                    if (detailSearch.isEmpty()) "历史账单不会自动分配到账户" else "可以清除搜索后查看全部明细",
                    160, null, null
                )
            )
        } else {
            for (idx in matchingBills.indices) {
                val bill = matchingBills[idx]
                val bt = billTexts[idx]
                val amtColor = if (billPositives[idx]) amountGreen else amountRed
                val mode = if (matchingBills.size == 1) 3 else if (idx == 0) 0 else if (idx == matchingBills.size - 1) 2 else 1
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.minimumHeight = dp(60)
                row.setPadding(dp(16), dp(12), dp(16), dp(12))
                row.background = segmentedShape(surface, mode)
                val left = col()
                val t = text(bt[0], 14, ink)
                t.setTypeface(null, Typeface.BOLD)
                left.addView(t)
                val sub = text(bt[1], 12, muted)
                sub.setPadding(0, dp(4), 0, 0)
                left.addView(sub)
                row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
                val amt = text(bt[2], 14, amtColor)
                amt.setTypeface(null, Typeface.BOLD)
                row.addView(amt)
                row.setOnClickListener {
                    BillDetailSheet.show(this, bill, { confirmAccountTransferDeletion(bill, id) }, { showAccountDetail(id) })
                }
                colView.addView(row)
                if (idx < matchingBills.size - 1) gap(2)
            }
        }
        hasShownInitialPage = true
        UiTransitions.playSlideTransition(subpageContainer, dir)
    }

    private fun searchAccountDetails(id: String) {
        val query = EditText(this)
        query.setSingleLine(true)
        query.hint = "商户、账户或备注"
        query.setText(detailSearch)
        MaterialAlertDialogBuilder(this)
            .setTitle("搜索账户明细")
            .setView(query)
            .setNegativeButton("取消", null)
            .setNeutralButton("清除") { _, _ ->
                detailSearch = ""
                showAccountDetail(id)
            }
            .setPositiveButton("搜索") { _, _ ->
                detailSearch = query.text.toString().trim()
                showAccountDetail(id)
            }
            .show()
    }

    private fun confirmAccountTransferDeletion(bill: JSONObject, accountId: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("移入账单回收站？")
            .setMessage("移入后可在账单回收站恢复。${AccountPosting.removalMessage(bill)}")
            .setNegativeButton("取消", null)
            .setPositiveButton("移入") { _, _ ->
                try {
                    if (!BillRecycleBin.moveToTrash(this, bill.optString("billId"), bill)) {
                        Toast.makeText(this, "转账不存在或有关联记录，请先核对", Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    showAccountDetail(accountId)
                } catch (e: Exception) {
                    Toast.makeText(this, "操作失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun accountDetailRow(title: String, sub: String, mode: Int = 3, click: (() -> Unit)? = null): View {
        val card = col()
        card.setPadding(dp(16), dp(12), dp(16), dp(12))
        card.background = segmentedShape(surface, mode)
        val t = text(title, 14, ink)
        t.setTypeface(null, Typeface.BOLD)
        card.addView(t)
        val detail = text(sub, 12, muted)
        detail.setPadding(0, dp(4), 0, 0)
        card.addView(detail)
        if (click != null) card.setOnClickListener { click() }
        return card
    }

    private fun accountDetailMenu(id: String) {
        val item = loadAccount(id)
        if (item == null) {
            returnFromRootSubpage()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(item[1])
            .setItems(arrayOf("编辑账户", "核对余额", "核对记录", "余额提醒", "到期提醒", "账户排序", "移入回收站")) { _, index ->
                when (index) {
                    0 -> openAccountDialog(item)
                    1 -> reconcileAccount(id)
                    2 -> AccountReconciliations.show(this, id)
                    3 -> AccountBalanceAlert.configure(this, id) { showAccountDetail(id) }
                    4 -> AccountExpiry.configure(this, id) { showAccountDetail(id) }
                    5 -> accountActions(item)
                    else -> MaterialAlertDialogBuilder(this)
                        .setTitle("移入账户回收站？")
                        .setMessage("账户仍有关联账单时不能移入回收站。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("移入") { _, _ ->
                            try {
                                AccountRecycleBin.moveToTrash(this, id)
                                leaveAccountDetail()
                            } catch (e: Exception) {
                                Toast.makeText(this, "操作失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun reconcileAccount(id: String) {
        val item = loadAccount(id)
        if (item == null) {
            returnFromRootSubpage()
            return
        }
        val target = EditText(this)
        target.setSingleLine(true)
        target.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        target.setText(item[5])
        target.selectAll()
        val form = col()
        form.setPadding(dp(20), 0, dp(20), 0)
        form.addView(text("当前记录余额：¥${money(BigDecimal(item[5]))}", 14, muted))
        form.addView(target)
        form.addView(text("仅已关联的账单会更新余额；历史未关联账单不会自动计入。", 12, muted))
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("核对余额")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("下一步", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val before = BigDecimal(item[5])
                    val after = BigDecimal(target.text.toString().trim())
                    if (after.scale() > 2) throw IllegalArgumentException("余额最多两位小数")
                    val difference = after.subtract(before)
                    MaterialAlertDialogBuilder(this)
                        .setTitle("确认更新余额？")
                        .setMessage("当前 ¥${money(before)}\n核对后 ¥${money(after)}\n差额 ¥${money(difference)}")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认") { _, _ ->
                            try {
                                AccountReconciliations.reconcile(this, id, item[5], after)
                                dialog.dismiss()
                                showAccountDetail(id)
                            } catch (e: Exception) {
                                Toast.makeText(this, "更新失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                } catch (_: Exception) {
                    Toast.makeText(this, "请输入有效余额", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun accountActions(item: Array<String>) {
        MaterialAlertDialogBuilder(this)
            .setTitle(item[1])
            .setItems(arrayOf("编辑账户", "上移", "下移")) { _, which ->
                if (which == 0) openAccountDialog(item) else moveAccount(item[0], if (which == 1) -1 else 1)
            }
            .show()
    }

    private fun moveAccount(id: String, delta: Int) {
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            db.beginTransaction()
            try {
                val ids = ArrayList<String>()
                db.rawQuery("SELECT id FROM asset_accounts ORDER BY sort_order,rowid", null).use { c ->
                    while (c.moveToNext()) ids.add(c.getString(0))
                }
                val from = ids.indexOf(id)
                val to = from + delta
                if (from >= 0 && to >= 0 && to < ids.size) Collections.swap(ids, from, to)
                for (i in ids.indices) {
                    val values = ContentValues()
                    values.put("sort_order", i)
                    db.update("asset_accounts", values, "id=?", arrayOf(ids[i]))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        val detail = detailAccountId
        when {
            detail != null -> showAccountDetail(detail)
            accountManagePage -> accountManage()
            else -> show()
        }
    }

    private fun moveAccountTo(source: String, target: String, after: Boolean) {
        if (source == target) return
        try {
            val ledger = Ledger(this)
            try {
                val db = ledger.writableDatabase
                db.beginTransaction()
                try {
                    val ids = ArrayList<String>()
                    db.rawQuery("SELECT id FROM asset_accounts ORDER BY sort_order,rowid", null).use { c ->
                        while (c.moveToNext()) ids.add(c.getString(0))
                    }
                    if (!ids.remove(source)) throw IllegalStateException("源账户不存在")
                    val position = ids.indexOf(target)
                    if (position < 0) throw IllegalStateException("目标账户不存在")
                    ids.add(position + if (after) 1 else 0, source)
                    for (i in ids.indices) {
                        val value = ContentValues()
                        value.put("sort_order", i)
                        if (db.update("asset_accounts", value, "id=?", arrayOf(ids[i])) != 1) {
                            throw IllegalStateException("账户列表已变化")
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                ledger.close()
            }
            accountManage()
        } catch (e: Exception) {
            Toast.makeText(this, "排序失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAccountChart() {
        val dir = if (!hasShownInitialPage) 0 else if (accountChartPage) 0 else 1
        accountChartPage = true
        detailAccountId = null
        managementScreen = false
        accountManagePage = false
        prepareSubpage(false)
        val toolbar = LinearLayout(this)
        toolbar.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(iconButton(R.drawable.account_ref_back, "返回账户") { returnFromRootSubpage() }, LinearLayout.LayoutParams(dp(56), dp(56)))
        val title = text("资产报表", 18, ink)
        title.setTypeface(null, Typeface.BOLD)
        title.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(title, LinearLayout.LayoutParams(0, dp(56), 1f))
        subpageContainer.addView(toolbar)
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        subpageContainer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val colView = col()
        content = colView
        colView.setPadding(dp(16), dp(8), dp(16), dp(24))
        scroll.addView(colView)
        colView.addView(accountComposition(false))
        gap(12)
        colView.addView(accountComposition(true))
        gap(12)
        val history = col()
        history.setPadding(dp(16), dp(16), dp(16), dp(16))
        history.background = segmentedShape(surface, 3)
        val historyTitle = text("资产趋势与分布", 15, ink)
        historyTitle.setTypeface(null, Typeface.BOLD)
        history.addView(historyTitle)
        val note = text("点击查看完整资产趋势图与分组分布分析 ›", 13, accent)
        note.setPadding(0, dp(8), 0, 0)
        history.addView(note)
        history.setOnClickListener { AccountChartActivity.start(this) }
        colView.addView(history)
        hasShownInitialPage = true
        UiTransitions.playSlideTransition(subpageContainer, dir)
    }

    private fun accountComposition(liabilities: Boolean): View {
        val byGroup = if (liabilities) liabilitiesByGroup else assetsByGroup
        val percentage = if (liabilities) liabilitiesPercent else assetsPercent
        val stats = Statistics(1)
        val labels = LinkedHashMap<String, String>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            AccountOverviewController.initTables(db)
            AccountProfiles.ensure(db)
            val excludedNet = HashSet<String>()
            db.rawQuery("SELECT account_id FROM account_profiles WHERE include_in_net=0", null).use { pc ->
                while (pc.moveToNext()) excludedNet.add(pc.getString(0))
            }
            val reservedMap = AccountBalances.reservedByAccount(db)
            db.rawQuery("SELECT id,name,account_group,balance FROM asset_accounts ORDER BY sort_order,rowid", null).use { c ->
                while (c.moveToNext()) {
                    try {
                        if (excludedNet.contains(c.getString(0))) continue
                        val base = MoneyValues.parse(c.getString(3), true)
                        val reserved = reservedMap[c.getString(0)]
                        val amount = if (reserved == null) base else base.subtract(reserved)
                        if (if (liabilities) amount.signum() >= 0 else amount.signum() <= 0) continue
                        val key = if (byGroup) c.getString(2) else c.getString(0)
                        val label = if (byGroup) c.getString(2) else c.getString(1)
                        stats.add(1, key, amount.abs())
                        labels[key] = label
                    } catch (_: NumberFormatException) {
                    }
                }
            }
        } finally {
            ledger.close()
        }
        val chartColor = if (liabilities) amountRed else amountGreen
        val card = col()
        card.setPadding(dp(16), dp(16), dp(16), dp(16))
        card.background = segmentedShape(surface, 3)
        val heading = text(if (liabilities) "负债构成" else "资产构成", 16, ink)
        heading.setTypeface(null, Typeface.BOLD)
        card.addView(heading)
        val plot = FrameLayout(this)
        val ring = ReportChart(this, stats, chartColor, ink, if (liabilities) "总负债" else "总资产")
        plot.addView(ring, FrameLayout.LayoutParams(-1, -1))
        val toggle = text(if (percentage) "百分比 ⇄" else "金额 ⇄", 12, ink)
        toggle.gravity = Gravity.CENTER
        toggle.background = accountShape(surfaceHigh, 16)
        toggle.setPadding(dp(12), 0, dp(12), 0)
        toggle.setOnClickListener {
            if (liabilities) liabilitiesPercent = !liabilitiesPercent
            else assetsPercent = !assetsPercent
            showAccountChart()
        }
        plot.addView(toggle, FrameLayout.LayoutParams(-2, dp(32), Gravity.CENTER))
        card.addView(plot, LinearLayout.LayoutParams(-1, dp(230)))
        val total = text((if (liabilities) "总负债  ¥" else "总资产  ¥") + money(stats.total), 13, ink)
        total.setTypeface(null, Typeface.BOLD)
        total.gravity = Gravity.CENTER
        total.setPadding(0, dp(8), 0, dp(8))
        card.addView(total)
        val options = LinearLayout(this)
        options.gravity = Gravity.CENTER
        val names = arrayOf("账户", "类型")
        for (i in names.indices) {
            val selectGroup = i == 1
            val active = selectGroup == byGroup
            val option = text(names[i], 13, if (active) onPrimaryContainer else muted)
            if (active) option.setTypeface(null, Typeface.BOLD)
            option.gravity = Gravity.CENTER
            option.background = accountShape(if (active) primaryContainer else surfaceContainer, 16)
            option.setPadding(dp(18), 0, dp(18), 0)
            option.setOnClickListener {
                if (liabilities) liabilitiesByGroup = selectGroup
                else assetsByGroup = selectGroup
                showAccountChart()
            }
            val chipLp = LinearLayout.LayoutParams(-2, dp(32))
            if (i > 0) chipLp.leftMargin = dp(8)
            options.addView(option, chipLp)
        }
        val op = LinearLayout.LayoutParams(-1, -2)
        op.setMargins(0, dp(4), 0, dp(12))
        card.addView(options, op)
        val entries = stats.sorted()
        if (entries.isEmpty()) {
            card.addView(emptyLottieView(if (liabilities) "暂无负债账户" else "暂无资产账户", null, 120, null, null))
        } else {
            for (i in entries.indices) {
                val entry = entries[i]
                val key = entry.key
                val name = labels[key] ?: key
                val value = if (percentage && stats.total.signum() > 0) {
                    entry.value.multiply(BigDecimal("100")).divide(stats.total, 1, RoundingMode.HALF_UP).toPlainString() + "%"
                } else {
                    "¥" + money(entry.value)
                }
                val mode = if (entries.size == 1) 3 else if (i == 0) 0 else if (i == entries.size - 1) 2 else 1
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(10), dp(14), dp(10))
                row.background = segmentedShape(surfaceContainer, mode)
                val left = text(name, 13, ink)
                row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
                val right = text(value, 13, chartColor)
                right.setTypeface(null, Typeface.BOLD)
                row.addView(right)
                if (!byGroup) row.setOnClickListener { showAccountDetail(key) }
                card.addView(row)
                if (i < entries.size - 1) {
                    card.addView(View(this), LinearLayout.LayoutParams(1, dp(2)))
                }
            }
        }
        return card
    }

    private fun budgetDialog() {
        val form = col()
        form.setPadding(dp(22), 0, dp(22), 0)
        val value = field(form, "本月预算金额", "", true)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("设置本月预算")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val amount = BigDecimal(value.text.toString().trim())
                    if (amount.signum() < 0 || amount.scale() > 2) {
                        throw IllegalArgumentException("请输入非负金额，最多两位小数")
                    }
                    val month = SimpleDateFormat("yyyy-MM", Locale.CHINA).format(Calendar.getInstance().time)
                    val ledger = Ledger(this)
                    try {
                        val db = ledger.writableDatabase
                        AccountOverviewController.initTables(db)
                        val cv = ContentValues()
                        cv.put("month", month)
                        cv.put("amount", amount.toPlainString())
                        db.insertWithOnConflict("monthly_budgets", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    } finally {
                        ledger.close()
                    }
                    dialog.dismiss()
                    showManagement()
                } catch (ex: Exception) {
                    Toast.makeText(this, "保存失败：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    @Suppress("unused")
    private fun budgetTransferDialog() {
        val current = Calendar.getInstance()
        val target = current.clone() as Calendar
        target.add(Calendar.MONTH, 1)
        val form = col()
        form.setPadding(dp(22), 0, dp(22), 0)
        form.addView(text("从本月预算转出", 14, muted))
        val year = NumberPicker(this)
        val month = NumberPicker(this)
        year.minValue = 1900
        year.maxValue = 2100
        year.wrapSelectorWheel = false
        year.value = target.get(Calendar.YEAR)
        month.minValue = 1
        month.maxValue = 12
        month.wrapSelectorWheel = false
        month.value = target.get(Calendar.MONTH) + 1
        val pickers = LinearLayout(this)
        pickers.gravity = Gravity.CENTER
        pickers.addView(year, LinearLayout.LayoutParams(dp(100), dp(120)))
        pickers.addView(text("年", 14, ink))
        pickers.addView(month, LinearLayout.LayoutParams(dp(80), dp(120)))
        pickers.addView(text("月", 14, ink))
        form.addView(pickers)
        val amount = field(form, "转移金额", "", true)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("转移到其他月份")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("转移", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    year.clearFocus()
                    month.clearFocus()
                    val transfer = BigDecimal(amount.text.toString().trim())
                    if (transfer.signum() <= 0 || transfer.scale() > 2) {
                        throw IllegalArgumentException("金额须大于零，最多两位小数")
                    }
                    val from = SimpleDateFormat("yyyy-MM", Locale.CHINA).format(current.time)
                    val to = String.format(Locale.ROOT, "%04d-%02d", year.value, month.value)
                    if (from == to) throw IllegalArgumentException("请选择其他月份")
                    val ledger = Ledger(this)
                    try {
                        val db = ledger.writableDatabase
                        db.beginTransaction()
                        try {
                            var source: BigDecimal? = null
                            var destination = BigDecimal.ZERO
                            db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", arrayOf(from)).use { c ->
                                if (c.moveToFirst()) source = BigDecimal(c.getString(0))
                            }
                            val srcVal = source ?: throw IllegalArgumentException("请先设置本月预算")
                            if (srcVal < transfer) throw IllegalArgumentException("转移金额超过本月预算")
                            db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", arrayOf(to)).use { c ->
                                if (c.moveToFirst()) destination = BigDecimal(c.getString(0))
                            }
                            val src = ContentValues()
                            src.put("amount", srcVal.subtract(transfer).toPlainString())
                            if (db.update("monthly_budgets", src, "month=?", arrayOf(from)) != 1) {
                                throw IllegalStateException("本月预算不存在")
                            }
                            val dest = ContentValues()
                            dest.put("month", to)
                            dest.put("amount", destination.add(transfer).toPlainString())
                            db.insertWithOnConflict("monthly_budgets", null, dest, SQLiteDatabase.CONFLICT_REPLACE)
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        ledger.close()
                    }
                    dialog.dismiss()
                    Toast.makeText(this, "预算已转移", Toast.LENGTH_SHORT).show()
                    showManagement()
                } catch (ex: Exception) {
                    Toast.makeText(this, "转移失败：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }
}
