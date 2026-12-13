@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.SQLException
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Arrays
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : Activity() {

    private var page = 0
    private var offset = 0
    private var monthShift = 0
    private var background = 0
    private var surface = 0
    private var surfaceLow = 0
    private var surfaceHigh = 0
    private var text = 0
    private var muted = 0
    private var accent = 0
    private var accentSoft = 0
    private var onAccent = 0
    private var outline = 0

    private var body: LinearLayout? = null
    private var nav: AppBottomNavigation? = null
    private var drawer: DrawerLayout? = null
    private var mainScroll: ScrollView? = null
    private var viewPager: ViewPager? = null
    private var homeBody: LinearLayout? = null
    private var reportBody: LinearLayout? = null
    private var drillBody: LinearLayout? = null
    private var homeScroll: ScrollView? = null
    private var reportScroll: ScrollView? = null
    private var drillScroll: ScrollView? = null
    private var drillOverlay: FrameLayout? = null
    private var reportMonthView: TextView? = null
    private var drawerCountView: TextView? = null
    private var homeBookTitleView: TextView? = null
    private var accountController: AccountOverviewController? = null
    private var tabViews: Array<View?> = emptyArray()
    private val tabDirty = booleanArrayOf(true, true, true)
    private var syncingViewPager = false
    private var drawerCountDirty = true
    private var pausedSinceCreate = false
    private var viewPagerScrollState = ViewPager.SCROLL_STATE_IDLE
    private var cachedEmptyCard: View? = null
    private var cachedEmptyDark = false

    private var billSearch = ""
    private var billDirection = "全部"
    private var memorySearch = ""
    private var memoryCollection = ""
    private var duplicateOnly = false
    private var statsExcludeDuplicates = false
    private var statsDirection = "expenses"
    private var memoryOffset = 0

    private var drillYear = 0
    private var drillMonth = 0
    private var drillDay = 0
    private var drillCategory = ""
    private var drillDirection = "expenses"
    private var drillSkipDuplicate = false
    private var drillApplyBillFilter = false
    private var drillReturnPage = 4
    private var backCallback: OnBackInvokedCallback? = null

    private fun dp(n: Float): Int = Math.round(n * resources.displayMetrics.density)

    private fun palette() {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        background = Color.parseColor(if (dark) "#101418" else "#F8F9FF")
        surface = Color.parseColor(if (dark) "#191C20" else "#F2F3F9")
        surfaceLow = Color.parseColor(if (dark) "#191C20" else "#F2F3F9")
        surfaceHigh = Color.parseColor(if (dark) "#272A2F" else "#E6E8EE")
        text = Color.parseColor(if (dark) "#E1E2E8" else "#191C20")
        muted = Color.parseColor(if (dark) "#C3C7CF" else "#42474E")
        outline = Color.parseColor(if (dark) "#42474E" else "#DFE2EB")
        accent = Color.parseColor(if (dark) "#A0CAFD" else "#35618E")
        accentSoft = Color.parseColor(if (dark) "#304862" else "#D6E4F7")
        onAccent = Color.parseColor(if (dark) "#003258" else "#FFFFFF")
    }

    private fun shape(color: Int, radius: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(radius.toFloat()).toFloat()
        return d
    }

    private fun label(s: String, size: Int, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size.toFloat()
        t.setTextColor(color)
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.includeFontPadding = true
        return t
    }

    private fun col(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    private fun row(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    private fun pad(v: View, l: Int, t: Int, r: Int, b: Int) {
        v.setPadding(dp(l.toFloat()), dp(t.toFloat()), dp(r.toFloat()), dp(b.toFloat()))
    }

    private fun gap(l: LinearLayout, height: Int) {
        val v = View(this)
        l.addView(v, LinearLayout.LayoutParams(1, dp(height.toFloat())))
    }

    private fun action(title: String, detail: String?, click: Runnable): View {
        val r = row()
        pad(r, 16, 13, 16, 13)
        r.background = shape(surface, 18)
        val c = col()
        c.addView(label(title, 16, text, true))
        if (detail != null) {
            val sub = label(detail, 12, muted, false)
            pad(sub, 0, 3, 0, 0)
            c.addView(sub)
        }
        r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(label("›", 26, muted, false))
        r.setOnClickListener { click.run() }
        return r
    }

    private fun notice(s: String) {
        MaterialAlertDialogBuilder(this).setMessage(s).setPositiveButton("知道了", null).show()
    }

    private fun date(t: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(t))

    private fun day(t: Long): String = SimpleDateFormat("MM-dd E", Locale.CHINA).format(Date(t))

    override fun onCreate(b: Bundle?) {
        AppLock.install(application)
        AppearanceSettings.apply(this)
        super.onCreate(b)
        BackupReminders.schedule(this)
        CreditDueReminders.schedule(this)
        var collapsedGroups: ArrayList<String>? = null
        var hideAccountAmounts = false
        if (b != null) {
            page = b.getInt("page", 0)
            offset = b.getInt("offset", 0)
            monthShift = b.getInt("monthShift", 0)
            billSearch = b.getString("billSearch") ?: ""
            billDirection = b.getString("billDirection") ?: "全部"
            duplicateOnly = b.getBoolean("duplicateOnly", false)
            statsExcludeDuplicates = b.getBoolean("statsExcludeDuplicates", false)
            statsDirection = b.getString("statsDirection") ?: "expenses"
            drillYear = b.getInt("drillYear", 0)
            drillMonth = b.getInt("drillMonth", 0)
            drillDay = b.getInt("drillDay", 0)
            drillCategory = b.getString("drillCategory", "")
            drillDirection = b.getString("drillDirection", "expenses")
            drillSkipDuplicate = b.getBoolean("drillSkipDuplicate", false)
            drillApplyBillFilter = b.getBoolean("drillApplyBillFilter", false)
            drillReturnPage = b.getInt("drillReturnPage", 4)
            hideAccountAmounts = b.getBoolean("hideAccountAmounts", false)
            collapsedGroups = b.getStringArrayList("collapsedAccountGroups")
        }
        consumeNavigationIntent(intent)
        initShell(hideAccountAmounts, collapsedGroups)
        renderInitialScreen()
    }

    override fun onSaveInstanceState(b: Bundle) {
        b.putInt("page", page)
        b.putInt("offset", offset)
        b.putInt("monthShift", monthShift)
        b.putString("billSearch", billSearch)
        b.putString("billDirection", billDirection)
        b.putBoolean("duplicateOnly", duplicateOnly)
        b.putBoolean("statsExcludeDuplicates", statsExcludeDuplicates)
        b.putString("statsDirection", statsDirection)
        b.putInt("drillYear", drillYear)
        b.putInt("drillMonth", drillMonth)
        b.putInt("drillDay", drillDay)
        b.putString("drillCategory", drillCategory)
        b.putString("drillDirection", drillDirection)
        b.putBoolean("drillSkipDuplicate", drillSkipDuplicate)
        b.putBoolean("drillApplyBillFilter", drillApplyBillFilter)
        b.putInt("drillReturnPage", drillReturnPage)
        accountController?.let {
            b.putBoolean("hideAccountAmounts", it.isHideAmounts)
            b.putStringArrayList("collapsedAccountGroups", it.collapsedGroupsList())
        }
        super.onSaveInstanceState(b)
    }

    override fun onResume() {
        super.onResume()
        CreditDueReminders.requestCheck(this)
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate) {
            pausedSinceCreate = false
            onDataMutated(false)
        }
        RecurringRunner.start(this) {
            if (!isFinishing && !isDestroyed) onDataMutated(true)
        }
        runIntentActions()
    }

    override fun onPause() {
        pausedSinceCreate = true
        nav?.cancelPending()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val hasNavTarget = intent != null && (intent.hasExtra("navigation_target") || intent.getBooleanExtra("open_statistics", false))
        consumeNavigationIntent(intent)
        if (viewPager != null) {
            if (hasNavTarget) applyCurrentPageToShell(false) else onDataMutated(false)
        }
        runIntentActions()
    }

    private fun runIntentActions() {
        if (AppLock.isLocked()) {
            AppLock.onUnlocked {
                if (!isFinishing && !isDestroyed) {
                    openCandidateFromIntent()
                    openWidgetEntry()
                }
            }
        } else {
            openCandidateFromIntent()
            openWidgetEntry()
        }
    }

    private fun consumeNavigationIntent(intent: Intent?) {
        if (intent == null) return
        val target = intent.getIntExtra("navigation_target", 0)
        if (target == AppBottomNavigation.HOME) {
            page = 0
        } else if (target == AppBottomNavigation.ACCOUNT) {
            page = 3
        } else if (target == AppBottomNavigation.REPORT || intent.getBooleanExtra("open_statistics", false)) {
            page = 4
        }
        intent.removeExtra("navigation_target")
        intent.removeExtra("open_statistics")
    }

    private fun openWidgetEntry() {
        val i = intent ?: return
        val bookId = i.getStringExtra("widget_book_id")
        if (bookId != null) {
            i.removeExtra("widget_book_id")
            val trimmed = bookId.trim()
            if (trimmed.isNotEmpty()) {
                val changed = trimmed != BookStore.getActiveBookId(this)
                BookStore.setActiveBookId(this, trimmed)
                refreshHomeBookTitle()
                if (changed && viewPager != null) onDataMutated(false)
            }
        }
        if (i.getBooleanExtra("widget_quick_entry", false)) {
            i.removeExtra("widget_quick_entry")
            val action = i.getStringExtra("widget_quick_entry_action")
            i.removeExtra("widget_quick_entry_action")
            if (WidgetDataConfig.ACTION_AUTO == action) {
                openAutoSettings()
            } else {
                ManualEntry.show(this) { onWidgetQuickEntrySaved() }
            }
        }
    }

    private fun onWidgetQuickEntrySaved() {
        onDataMutated(true)
    }

    private fun openCandidateFromIntent() {
        val intent = intent ?: return
        val id = intent.getStringExtra(EXTRA_OPEN_CANDIDATE) ?: return
        intent.removeExtra(EXTRA_OPEN_CANDIDATE)
        show()
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery(
                "SELECT id,time,amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time_source FROM candidates WHERE id=?",
                arrayOf(id)
            ).use { c ->
                if (!c.moveToFirst()) {
                    notice("该待确认记录已处理或不存在。")
                    return
                }
                confirmCandidate(
                    c.getString(0),
                    c.getString(2),
                    c.getString(3),
                    c.getString(4),
                    c.getString(5),
                    c.getString(6),
                    c.getString(7),
                    c.getString(8),
                    c.getString(9),
                    c.getString(10),
                    c.getString(11),
                    c.getLong(1)
                )
            }
        } finally {
            db.close()
        }
    }

    private fun openCalendar() {
        val intent = Intent(this, CalendarActivity::class.java)
        intent.putExtra("monthShift", monthShift)
        intent.putExtra("billSearch", billSearch)
        intent.putExtra("billDirection", billDirection)
        intent.putExtra("duplicateOnly", duplicateOnly)
        startActivityForResult(intent, CALENDAR)
    }

    private fun openSettings() {
        SettingsActivity.start(this, SettingsActivity.PAGE_HOME)
    }

    private fun openTagsAndMembers() {
        MaterialAlertDialogBuilder(this).setTitle("标签与成员")
            .setItems(arrayOf("标签管理", "成员与角色")) { _, which ->
                startActivity(Intent(this, if (which == 0) TagsActivity::class.java else MembersActivity::class.java))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openAutoSettings() {
        SettingsActivity.start(this, SettingsActivity.PAGE_AUTO)
    }

    private fun openBackupExport() {
        BackupExportActivity.start(this, BackupExportActivity.TAB_BACKUP)
    }

    private fun segmentedShape(color: Int, mode: Int): GradientDrawable {
        val big = dp(16f).toFloat()
        val small = dp(4f).toFloat()
        val topR = if (mode == 0 || mode == 3) big else small
        val botR = if (mode == 2 || mode == 3) big else small
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
        return d
    }

    private fun segmentedAction(title: String, detail: String?, mode: Int, click: Runnable): View {
        val r = row()
        pad(r, 16, 13, 16, 13)
        r.background = segmentedShape(surface, mode)
        val c = col()
        c.addView(label(title, 15, text, true))
        if (detail != null) {
            val sub = label(detail, 12, muted, false)
            pad(sub, 0, 3, 0, 0)
            c.addView(sub)
        }
        r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(label("›", 22, muted, false))
        r.setOnClickListener {
            drawer?.let {
                if (it.isDrawerOpen(GravityCompat.START)) it.closeDrawer(GravityCompat.START)
            }
            click.run()
        }
        return r
    }

    private fun drawerSectionTitle(title: String): TextView {
        val t = label(title, 13, accent, true)
        pad(t, 8, 16, 8, 6)
        return t
    }

    private fun drawerItem(icon: Int, title: String, click: Runnable): View {
        val entry = row()
        entry.gravity = Gravity.CENTER_VERTICAL
        entry.minimumHeight = dp(56f)
        pad(entry, 16, 0, 16, 0)
        val image = ImageView(this)
        image.setImageResource(icon)
        image.imageTintList = ColorStateList.valueOf(text)
        entry.addView(image, LinearLayout.LayoutParams(dp(24f), dp(24f)))
        val name = label(title, 14, text, false)
        val np = LinearLayout.LayoutParams(0, -2, 1f)
        np.leftMargin = dp(12f)
        entry.addView(name, np)
        entry.contentDescription = title
        entry.setOnClickListener {
            drawer?.let {
                if (it.isDrawerOpen(GravityCompat.START)) it.closeDrawer(GravityCompat.START)
            }
            click.run()
        }
        return entry
    }

    private fun queryBillCount(): Long {
        var count = 0L
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery("SELECT count(*) FROM bills", null).use { c ->
                if (c.moveToFirst()) count = c.getLong(0)
            }
        } catch (_: Exception) {
        } finally {
            db.close()
        }
        return count
    }

    private fun refreshDrawerBillCount() {
        if (!drawerCountDirty || drawerCountView == null) return
        drawerCountDirty = false
        drawerCountView?.text = "已记录 ${queryBillCount()} 笔账单"
    }

    private fun buildSidebarDrawer(): View {
        val drawerScroll = ScrollView(this)
        drawerScroll.isFillViewport = true
        drawerScroll.isClickable = true
        drawerScroll.setBackgroundColor(surfaceLow)
        val panel = col()
        pad(panel, 0, 0, 0, 24)
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val countView = label("已记录 ${queryBillCount()} 笔账单", 13, muted, false)
        drawerCountView = countView
        drawerCountDirty = false
        panel.addView(DrawerBrandHelper.createHeader(this, text, muted, dark, countView))
        panel.addView(drawerItem(R.drawable.reference_ic_menu_auto, "自动记账") { openAutoSettings() })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_cycle, "周期记账") { startActivity(Intent(this, RecurringActivity::class.java)) })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_ysyf, "应收应付") { PreActivity.start(this) })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_setting, "设置") { openSettings() })
        val data = label("数据", 12, muted, true)
        pad(data, 24, 16, 16, 4)
        panel.addView(data)
        panel.addView(drawerItem(R.drawable.reference_ic_local_export, "备份与导入导出") { openBackupExport() })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_import, "账单导入与映射") { ImportManageActivity.start(this) })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_delete, "回收站") { BillRecycleBin.show(this) })
        val tools = label("账单工具", 12, muted, true)
        pad(tools, 24, 16, 16, 4)
        panel.addView(tools)
        panel.addView(drawerItem(R.drawable.reference_ic_menu_bx, "报销管理") { ReimbursementActivity.start(this) })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_ysyf, "借贷往来") { LoansActivity.start(this) })
        panel.addView(drawerItem(R.drawable.setting_ref_ic_bookmark_multiple_outline, "标签与成员") { openTagsAndMembers() })
        panel.addView(drawerItem(R.drawable.reference_ic_account_outline, "多币种与汇率") { CurrenciesActivity.start(this) })
        panel.addView(drawerItem(R.drawable.reference_ic_menu_bx, "退款记录") { Refunds.list(this) { show() } })
        panel.addView(drawerItem(R.drawable.setting_ref_ic_pencil_outline, "批量编辑") { BatchBills.show(this) { show() } })
        panel.addView(drawerItem(R.drawable.setting_ref_ic_bookmark_multiple_outline, "账单分类管理") { addCategory() })
        panel.addView(drawerItem(R.drawable.reference_ic_book_outline, "商户分类规则") { manageCategoryRules() })
        drawerScroll.addView(panel)
        return drawerScroll
    }

    private fun menuButton(): AppCompatImageButton {
        val button = object : AppCompatImageButton(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val halfW = dp(9f).toFloat()
                val dy = dp(5.5f).toFloat()
                paint.color = text
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2.2f).toFloat()
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(cx - halfW, cy - dy, cx + halfW, cy - dy, paint)
                canvas.drawLine(cx - halfW, cy, cx + halfW, cy, paint)
                canvas.drawLine(cx - halfW, cy + dy, cx + halfW, cy + dy, paint)
            }
        }
        val ripple = (accent and 0x00ffffff) or 0x33000000
        button.background = RippleDrawable(ColorStateList.valueOf(ripple), shape(surfaceLow, 22), null)
        button.contentDescription = "打开侧栏设置"
        button.setOnClickListener { drawer?.openDrawer(GravityCompat.START) }
        return button
    }

    private fun syncBackCallback() {
        if (Build.VERSION.SDK_INT >= 33) {
            val curTab = viewPager?.currentItem ?: TAB_HOME
            val intercept = (drawer?.isDrawerOpen(GravityCompat.START) == true) || page == 5 || curTab != TAB_HOME
            if (intercept) {
                if (backCallback == null) {
                    val cb = OnBackInvokedCallback { handleBackNavigation() }
                    backCallback = cb
                    onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
                }
            } else if (backCallback != null) {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback!!)
                backCallback = null
            }
        }
    }

    private fun initShell(hideAccountAmounts: Boolean, collapsedGroups: ArrayList<String>?) {
        palette()
        window.statusBarColor = background
        window.navigationBarColor = background
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        window.decorView.systemUiVisibility = if (dark) 0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)

        val drawerLayout = DrawerLayout(this)
        drawer = drawerLayout
        drawerLayout.setBackgroundColor(background)
        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                syncBackCallback()
                refreshDrawerBillCount()
            }

            override fun onDrawerClosed(drawerView: View) {
                syncBackCallback()
            }
        })

        val root = col()
        root.setBackgroundColor(background)
        val navigationInset = View(this)
        navigationInset.setBackgroundColor(if (dark) 0xff1d2024.toInt() else 0xffeceef4.toInt())
        SystemBars.applyWithBottomNavigation(root, navigationInset)

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val homeTab = buildHomeTab(dark)
        val controller = AccountOverviewController(this, object : AccountOverviewController.Host {
            override fun onOpenDrawer() {
                drawer?.openDrawer(GravityCompat.START)
            }

            override fun onOpenAccountDetail(accountId: String) {
                AssetsActivity.openSubpage(this@MainActivity, AssetsActivity.SUBPAGE_DETAIL, accountId)
            }

            override fun onOpenAccountManage() {
                AssetsActivity.openSubpage(this@MainActivity, AssetsActivity.SUBPAGE_MANAGE, null)
            }

            override fun onOpenAccountChart() {
                AssetsActivity.openSubpage(this@MainActivity, AssetsActivity.SUBPAGE_CHART, null)
            }

            override fun onOpenBudgetManagement() {
                AssetsActivity.openSubpage(this@MainActivity, AssetsActivity.SUBPAGE_MANAGEMENT, null)
            }

            override fun onAccountsMutated() {
                onAccountDataMutated()
            }
        })
        controller.setHideAmounts(hideAccountAmounts)
        controller.restoreCollapsedGroups(collapsedGroups)
        accountController = controller
        val accountTab = controller.view()
        val reportTab = buildReportTab()

        tabViews = arrayOf(homeTab, accountTab, reportTab)
        val pager = ViewPager(this)
        viewPager = pager
        pager.id = View.generateViewId()
        pager.offscreenPageLimit = 2
        pager.adapter = object : PagerAdapter() {
            override fun getCount(): Int = tabViews.size
            override fun isViewFromObject(view: View, obj: Any): Boolean = view === obj
            override fun instantiateItem(container: ViewGroup, position: Int): Any {
                val v = tabViews[position]!!
                if (v.parent !== container) container.addView(v, ViewGroup.LayoutParams(-1, -1))
                return v
            }

            override fun destroyItem(container: ViewGroup, position: Int, obj: Any) {
                container.removeView(obj as View)
            }
        }
        UiTransitions.configureViewPager(pager, tabViews)
        pager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) {
                if (!syncingViewPager) {
                    page = pageForTab(position)
                    nav?.selectSilently(destForTab(position))
                }
                if (viewPagerScrollState == ViewPager.SCROLL_STATE_IDLE && tabDirty[position]) {
                    renderTab(position, 0)
                }
                syncBackCallback()
            }

            override fun onPageScrollStateChanged(state: Int) {
                viewPagerScrollState = state
                if (state == ViewPager.SCROLL_STATE_IDLE && page != 5) {
                    val current = pager.currentItem
                    if (tabDirty[current]) renderTab(current, 0)
                }
            }
        })
        stage.addView(pager, FrameLayout.LayoutParams(-1, -1))

        val overlay = FrameLayout(this)
        drillOverlay = overlay
        overlay.setBackgroundColor(background)
        overlay.isClickable = true
        overlay.isFocusable = true
        overlay.visibility = View.GONE
        val dScroll = ScrollView(this)
        drillScroll = dScroll
        dScroll.isFillViewport = false
        dScroll.clipToPadding = false
        val dBody = col()
        drillBody = dBody
        pad(dBody, 20, 18, 20, 24)
        dScroll.addView(dBody)
        overlay.addView(dScroll, FrameLayout.LayoutParams(-1, -1))
        stage.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        val bottomNav = AppBottomNavigation(this, dark, destForPage(page))
        nav = bottomNav
        bottomNav.setDestinationListener { destination -> navigateBottom(destination) }
        root.addView(bottomNav, LinearLayout.LayoutParams(-1, dp(56f)))
        root.addView(navigationInset, LinearLayout.LayoutParams(-1, 0))

        drawerLayout.addView(root, DrawerLayout.LayoutParams(-1, -1))
        val sidebar = buildSidebarDrawer()
        SystemBars.apply(sidebar)
        drawerLayout.addView(sidebar, DrawerLayout.LayoutParams(dp(308f), -1, Gravity.START))
        setContentView(drawerLayout)
    }

    private fun buildHomeTab(dark: Boolean): LinearLayout {
        val tab = col()
        tab.setBackgroundColor(background)
        val tp = LinearLayout.LayoutParams(-1, dp(56f))
        tp.topMargin = dp(4f)
        tab.addView(homeToolbar(), tp)
        val contentFrame = FrameLayout(this)
        tab.addView(contentFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        val hScroll = ScrollView(this)
        homeScroll = hScroll
        hScroll.isFillViewport = false
        hScroll.clipToPadding = false
        val hBody = col()
        homeBody = hBody
        pad(hBody, 8, 8, 8, 84)
        hScroll.addView(hBody)
        contentFrame.addView(hScroll, FrameLayout.LayoutParams(-1, -1))
        val fab = FloatingActionButton(this)
        fab.setImageResource(R.drawable.reference_ic_action_add)
        fab.imageTintList = ColorStateList.valueOf(if (dark) 0xffd1e4ff.toInt() else 0xff184974.toInt())
        fab.backgroundTintList = ColorStateList.valueOf(if (dark) 0xff184974.toInt() else 0xffd1e4ff.toInt())
        fab.contentDescription = "记一笔"
        fab.setOnClickListener { ManualEntry.show(this) { onBillMutatedFromHome() } }
        val fp = FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.END or Gravity.BOTTOM)
        fp.setMargins(0, 0, dp(16f), dp(16f))
        contentFrame.addView(fab, fp)
        return tab
    }

    private fun onBillMutatedFromHome() {
        onDataMutated(true)
    }

    private fun buildReportTab(): LinearLayout {
        val tab = col()
        tab.setBackgroundColor(background)
        val tp = LinearLayout.LayoutParams(-1, dp(56f))
        tp.topMargin = dp(4f)
        tab.addView(reportToolbar(), tp)
        val rScroll = ScrollView(this)
        reportScroll = rScroll
        rScroll.isFillViewport = false
        rScroll.clipToPadding = false
        val rBody = col()
        reportBody = rBody
        pad(rBody, 8, 8, 8, 24)
        rScroll.addView(rBody)
        tab.addView(rScroll, LinearLayout.LayoutParams(-1, -1))
        return tab
    }

    private fun renderInitialScreen() {
        applyCurrentPageToShell(false)
        viewPager?.post { prewarmDirtyTabs() }
    }

    private fun prewarmDirtyTabs() {
        if (isFinishing || isDestroyed) return
        for (i in tabDirty.indices) {
            if (tabDirty[i]) renderTab(i, 0)
        }
    }

    private fun applyCurrentPageToShell(smooth: Boolean) {
        if (page == 6) {
            page = 0
            openCalendar()
            return
        }
        if (page == 1 || page == 2) {
            page = 0
            openSettings()
        }
        val targetTab = tabForPage(page)
        nav?.selectSilently(destForPage(page))
        syncingViewPager = true
        try {
            viewPager?.let {
                if (it.currentItem != targetTab) it.setCurrentItem(targetTab, smooth)
            }
        } finally {
            syncingViewPager = false
        }
        if (page == 5) {
            renderDrillPage(true)
        } else {
            UiTransitions.hideOverlay(drillOverlay)
            renderTab(targetTab, 0)
        }
        syncBackCallback()
    }

    private fun renderTab(tabIndex: Int, animDirection: Int) {
        tabDirty[tabIndex] = false
        if (tabIndex == TAB_HOME) {
            refreshHomeBookTitle()
            body = homeBody
            mainScroll = homeScroll
            homeBody?.removeAllViews()
            showBills()
            if (animDirection != 0) UiTransitions.playSlideTransition(homeScroll, animDirection)
        } else if (tabIndex == TAB_ACCOUNT) {
            accountController?.refresh()
        } else if (tabIndex == TAB_REPORT) {
            updateReportMonthText()
            body = reportBody
            mainScroll = reportScroll
            reportBody?.removeAllViews()
            showStatistics()
            if (animDirection != 0) UiTransitions.playSlideTransition(reportScroll, animDirection)
        }
    }

    private fun renderDrillPage(animate: Boolean) {
        page = 5
        body = drillBody
        mainScroll = drillScroll
        drillBody?.removeAllViews()
        drillScroll?.scrollTo(0, 0)
        showDrillBills()
        if (animate || drillOverlay?.visibility != View.VISIBLE) UiTransitions.showOverlay(drillOverlay)
        syncBackCallback()
    }

    private fun dismissDrillPage() {
        page = drillReturnPage
        UiTransitions.hideOverlay(drillOverlay)
        val targetTab = tabForPage(page)
        viewPager?.let {
            if (it.currentItem != targetTab) {
                syncingViewPager = true
                try {
                    it.setCurrentItem(targetTab, false)
                } finally {
                    syncingViewPager = false
                }
            }
        }
        nav?.selectSilently(destForTab(targetTab))
        if (tabDirty[targetTab]) renderTab(targetTab, 0)
        syncBackCallback()
    }

    private fun onAccountDataMutated() {
        tabDirty[TAB_HOME] = true
        tabDirty[TAB_REPORT] = true
        drawerCountDirty = true
        LedgerWidgets.refreshAllAsync(this)
        viewPager?.post { prewarmDirtyTabs() }
    }

    private fun onDataMutated(refreshWidgets: Boolean) {
        Arrays.fill(tabDirty, true)
        drawerCountDirty = true
        if (refreshWidgets) LedgerWidgets.refreshAllAsync(this)
        if (page == 5) {
            renderDrillPage(false)
        } else {
            viewPager?.let { renderTab(it.currentItem, 0) }
        }
        viewPager?.post { prewarmDirtyTabs() }
    }

    private fun show() {
        onDataMutated(true)
    }

    private fun tabForPage(p: Int): Int =
        if (p == 4 || (p == 5 && drillReturnPage == 4)) TAB_REPORT else if (p == 3) TAB_ACCOUNT else TAB_HOME

    private fun pageForTab(tab: Int): Int =
        if (tab == TAB_ACCOUNT) 3 else if (tab == TAB_REPORT) 4 else 0

    private fun destForTab(tab: Int): Int =
        if (tab == TAB_ACCOUNT) AppBottomNavigation.ACCOUNT else if (tab == TAB_REPORT) AppBottomNavigation.REPORT else AppBottomNavigation.HOME

    private fun destForPage(p: Int): Int =
        if (p == 4 || (p == 5 && drillReturnPage == 4)) AppBottomNavigation.REPORT else if (p == 3) AppBottomNavigation.ACCOUNT else AppBottomNavigation.HOME

    private fun updateReportMonthText() {
        val view = reportMonthView ?: return
        val selected = Calendar.getInstance()
        selected.set(Calendar.DAY_OF_MONTH, 1)
        selected.add(Calendar.MONTH, monthShift)
        view.text = SimpleDateFormat("yyyy-MM", Locale.CHINA).format(selected.time)
    }

    private fun activeBookTitle(): String {
        val db = Ledger(this)
        return try {
            BookStore.getActiveBook(this, db.readableDatabase).name
        } catch (_: Exception) {
            BookStore.DEFAULT_BOOK_NAME
        } finally {
            db.close()
        }
    }

    private fun refreshHomeBookTitle() {
        homeBookTitleView?.text = activeBookTitle()
    }

    private fun homeToolbar(): View {
        val top = row()
        top.setBackgroundColor(background)
        top.addView(
            toolbarIcon(R.drawable.reference_ic_action_menu, "打开侧栏设置") { drawer?.openDrawer(GravityCompat.START) },
            LinearLayout.LayoutParams(dp(56f), dp(56f))
        )
        val titleView = label(activeBookTitle(), 18, text, false)
        homeBookTitleView = titleView
        titleView.gravity = Gravity.CENTER_VERTICAL
        pad(titleView, 4, 0, 4, 0)
        titleView.compoundDrawablePadding = dp(4f)
        var down = ContextCompat.getDrawable(this, R.drawable.reference_ic_menu_down)
        if (down != null) {
            down = down.mutate()
            down.setTint(text)
            titleView.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, down, null)
        }
        titleView.contentDescription = "当前账本"
        titleView.setOnClickListener { BooksActivity.start(this) }
        top.addView(titleView, LinearLayout.LayoutParams(-2, dp(56f)))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(
            toolbarIcon(R.drawable.reference_ic_action_search, "搜索账单") { SearchActivity.start(this) },
            LinearLayout.LayoutParams(dp(48f), dp(56f))
        )
        return top
    }

    private fun reportToolbar(): View {
        val top = row()
        top.setBackgroundColor(background)
        top.addView(
            toolbarIcon(R.drawable.reference_ic_action_menu, "打开侧栏设置") { drawer?.openDrawer(GravityCompat.START) },
            LinearLayout.LayoutParams(dp(56f), dp(56f))
        )
        val center = row()
        center.gravity = Gravity.CENTER
        center.addView(
            toolbarIcon(R.drawable.reference_ic_arrow_left, "上个月") { shiftMonth(-1) },
            LinearLayout.LayoutParams(dp(40f), dp(40f))
        )
        val selected = Calendar.getInstance()
        selected.set(Calendar.DAY_OF_MONTH, 1)
        selected.add(Calendar.MONTH, monthShift)
        val monthView = label(SimpleDateFormat("yyyy-MM", Locale.CHINA).format(selected.time), 16, text, false)
        reportMonthView = monthView
        monthView.gravity = Gravity.CENTER
        monthView.minWidth = dp(116f)
        pad(monthView, 20, 0, 20, 0)
        monthView.background = shape(surfaceHigh, 21)
        monthView.contentDescription = "选择月份"
        monthView.setOnClickListener { chooseCurrentReportMonth() }
        val mp = LinearLayout.LayoutParams(-2, dp(42f))
        mp.leftMargin = dp(6f)
        mp.rightMargin = dp(6f)
        center.addView(monthView, mp)
        center.addView(
            toolbarIcon(R.drawable.reference_ic_arrow_right, "下个月") { shiftMonth(1) },
            LinearLayout.LayoutParams(dp(40f), dp(40f))
        )
        top.addView(center, LinearLayout.LayoutParams(0, dp(56f), 1f))
        top.addView(
            toolbarIcon(R.drawable.reference_ic_book_outline, "多账本切换") { BooksActivity.start(this) },
            LinearLayout.LayoutParams(dp(56f), dp(56f))
        )
        return top
    }

    private fun chooseCurrentReportMonth() {
        val selected = Calendar.getInstance()
        selected.set(Calendar.DAY_OF_MONTH, 1)
        selected.add(Calendar.MONTH, monthShift)
        chooseMonth(selected)
    }

    private fun shiftMonth(delta: Int) {
        monthShift += delta
        offset = 0
        tabDirty[TAB_HOME] = true
        tabDirty[TAB_REPORT] = true
        viewPager?.let {
            val cur = it.currentItem
            renderTab(cur, delta)
        }
        viewPager?.post { prewarmDirtyTabs() }
    }

    private fun toolbarIcon(icon: Int, description: String, action: Runnable): ImageButton {
        val button = ImageButton(this)
        button.setImageResource(icon)
        button.imageTintList = ColorStateList.valueOf(text)
        button.setBackgroundColor(Color.TRANSPARENT)
        button.contentDescription = description
        button.setOnClickListener { action.run() }
        return button
    }

    private fun navigateBottom(destination: Int) {
        val targetTab = if (destination == AppBottomNavigation.ACCOUNT) {
            TAB_ACCOUNT
        } else if (destination == AppBottomNavigation.REPORT) {
            TAB_REPORT
        } else {
            TAB_HOME
        }
        if (page == 5) dismissDrillPage()
        page = pageForTab(targetTab)
        val pager = viewPager
        if (pager != null && pager.currentItem != targetTab) {
            syncingViewPager = true
            try {
                pager.setCurrentItem(targetTab, true)
            } finally {
                syncingViewPager = false
            }
            if (tabDirty[targetTab] && viewPagerScrollState == ViewPager.SCROLL_STATE_IDLE) {
                renderTab(targetTab, 0)
            }
        } else if (tabDirty[targetTab]) {
            renderTab(targetTab, 0)
        }
        syncBackCallback()
    }

    private fun header(title: String, subtitle: String) {
        val targetBody = body ?: return
        if (page == 0 || page == 4) {
            val topRow = row()
            topRow.addView(menuButton(), LinearLayout.LayoutParams(dp(44f), dp(44f)))
            gapHorizontal(topRow, 12)
            val titles = col()
            titles.addView(label(title, 26, text, true))
            gap(titles, 2)
            titles.addView(label(subtitle, 13, muted, false))
            topRow.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            targetBody.addView(topRow)
            gap(targetBody, 18)
        } else {
            targetBody.addView(label(title, 28, text, true))
            gap(targetBody, 3)
            targetBody.addView(label(subtitle, 13, muted, false))
            gap(targetBody, 18)
        }
    }

    private fun showCalendarPage() {
        val targetBody = body ?: return
        val back = row()
        val button = label("‹  返回账单", 16, accent, true)
        pad(button, 0, 0, 20, 8)
        button.setOnClickListener {
            page = 0
            show()
        }
        back.addView(button)
        targetBody.addView(back)
        header("收支日历", "每天一格，查看收入和支出")
        val first = Calendar.getInstance()
        first.set(Calendar.DAY_OF_MONTH, 1)
        first.set(Calendar.HOUR_OF_DAY, 0)
        first.set(Calendar.MINUTE, 0)
        first.set(Calendar.SECOND, 0)
        first.set(Calendar.MILLISECOND, 0)
        first.add(Calendar.MONTH, monthShift)
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        targetBody.addView(
            LedgerCalendar.create(
                this,
                first,
                { b -> billMatches(b) },
                { selected ->
                    drillYear = selected.get(Calendar.YEAR)
                    drillMonth = selected.get(Calendar.MONTH)
                    drillDay = selected.get(Calendar.DAY_OF_MONTH)
                    drillCategory = ""
                    drillDirection = "all"
                    drillSkipDuplicate = false
                    drillApplyBillFilter = true
                    drillReturnPage = 6
                    page = 5
                    show()
                },
                { changed ->
                    val now = Calendar.getInstance()
                    monthShift = (changed.get(Calendar.YEAR) - now.get(Calendar.YEAR)) * 12 + changed.get(Calendar.MONTH) - now.get(Calendar.MONTH)
                },
                text,
                muted,
                accent,
                surface,
                dark
            )
        )
    }

    private fun showBills() {
        val targetBody = body ?: return
        val db = Ledger(this)
        try {
            val first = Calendar.getInstance()
            first.set(Calendar.DAY_OF_MONTH, 1)
            first.set(Calendar.HOUR_OF_DAY, 0)
            first.set(Calendar.MINUTE, 0)
            first.set(Calendar.SECOND, 0)
            first.set(Calendar.MILLISECOND, 0)
            first.add(Calendar.MONTH, monthShift)
            val next = first.clone() as Calendar
            next.add(Calendar.MONTH, 1)
            val today = Calendar.getInstance()
            today.set(Calendar.HOUR_OF_DAY, 0)
            today.set(Calendar.MINUTE, 0)
            today.set(Calendar.SECOND, 0)
            today.set(Calendar.MILLISECOND, 0)
            val tomorrow = today.clone() as Calendar
            tomorrow.add(Calendar.DAY_OF_MONTH, 1)
            val qStart = Math.min(first.timeInMillis, today.timeInMillis)
            val qEnd = Math.max(next.timeInMillis, tomorrow.timeInMillis)
            var income = BigDecimal.ZERO
            var expense = BigDecimal.ZERO
            var budgetSpent = BigDecimal.ZERO
            var todayIncome = BigDecimal.ZERO
            var todayExpense = BigDecimal.ZERO
            val recentLimit = Math.max(1, HomeCustomization.getRecentLimit(this))
            var hasTodayBills = false
            var hasLinkedRefund = false
            val recent = ArrayList<JSONObject>(recentLimit)
            val activeBookId = BookStore.getActiveBookId(this)
            db.readableDatabase.rawQuery(
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",
                arrayOf(qStart.toString(), qEnd.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    try {
                        val b = JSONObject(c.getString(0))
                        if (!BookStore.billMatchesBook(b, activeBookId)) continue
                        val t = b.optLong("transactionTime")
                        if (!hasLinkedRefund && b.optString("refundOf", "").isNotEmpty()) hasLinkedRefund = true
                        if (t >= first.timeInMillis && t < next.timeInMillis) {
                            budgetSpent = budgetSpent.add(BillAccounting.expense(b))
                            if (billMatches(b)) {
                                income = income.add(BillAccounting.income(b))
                                expense = expense.add(BillAccounting.expense(b))
                                if (recent.size < recentLimit) recent.add(b)
                            }
                        }
                        if (t >= today.timeInMillis && t < tomorrow.timeInMillis) {
                            hasTodayBills = true
                            todayIncome = todayIncome.add(BillAccounting.income(b))
                            todayExpense = todayExpense.add(BillAccounting.expense(b))
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            if (!hasLinkedRefund) {
                db.readableDatabase.rawQuery("SELECT raw FROM bills WHERE raw LIKE ?", arrayOf("%refundOf%")).use { c ->
                    while (c.moveToNext()) {
                        try {
                            if (JSONObject(c.getString(0)).optString("refundOf", "").isNotEmpty()) {
                                hasLinkedRefund = true
                                break
                            }
                        } catch (_: JSONException) {
                        }
                    }
                }
            }
            val catMap = CategoryStore.byId(db.readableDatabase)
            val accounts = HashMap<String, String>()
            db.readableDatabase.rawQuery("SELECT id,name FROM asset_accounts", null).use { c ->
                while (c.moveToNext()) accounts[c.getString(0)] = c.getString(1)
            }
            val showCalendarCard = HomeCustomization.isShowCalendarCard(this)
            val showBudgetCard = HomeCustomization.isShowBudgetCard(this)
            val showQuickEntry = HomeCustomization.isShowQuickEntry(this)
            val showTimeInList = DisplayPreferences.isShowTimeInList(this)
            val showAccountInList = DisplayPreferences.isShowAccountInList(this)
            val modules = HomeCustomization.getModuleOrder(this).split(",").toTypedArray()
            val showTodaySummary = showCalendarCard && (hasTodayBills || recent.isEmpty())
            var calendarTodayShown = false
            if (showTodaySummary) {
                for (m in modules) {
                    if (HomeCustomization.MODULE_CALENDAR == m.trim()) {
                        calendarTodayShown = true
                        break
                    }
                }
            }
            var needGap = false
            for (rawModule in modules) {
                val module = rawModule.trim()
                if (HomeCustomization.MODULE_SUMMARY == module) {
                    if (needGap) gap(targetBody, 12)
                    targetBody.addView(
                        LedgerCards.monthSummary(
                            this,
                            accentSoft,
                            text,
                            "¥" + money(income.subtract(expense)),
                            "¥" + money(income),
                            "¥" + money(expense),
                            ""
                        )
                    )
                    if (showTodaySummary && !calendarTodayShown) {
                        gap(targetBody, 12)
                        val todayTitle = day(today.timeInMillis)
                        val todayCard = LedgerCards.daySummary(
                            this,
                            surfaceLow,
                            text,
                            muted,
                            accentSoft,
                            accent,
                            todayTitle,
                            "¥" + money(todayIncome),
                            "¥" + money(todayExpense),
                            hasTodayBills
                        )
                        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                        LedgerCalendar.colorDailyAmounts(todayCard, dark)
                        todayCard.contentDescription = "今日收支，$todayTitle，点击查看月视图"
                        todayCard.setOnClickListener { openCalendar() }
                        targetBody.addView(todayCard)
                    }
                    if (hasLinkedRefund) {
                        val warning = label(BillAccounting.POLICY_NOTE, 11, muted, false)
                        pad(warning, 8, 8, 8, 0)
                        targetBody.addView(warning)
                    }
                    if (showQuickEntry) {
                        gap(targetBody, 12)
                        targetBody.addView(buildHomeQuickEntryBar(catMap, accounts))
                    }
                    needGap = true
                } else if (HomeCustomization.MODULE_CALENDAR == module) {
                    if (!showTodaySummary) continue
                    if (needGap) gap(targetBody, 12)
                    val todayTitle = day(today.timeInMillis)
                    val calendar = LedgerCards.daySummary(
                        this,
                        surfaceLow,
                        text,
                        muted,
                        accentSoft,
                        accent,
                        todayTitle,
                        "¥" + money(todayIncome),
                        "¥" + money(todayExpense),
                        hasTodayBills
                    )
                    val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                    LedgerCalendar.colorDailyAmounts(calendar, dark)
                    calendar.contentDescription = "$todayTitle，点击查看日历"
                    calendar.setOnClickListener { openCalendar() }
                    targetBody.addView(calendar)
                    needGap = true
                } else if (HomeCustomization.MODULE_RECENT == module) {
                    if (needGap) gap(targetBody, 12)
                    var shown = 0
                    for (b in recent) {
                        try {
                            val time = b.optLong("transactionTime")
                            val code = b.optString("category")
                            val name = CategoryStore.displayName(catMap, code)
                            val catObj = catMap[code]
                            val iconKey = catObj?.iconKey ?: code
                            val transfer = "transfer" == b.optString("transactionType")
                            val isIncome = "income" == b.optString("transactionType")
                            var who = if (transfer) {
                                if ("credit_repayment" == b.optString("transferKind")) "信用还款" else "账户互转"
                            } else {
                                b.optString("merchant_name")
                            }
                            if (who.isEmpty()) who = b.optString("product_name")
                            if (who.isEmpty()) who = name
                            if (BillAccounting.refund(b)) who = "退款 · $who"
                            val dateText = if (showTimeInList) {
                                val dayPart = if (time >= today.timeInMillis && time < tomorrow.timeInMillis) {
                                    "今天"
                                } else {
                                    SimpleDateFormat("MM-dd ", Locale.CHINA).format(Date(time))
                                }
                                dayPart + SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(time))
                            } else {
                                ""
                            }
                            val account = if (showAccountInList) (accounts[b.optString("accountId", "")] ?: "") else ""
                            val amount = (if (transfer) "↔" else if (isIncome) "+" else "−") + money(BigDecimal(b.optString("amount", "0")))
                            val item = LedgerCards.homeBillRow(
                                this,
                                surface,
                                text,
                                muted,
                                iconKey,
                                name,
                                who,
                                dateText,
                                account,
                                amount,
                                shown == 0
                            ) { billDetail(b) }
                            targetBody.addView(SwipeDeleteRow(this, item) { confirmBillDeletion(b, false) })
                            gap(targetBody, 2)
                            shown++
                        } catch (_: Exception) {
                        }
                    }
                    if (shown == 0) {
                        targetBody.addView(homeEmptyCard())
                    } else {
                        val more = label("更多明细  ›", 14, muted, false)
                        more.gravity = Gravity.CENTER
                        val moreBg = GradientDrawable()
                        moreBg.setColor(surface)
                        val r = dp(16f).toFloat()
                        val small = dp(4f).toFloat()
                        moreBg.cornerRadii = floatArrayOf(small, small, small, small, r, r, r, r)
                        more.background = moreBg
                        more.setOnClickListener {
                            drillYear = first.get(Calendar.YEAR)
                            drillMonth = first.get(Calendar.MONTH)
                            drillDay = 0
                            drillCategory = ""
                            drillDirection = "all"
                            drillSkipDuplicate = false
                            drillApplyBillFilter = true
                            drillReturnPage = 0
                            renderDrillPage(true)
                        }
                        targetBody.addView(more, LinearLayout.LayoutParams(-1, dp(48f)))
                    }
                    needGap = true
                } else if (HomeCustomization.MODULE_BUDGET == module) {
                    if (!showBudgetCard) continue
                    val budgetCard = homeBudgetCard(db, first, budgetSpent) ?: continue
                    if (needGap) gap(targetBody, 12)
                    targetBody.addView(budgetCard)
                    needGap = true
                }
            }
        } finally {
            db.close()
        }
    }

    private fun buildHomeQuickEntryBar(catMap: Map<String, CategoryStore.Category>, accounts: Map<String, String>): View {
        val all = QuickEntryActivity.listEntries(this)
        val enabled = ArrayList<QuickEntryActivity.QuickEntry>()
        for (entry in all) {
            if (entry.enabled) enabled.add(entry)
        }
        val card = col()
        card.background = shape(surfaceLow, 16)
        pad(card, 14, 10, 14, 12)
        val headerRow = row()
        headerRow.addView(label("快捷记账", 13, muted, true), LinearLayout.LayoutParams(0, -2, 1f))
        val manage = label("管理  ›", 12, accent, true)
        pad(manage, 8, 4, 4, 4)
        manage.setOnClickListener { QuickEntryActivity.start(this) }
        headerRow.addView(manage)
        card.addView(headerRow)
        if (enabled.isEmpty()) {
            gap(card, 4)
            val empty = label("暂无启用的快捷入口，点击“管理”添加", 12, muted, false)
            empty.setOnClickListener { QuickEntryActivity.start(this) }
            card.addView(empty)
            return card
        }
        gap(card, 8)
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        val chips = row()
        for (i in enabled.indices) {
            val entry = enabled[i]
            val chipText = if (entry.defaultAmount.isEmpty()) entry.label else "${entry.label} ¥${entry.defaultAmount}"
            val chip = label(chipText, 13, accent, true)
            pad(chip, 14, 8, 14, 8)
            chip.background = shape(accentSoft, 20)
            chip.setSingleLine(true)
            chip.setOnClickListener { triggerQuickEntry(entry, catMap, accounts) }
            val lp = LinearLayout.LayoutParams(-2, -2)
            if (i > 0) lp.leftMargin = dp(8f)
            chips.addView(chip, lp)
        }
        scroll.addView(chips)
        card.addView(scroll)
        return card
    }

    private fun triggerQuickEntry(
        entry: QuickEntryActivity.QuickEntry,
        catMap: Map<String, CategoryStore.Category>,
        accounts: Map<String, String>
    ) {
        if ("transfer" == entry.direction) {
            ManualEntry.show(this) { onBillMutatedFromHome() }
            return
        }
        val form = col()
        pad(form, 20, 8, 20, 8)
        val dirLabel = if ("income" == entry.direction) "收入" else "支出"
        val catLabel = CategoryStore.displayName(catMap, entry.categoryId)
        val accName = if (entry.accountId.isEmpty()) null else accounts[entry.accountId]
        val subText = dirLabel + " · " + catLabel + (if (accName != null) " · $accName" else "")
        form.addView(label(subText, 12, muted, false))
        gap(form, 10)
        val amountInput = EditText(this)
        amountInput.setSingleLine(true)
        amountInput.hint = "金额"
        amountInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        if (entry.defaultAmount.isNotEmpty()) {
            amountInput.setText(entry.defaultAmount)
            amountInput.setSelection(amountInput.length())
        }
        form.addView(amountInput)
        gap(form, 8)
        val remarkInput = EditText(this)
        remarkInput.setSingleLine(true)
        remarkInput.hint = "备注（选填）"
        form.addView(remarkInput)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(entry.label)
            .setView(form)
            .setNeutralButton("完整记账") { _, _ -> ManualEntry.show(this) { onBillMutatedFromHome() } }
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val amtText = amountInput.text.toString().trim()
                val parsed: BigDecimal
                try {
                    parsed = MoneyValues.parse(amtText, false)
                    if (parsed.signum() <= 0) {
                        amountInput.error = "请输入大于零的金额"
                        return@setOnClickListener
                    }
                } catch (e: IllegalArgumentException) {
                    amountInput.error = e.message
                    return@setOnClickListener
                }
                try {
                    val b = JSONObject()
                    b.put("billId", UUID.randomUUID().toString())
                    b.put("transactionTime", System.currentTimeMillis())
                    b.put("amount", parsed)
                    b.put("remarks", remarkInput.text.toString().trim())
                    b.put("isDuplicate", false)
                    b.put("bookId", BookStore.getActiveBookId(this))
                    b.put("transactionType", entry.direction)
                    b.put("category", entry.categoryId)
                    b.put("merchant_name", entry.label)
                    b.put("type", "manual_bill")
                    if (accName != null) {
                        b.put("accountId", entry.accountId)
                        b.put("accountPostingVersion", 1)
                    }
                    val db = Ledger(this)
                    try {
                        db.insertManualBill(b)
                    } finally {
                        db.close()
                    }
                    dialog.dismiss()
                    onDataMutated(true)
                    Toast.makeText(this, "已记一笔", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    notice(e.message ?: "保存失败，请重试。")
                }
            }
        }
        dialog.show()
    }

    private fun homeEmptyCard(): View {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val cached = cachedEmptyCard
        if (cached != null && cachedEmptyDark == dark) {
            (cached.parent as? ViewGroup)?.removeView(cached)
            return cached
        }
        val panel = col()
        panel.gravity = Gravity.CENTER_HORIZONTAL
        panel.background = shape(surfaceLow, 16)
        pad(panel, 16, 16, 16, 48)
        val illustration = LottieAnimationView(this)
        illustration.setAnimation("reference_dragon.json")
        illustration.repeatCount = LottieDrawable.INFINITE
        illustration.contentDescription = "暂无账单插画"
        panel.addView(illustration, LinearLayout.LayoutParams(dp(200f), dp(200f)))
        illustration.playAnimation()
        val message = label("当前没有数据，快去添加一笔吧~", 13, muted, false)
        message.gravity = Gravity.CENTER
        pad(message, 0, 24, 0, 0)
        panel.addView(message, LinearLayout.LayoutParams(-1, -2))
        cachedEmptyDark = dark
        cachedEmptyCard = panel
        return panel
    }

    private fun homeBudgetCard(db: Ledger, month: Calendar, spent: BigDecimal): View? {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val key = SimpleDateFormat("yyyy-MM", Locale.CHINA).format(month.time)
        var homeBudgets: List<BudgetStore.Budget> = emptyList()
        var allBudgets: List<BudgetStore.Budget> = emptyList()
        var categoryMap: Map<String, CategoryStore.Category> = HashMap()
        var readFailed = false
        try {
            val wdb = db.writableDatabase
            BudgetRollover.applyIfNeeded(this, wdb, key)
            homeBudgets = BudgetStore.listHomeBudgets(wdb, key)
            allBudgets = BudgetStore.list(wdb, key)
            categoryMap = CategoryStore.byId(wdb)
        } catch (_: Exception) {
            readFailed = true
        }

        var legacyBudget: BigDecimal? = null
        try {
            db.readableDatabase.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", arrayOf(key)).use { c ->
                if (c.moveToFirst()) legacyBudget = BigDecimal(c.getString(0))
            }
        } catch (_: Exception) {
        }

        val showMoreFooter = !HomeCustomization.isHideBudgetMore(this)
        val openBudgetList = Runnable { startActivity(Intent(this, BudgetsActivity::class.java).putExtra("month", key)) }

        if (readFailed) {
            val container = row()
            container.minimumHeight = dp(60f)
            container.background = segmentedShape(surfaceLow, 3)
            pad(container, 16, 12, 16, 12)
            container.addView(
                buildBudgetCircleIcon(R.drawable.reference_ic_default_budget, if (dark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt(), dark),
                LinearLayout.LayoutParams(dp(28f), dp(28f))
            )
            val info = col()
            val ip = LinearLayout.LayoutParams(0, -2, 1f)
            ip.leftMargin = dp(12f)
            container.addView(info, ip)
            val headline = row()
            headline.addView(label(if (monthShift == 0) "本月预算" else "$key 预算", 14, text, false), LinearLayout.LayoutParams(0, -2, 1f))
            headline.addView(label("读取预算失败", 12, muted, false))
            info.addView(headline)
            container.setOnClickListener { openBudgetList.run() }
            return container
        }

        if (homeBudgets.isNotEmpty()) {
            val panel = col()
            val totalCards = homeBudgets.size + (if (showMoreFooter) 1 else 0)
            for (i in homeBudgets.indices) {
                val b = homeBudgets[i]
                val segMode = if (totalCards == 1) 3 else if (i == 0) 0 else if (i == totalCards - 1) 2 else 1
                panel.addView(buildHomeBudgetItem(b, key, segMode, dark, categoryMap, openBudgetList))
                if (i < totalCards - 1) gap(panel, 2)
            }
            if (showMoreFooter) panel.addView(buildHomeBudgetMoreFooter(openBudgetList), LinearLayout.LayoutParams(-1, dp(48f)))
            return panel
        }

        val legacy = legacyBudget
        if (legacy != null) {
            val panel = col()
            val container = row()
            container.minimumHeight = dp(60f)
            container.background = segmentedShape(surfaceLow, if (showMoreFooter) 0 else 3)
            pad(container, 16, 12, 16, 12)
            container.addView(
                buildBudgetCircleIcon(R.drawable.reference_ic_default_budget, if (dark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt(), dark),
                LinearLayout.LayoutParams(dp(28f), dp(28f))
            )
            val info = col()
            val ip = LinearLayout.LayoutParams(0, -2, 1f)
            ip.leftMargin = dp(12f)
            container.addView(info, ip)
            val headline = row()
            headline.addView(label(if (monthShift == 0) "本月预算" else "$key 预算", 14, text, false), LinearLayout.LayoutParams(0, -2, 1f))
            headline.addView(label("剩余 " + money(legacy.subtract(spent)), 12, muted, false))
            info.addView(headline)
            val permille = if (legacy.signum() <= 0) {
                if (spent.signum() > 0) 1000 else 0
            } else if (spent >= legacy) {
                1000
            } else {
                spent.multiply(BigDecimal("1000")).divide(legacy, 0, RoundingMode.HALF_UP).intValueExact()
            }
            val bar = BudgetProgressView(this, outline, accent, text)
            val mr = BudgetStore.resolvePeriod(key, BudgetStore.PERIOD_MONTH, "", "")
            bar.setValues(permille, mr.paceFraction(LocalDate.now()))
            val bp = LinearLayout.LayoutParams(-1, dp(10f))
            bp.topMargin = dp(4f)
            info.addView(bar, bp)
            container.setOnClickListener { openBudgetList.run() }
            container.setOnLongClickListener {
                openBudgetList.run()
                true
            }
            panel.addView(container)
            if (showMoreFooter) {
                gap(panel, 2)
                panel.addView(buildHomeBudgetMoreFooter(openBudgetList), LinearLayout.LayoutParams(-1, dp(48f)))
            }
            return panel
        }

        val emptyCard = col()
        emptyCard.minimumHeight = dp(60f)
        emptyCard.gravity = Gravity.CENTER
        emptyCard.background = segmentedShape(surfaceLow, 3)
        pad(emptyCard, 16, 14, 16, 14)
        val emptyTitle = label("暂无显示在首页的预算或目标", 14, muted, false)
        emptyTitle.gravity = Gravity.CENTER
        emptyCard.addView(emptyTitle)
        val subHint = if (allBudgets.isNotEmpty()) "已有 ${allBudgets.size} 项预算与目标 · 点击进入管理" else "点击设置本月预算与目标"
        val emptySub = label(subHint, 12, muted, false)
        emptySub.gravity = Gravity.CENTER
        pad(emptySub, 0, 3, 0, 0)
        emptyCard.addView(emptySub)
        emptyCard.setOnClickListener { openBudgetList.run() }
        return emptyCard
    }

    private fun buildBudgetCircleIcon(iconRes: Int, tintColor: Int, dark: Boolean): ImageView {
        val icon = ImageView(this)
        icon.setImageResource(iconRes)
        icon.imageTintList = ColorStateList.valueOf(tintColor)
        val iconBg = Color.argb(if (dark) 48 else 34, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor))
        icon.background = shape(iconBg, 28)
        pad(icon, 5, 5, 5, 5)
        return icon
    }

    private fun buildHomeBudgetItem(
        b: BudgetStore.Budget,
        monthKey: String,
        segMode: Int,
        dark: Boolean,
        categoryMap: Map<String, CategoryStore.Category>,
        openBudgetList: Runnable
    ): View {
        val container = row()
        container.minimumHeight = dp(60f)
        container.background = segmentedShape(surfaceLow, segMode)
        pad(container, 16, 12, 16, 12)
        val defaultTint = if (BudgetStore.KIND_INCOME == b.kind) {
            if (dark) 0xFF4DDAC8.toInt() else 0xFF006A60.toInt()
        } else if (BudgetStore.KIND_EXPENSES == b.kind) {
            if (dark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt()
        } else {
            accent
        }
        val tintColor = if (b.iconColor != 0) b.iconColor else defaultTint
        val iconRes = BudgetUiKit.resolveIconRes(categoryMap, b.iconKey, b.category, b.kind)
        container.addView(buildBudgetCircleIcon(iconRes, tintColor, dark), LinearLayout.LayoutParams(dp(28f), dp(28f)))

        val info = col()
        val ip = LinearLayout.LayoutParams(0, -2, 1f)
        ip.leftMargin = dp(12f)
        container.addView(info, ip)

        val headline = row()
        val titleView = label(b.name, 14, text, false)
        titleView.setSingleLine(true)
        titleView.ellipsize = TextUtils.TruncateAt.END
        headline.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))

        val rem = b.remaining()
        val statusText: String
        var statusColor = muted
        if (BudgetStore.KIND_EXPENSES == b.kind) {
            statusText = (if (b.overspent()) "超支 ¥" else "剩余 ¥") + BudgetUiKit.money(rem.abs())
            if (b.overspent()) statusColor = if (dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
        } else {
            statusText = if (b.reached()) "已达成 +¥" + BudgetUiKit.money(b.actual().subtract(b.goal())) else "还差 ¥" + BudgetUiKit.money(rem.abs())
            if (b.reached()) statusColor = if (dark) 0xFF5DD4B1.toInt() else 0xFF0D7A5F.toInt()
        }
        val statusView = label(statusText, 12, statusColor, b.overspent() || b.reached())
        val slp = LinearLayout.LayoutParams(-2, -2)
        slp.leftMargin = dp(8f)
        headline.addView(statusView, slp)
        info.addView(headline)

        val fill = if (b.overspent()) {
            if (dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
        } else if (b.reached()) {
            if (dark) 0xFF5DD4B1.toInt() else 0xFF0D7A5F.toInt()
        } else if (b.iconColor != 0) {
            b.iconColor
        } else {
            accent
        }
        val bar = BudgetProgressView(this, outline, fill, text)
        val range = b.periodRange()
        val today = LocalDate.now()
        bar.setValues(b.progressPermille(), range.paceFraction(today))
        val bp = LinearLayout.LayoutParams(-1, dp(10f))
        bp.topMargin = dp(4f)
        info.addView(bar, bp)

        val bottom = row()
        val actualPrefix = if (BudgetStore.KIND_EXPENSES == b.kind) "已用 " else if (BudgetStore.KIND_INCOME == b.kind) "已收 " else "结余 "
        val actualView = label(actualPrefix + BudgetUiKit.signedYuan(b.actual()) + " / " + BudgetUiKit.signedYuan(b.goal()), 11, muted, false)
        actualView.setSingleLine(true)
        actualView.ellipsize = TextUtils.TruncateAt.END
        bottom.addView(actualView, LinearLayout.LayoutParams(0, -2, 1f))
        val remDays = range.remainingDaysFrom(today)
        val dailyText = if (remDays <= 0) "周期已结束" else "剩余日均 " + BudgetUiKit.signedYuan(b.remainingDailyAvg(today).max(BigDecimal.ZERO))
        bottom.addView(label(dailyText, 11, muted, false))
        val blp = LinearLayout.LayoutParams(-1, -2)
        blp.topMargin = dp(4f)
        info.addView(bottom, blp)

        container.setOnClickListener {
            startActivity(Intent(this, BudgetsActivity::class.java).putExtra("month", monthKey).putExtra("budget_id", b.id))
        }
        container.setOnLongClickListener {
            openBudgetList.run()
            true
        }
        return container
    }

    private fun buildHomeBudgetMoreFooter(openBudgetList: Runnable): View {
        val more = label("更多预算  ›", 14, muted, false)
        more.gravity = Gravity.CENTER
        more.background = segmentedShape(surfaceLow, 2)
        more.setOnClickListener { openBudgetList.run() }
        return more
    }

    private fun gapHorizontal(l: LinearLayout, w: Int) {
        l.addView(View(this), LinearLayout.LayoutParams(dp(w.toFloat()), 1))
    }

    private fun smallButton(textValue: String, r: Runnable): TextView {
        val t = label(textValue, 14, accent, true)
        pad(t, 20, 12, 20, 12)
        t.background = shape(accentSoft, 22)
        t.setOnClickListener { r.run() }
        val p = LinearLayout.LayoutParams(-2, -2)
        p.setMargins(dp(5f), 0, dp(5f), 0)
        t.layoutParams = p
        return t
    }

    private fun billDetail(bill: JSONObject) {
        BillDetailSheet.show(this, bill, { confirmBillDeletion(bill, true) }, { show() })
    }

    private fun confirmBillDeletion(bill: JSONObject, reopenDetailOnCancel: Boolean) {
        val id = bill.optString("billId")
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("删除这笔账单？")
            .setMessage(
                date(bill.optLong("transactionTime")) + " · ¥" + bill.optString("amount") +
                    "\n删除后可在设置中的账单回收站恢复。" + AccountPosting.removalMessage(bill)
            )
        if (reopenDetailOnCancel) {
            builder.setNegativeButton("取消") { _, _ -> billDetail(bill) }
        } else {
            builder.setNegativeButton("取消", null)
        }
        builder.setPositiveButton("删除") { _, _ ->
            val db = Ledger(this)
            try {
                val previousScrollY = mainScroll?.scrollY ?: 0
                val previousPage = page
                val deleted = BillRecycleBin.moveToTrash(this, id, bill)
                show()
                val refreshedScroll = mainScroll
                if (refreshedScroll != null) {
                    refreshedScroll.viewTreeObserver.addOnGlobalLayoutListener(
                        object : ViewTreeObserver.OnGlobalLayoutListener {
                            override fun onGlobalLayout() {
                                refreshedScroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                                if (mainScroll === refreshedScroll && page == previousPage) {
                                    refreshedScroll.scrollTo(0, previousScrollY)
                                }
                            }
                        }
                    )
                }
                if (deleted) {
                    Toast.makeText(this, "账单已删除", Toast.LENGTH_SHORT).show()
                } else {
                    notice("账单不存在，或有关联退款及账单；请先处理退款或解除关联。")
                }
            } catch (_: SQLException) {
                notice("删除失败，请重试。")
            } finally {
                db.close()
            }
        }.show()
    }

    private fun money(n: BigDecimal): String = n.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun showStatistics() {
        val targetBody = body ?: return
        val current = Calendar.getInstance()
        current.set(Calendar.DAY_OF_MONTH, 1)
        current.set(Calendar.HOUR_OF_DAY, 0)
        current.set(Calendar.MINUTE, 0)
        current.set(Calendar.SECOND, 0)
        current.set(Calendar.MILLISECOND, 0)
        current.add(Calendar.MONTH, monthShift)
        val period = ReportPeriod(current)
        val days = current.getActualMaximum(Calendar.DAY_OF_MONTH)
        val expense = Statistics(days)
        val income = Statistics(days)
        val expenseMonths = Array(6) { BigDecimal.ZERO }
        val incomeMonths = Array(6) { BigDecimal.ZERO }
        val monthLabels = period.monthLabels()
        val activeBookId = BookStore.getActiveBookId(this)
        val db = Ledger(this)
        try {
            val categories = CategoryStore.byId(db.readableDatabase)
            db.readableDatabase.rawQuery(
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
                arrayOf(period.startMillis().toString(), period.endMillis().toString())
            ).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        if (!BookStore.billMatchesBook(bill, activeBookId)) continue
                        if (statsExcludeDuplicates && bill.optBoolean("isDuplicate")) continue
                        val direction = BillAccounting.direction(bill)
                        if (direction != "income" && direction != "expenses") continue
                        val value = BillAccounting.amount(bill)
                        val date = Calendar.getInstance()
                        date.timeInMillis = bill.getLong("transactionTime")
                        val index = period.index(date.timeInMillis)
                        if (index < 0 || index >= 6) continue
                        val months = if (direction == "income") incomeMonths else expenseMonths
                        months[index] = months[index].add(value)
                        if (index == 5) {
                            val code = bill.optString("category")
                            val cat = CategoryStore.displayName(categories, code)
                            (if (direction == "income") income else expense).add(date.get(Calendar.DAY_OF_MONTH), cat, value)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            db.close()
        }
        targetBody.addView(reportPanel(current, expense, expenseMonths, monthLabels, false))
        gap(targetBody, 12)
        targetBody.addView(reportPanel(current, income, incomeMonths, monthLabels, true))
        gap(targetBody, 12)
        val note = label(BillAccounting.POLICY_NOTE, 11, muted, false)
        pad(note, 8, 0, 8, 0)
        targetBody.addView(note)
    }

    private fun reportPanel(
        month: Calendar,
        stats: Statistics,
        months: Array<BigDecimal>,
        labels: Array<String>,
        incoming: Boolean
    ): View {
        val chartColor = if (incoming) 0xff0c8f85.toInt() else 0xffe55a42.toInt()
        val card = col()
        card.background = shape(surfaceLow, 16)
        val names = if (incoming) arrayOf("类别", "标签", "角色", "商家", "账户") else arrayOf("小类", "大类", "标签", "角色", "商家", "账户")
        val dimKeys = if (incoming) {
            arrayOf(ReportEngine.DIM_CATEGORY, ReportEngine.DIM_TAG, ReportEngine.DIM_MEMBER, ReportEngine.DIM_MERCHANT, ReportEngine.DIM_ACCOUNT)
        } else {
            arrayOf(ReportEngine.DIM_CATEGORY, ReportEngine.DIM_PARENT_CATEGORY, ReportEngine.DIM_TAG, ReportEngine.DIM_MEMBER, ReportEngine.DIM_MERCHANT, ReportEngine.DIM_ACCOUNT)
        }
        val tabTextViews = arrayOfNulls<TextView>(names.size)
        val tabIndicators = arrayOfNulls<View>(names.size)
        val summary = row()
        pad(summary, 16, 0, 16, 0)
        val monthRange = ReportEngine.periodRange(ReportEngine.PERIOD_MONTH, month.timeInMillis)
        val reportMode = if (incoming) ReportEngine.MODE_INCOME else ReportEngine.MODE_EXPENSE
        val selectedIndex = intArrayOf(0)
        val renderSummary = Runnable {
            summary.removeAllViews()
            val dimKey = dimKeys[selectedIndex[0]]
            val activeStats = if (selectedIndex[0] == 0) {
                stats
            } else {
                ReportEngine.generate(this, dimKey, ReportEngine.PERIOD_MONTH, reportMode, monthRange[0], monthRange[1]).toStatistics()
            }
            val ring = ReportChart(this, activeStats, chartColor, text, if (incoming) "总收入" else "总支出")
            ring.setSelection { idx ->
                val list = activeStats.sorted()
                if (idx < list.size) {
                    statsDirection = reportMode
                    if (ReportEngine.DIM_CATEGORY == dimKey) {
                        openDrill(month, 0, list[idx].key)
                    } else {
                        ReportListActivity.start(this, monthRange[0], monthRange[1], reportMode)
                    }
                }
            }
            summary.addView(ring, LinearLayout.LayoutParams(dp(120f), dp(120f)))
            val legend = col()
            pad(legend, 24, 0, 0, 0)
            val entries = activeStats.sorted()
            if (entries.isEmpty()) {
                legend.addView(label(if (incoming) "暂无收入数据" else "暂无支出数据", 13, muted, false))
            } else {
                for (i in 0 until Math.min(entries.size, 4)) {
                    val entry = entries[i]
                    val line = label(entry.key + "  " + money(entry.value), 12, text, false)
                    line.setSingleLine(true)
                    line.ellipsize = TextUtils.TruncateAt.END
                    line.setPadding(0, dp(3f), 0, dp(3f))
                    line.setOnClickListener {
                        statsDirection = reportMode
                        if (ReportEngine.DIM_CATEGORY == dimKey) {
                            openDrill(month, 0, entry.key)
                        } else {
                            ReportListActivity.start(this, monthRange[0], monthRange[1], reportMode)
                        }
                    }
                    legend.addView(line)
                }
            }
            summary.addView(legend, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val tabs = row()
        for (i in names.indices) {
            val index = i
            val column = col()
            column.gravity = Gravity.CENTER
            val name = label(names[i], 13, if (i == 0) accent else text, i == 0)
            name.gravity = Gravity.CENTER
            tabTextViews[i] = name
            column.addView(name, LinearLayout.LayoutParams(-1, dp(35f)))
            val indicator = View(this)
            indicator.background = shape(if (i == 0) accent else Color.TRANSPARENT, 4)
            tabIndicators[i] = indicator
            column.addView(indicator, LinearLayout.LayoutParams(dp(24f), dp(3f)))
            column.setOnClickListener {
                if (selectedIndex[0] == index && index == 0) {
                    statsDirection = reportMode
                    chooseStatsCategory(month, stats)
                    return@setOnClickListener
                }
                selectedIndex[0] = index
                for (j in names.indices) {
                    val active = j == index
                    tabTextViews[j]?.setTextColor(if (active) accent else text)
                    tabTextViews[j]?.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
                    tabIndicators[j]?.background = shape(if (active) accent else Color.TRANSPARENT, 4)
                }
                renderSummary.run()
            }
            tabs.addView(column, LinearLayout.LayoutParams(0, dp(40f), 1f))
        }
        card.addView(tabs)
        renderSummary.run()
        card.addView(summary, LinearLayout.LayoutParams(-1, dp(160f)))
        val line1 = View(this)
        line1.setBackgroundColor(outline)
        val sep = LinearLayout.LayoutParams(-1, dp(1f))
        sep.setMargins(dp(16f), 0, dp(16f), 0)
        card.addView(line1, sep)
        val heading = label(if (incoming) "逐月收入" else "逐月支出", 14, text, false)
        pad(heading, 16, 16, 16, 0)
        card.addView(heading)
        val trend = ReportChart(this, months, labels, chartColor, muted)
        trend.setSelection { index ->
            val chosen = month.clone() as Calendar
            chosen.add(Calendar.MONTH, index - 5)
            statsDirection = if (incoming) "income" else "expenses"
            openDrill(chosen, 0, "")
        }
        val tp = LinearLayout.LayoutParams(-1, dp(160f))
        tp.setMargins(dp(16f), 0, dp(16f), 0)
        card.addView(trend, tp)
        val line2 = View(this)
        line2.setBackgroundColor(outline)
        val sep2 = LinearLayout.LayoutParams(-1, dp(1f))
        sep2.setMargins(dp(16f), 0, dp(16f), 0)
        card.addView(line2, sep2)
        val footerRow = row()
        footerRow.minimumHeight = dp(60f)
        pad(footerRow, 16, 14, 16, 14)
        val summaryClick = row()
        summaryClick.gravity = Gravity.CENTER_VERTICAL
        val dot = View(this)
        dot.background = shape(chartColor, 4)
        val dpDot = LinearLayout.LayoutParams(dp(8f), dp(8f))
        dpDot.rightMargin = dp(8f)
        summaryClick.addView(dot, dpDot)
        val summaryText = if (stats.count == 0) {
            "暂无" + (if (incoming) "收入" else "支出") + "数据"
        } else {
            (if (incoming) "收入 " else "支出 ") + money(stats.total) + " · " + stats.count + " 笔"
        }
        val footer = label(summaryText, 13, text, false)
        footer.maxLines = 2
        footer.ellipsize = TextUtils.TruncateAt.END
        summaryClick.addView(footer, LinearLayout.LayoutParams(0, -2, 1f))
        summaryClick.setOnClickListener {
            statsDirection = if (incoming) "income" else "expenses"
            chooseStatsDay(month, stats)
        }
        footerRow.addView(summaryClick, LinearLayout.LayoutParams(0, -2, 1f))
        val detailLink = label("排行与日收支差详情 ›", 12, muted, false)
        pad(detailLink, 8, 4, 0, 4)
        detailLink.setOnClickListener { ReportListActivity.start(this, monthRange[0], monthRange[1], reportMode) }
        footerRow.addView(detailLink, LinearLayout.LayoutParams(-2, -2))
        card.addView(footerRow)
        return card
    }

    private fun monthNavigation(current: Calendar): LinearLayout {
        val period = row()
        val buttonSize = dp(56f)
        period.addView(monthArrow(-1), LinearLayout.LayoutParams(buttonSize, buttonSize))
        val selectedMonth = SimpleDateFormat("yyyy年 M月", Locale.CHINA).format(current.time)
        val month = label("$selectedMonth ▾", 17, text, true)
        month.gravity = Gravity.CENTER
        month.minHeight = dp(48f)
        month.contentDescription = "选择年月"
        month.setOnClickListener { chooseMonth(current) }
        period.addView(month, LinearLayout.LayoutParams(0, -2, 1f))
        period.addView(monthArrow(1), LinearLayout.LayoutParams(buttonSize, buttonSize))
        return period
    }

    private fun monthArrow(direction: Int): AppCompatImageButton {
        val button = object : AppCompatImageButton(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val chevron = Path()
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val x = width / 2f
                val y = height / 2f
                paint.color = accent
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(3f).toFloat()
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                chevron.reset()
                chevron.moveTo(x - direction * dp(5f), y - dp(10f))
                chevron.lineTo(x + direction * dp(5f), y)
                chevron.lineTo(x - direction * dp(5f), y + dp(10f))
                canvas.drawPath(chevron, paint)
            }
        }
        val ripple = (accent and 0x00ffffff) or 0x33000000
        button.background = RippleDrawable(ColorStateList.valueOf(ripple), shape(accentSoft, 28), null)
        button.contentDescription = if (direction < 0) "上个月" else "下个月"
        button.setOnClickListener {
            monthShift += direction
            offset = 0
            show()
        }
        return button
    }

    private fun chooseMonth(current: Calendar) {
        val pickers = row()
        pickers.gravity = Gravity.CENTER
        val year = NumberPicker(this)
        val month = NumberPicker(this)
        year.minValue = 1900
        year.maxValue = 2100
        year.wrapSelectorWheel = false
        year.value = Math.max(1900, Math.min(2100, current.get(Calendar.YEAR)))
        month.minValue = 1
        month.maxValue = 12
        month.wrapSelectorWheel = false
        month.value = current.get(Calendar.MONTH) + 1
        year.contentDescription = "年份"
        month.contentDescription = "月份"
        pickers.addView(year, LinearLayout.LayoutParams(dp(100f), -2))
        pickers.addView(label("年", 15, text, false))
        pickers.addView(month, LinearLayout.LayoutParams(dp(85f), -2))
        pickers.addView(label("月", 15, text, false))
        MaterialAlertDialogBuilder(this)
            .setTitle("选择年月")
            .setView(pickers)
            .setPositiveButton("确定") { _, _ ->
                year.clearFocus()
                month.clearFocus()
                val now = Calendar.getInstance()
                val nextShift = (year.value - now.get(Calendar.YEAR)) * 12 + (month.value - 1 - now.get(Calendar.MONTH))
                val delta = Integer.compare(nextShift, monthShift)
                monthShift = nextShift
                offset = 0
                tabDirty[TAB_HOME] = true
                tabDirty[TAB_REPORT] = true
                viewPager?.let { renderTab(it.currentItem, delta) }
                viewPager?.post { prewarmDirtyTabs() }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun chooseStatsDay(month: Calendar, stats: Statistics) {
        val items = Array(stats.daily.size) { i -> (i + 1).toString() + "日  ·  ¥" + money(stats.daily[i]) }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择日期查看账单")
            .setItems(items) { _, index -> openDrill(month, index + 1, "") }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun chooseStatsCategory(month: Calendar, stats: Statistics) {
        val list = stats.sorted()
        if (list.isEmpty()) {
            notice("当月没有可统计的分类。")
            return
        }
        val items = Array(list.size) { i -> list[i].key + "  ·  ¥" + money(list[i].value) }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择分类查看账单")
            .setItems(items) { _, index -> openDrill(month, 0, list[index].key) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openDrill(month: Calendar, day: Int, category: String) {
        drillYear = month.get(Calendar.YEAR)
        drillMonth = month.get(Calendar.MONTH)
        drillDay = day
        drillCategory = category
        drillDirection = statsDirection
        drillSkipDuplicate = statsExcludeDuplicates
        drillApplyBillFilter = false
        drillReturnPage = 4
        renderDrillPage(true)
    }

    override fun onBackPressed() {
        if (!handleBackNavigation()) super.onBackPressed()
    }

    private fun handleBackNavigation(): Boolean {
        drawer?.let {
            if (it.isDrawerOpen(GravityCompat.START)) {
                it.closeDrawer(GravityCompat.START)
                return true
            }
        }
        if (page == 5) {
            dismissDrillPage()
            return true
        }
        if (viewPager != null && viewPager?.currentItem != TAB_HOME) {
            navigateBottom(AppBottomNavigation.HOME)
            nav?.selectSilently(AppBottomNavigation.HOME)
            return true
        }
        return false
    }

    private fun showDrillBills() {
        val targetBody = body ?: return
        val start = Calendar.getInstance()
        start.clear()
        start.set(drillYear, drillMonth, if (drillDay > 0) drillDay else 1, 0, 0, 0)
        val end = start.clone() as Calendar
        end.add(if (drillDay > 0) Calendar.DAY_OF_MONTH else Calendar.MONTH, 1)
        val period = SimpleDateFormat(if (drillDay > 0) "yyyy年 M月 d日" else "yyyy年 M月", Locale.CHINA).format(start.time)
        val title = if (drillDay > 0) "$period 账单" else "${drillCategory}账单"
        val back = row()
        val b = label(if (drillReturnPage == 0) "‹  返回账单" else "‹  返回统计", 15, accent, true)
        pad(b, 0, 0, 20, 8)
        b.setOnClickListener { dismissDrillPage() }
        back.addView(b)
        targetBody.addView(back)
        header(
            title,
            period + " · " + (if ("all" == drillDirection) "收支" else if ("income" == drillDirection) "收入" else "支出") +
                (if (drillSkipDuplicate) " · 不含疑似重复" else " · 含疑似重复")
        )
        val activeBookId = BookStore.getActiveBookId(this)
        val entries = ArrayList<JSONObject>()
        val categories: Map<String, CategoryStore.Category>
        var sum = BigDecimal.ZERO
        var drillIncome = BigDecimal.ZERO
        var drillExpense = BigDecimal.ZERO
        val db = Ledger(this)
        try {
            categories = CategoryStore.byId(db.readableDatabase)
            db.readableDatabase.rawQuery(
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",
                arrayOf(start.timeInMillis.toString(), end.timeInMillis.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    try {
                        val item = JSONObject(c.getString(0))
                        if (!BookStore.billMatchesBook(item, activeBookId)) continue
                        if (("all" != drillDirection && drillDirection != BillAccounting.direction(item)) ||
                            (drillSkipDuplicate && item.optBoolean("isDuplicate")) ||
                            (drillApplyBillFilter && !billMatches(item))
                        ) {
                            continue
                        }
                        val code = item.optString("category")
                        val name = CategoryStore.displayName(categories, code)
                        if (drillCategory.isNotEmpty() && drillCategory != name) continue
                        val amount = BillAccounting.amount(item)
                        entries.add(item)
                        if ("transfer" != BillAccounting.direction(item)) sum = sum.add(amount)
                        drillIncome = drillIncome.add(BillAccounting.income(item))
                        drillExpense = drillExpense.add(BillAccounting.expense(item))
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            db.close()
        }
        val total = col()
        pad(total, 18, 14, 18, 14)
        total.background = shape(accentSoft, 20)
        total.addView(label("共 ${entries.size} 笔", 13, text, false))
        gap(total, 3)
        total.addView(
            label(
                if ("all" == drillDirection) "收入 ¥" + money(drillIncome) + "   支出 ¥" + money(drillExpense) else "¥" + money(sum),
                if ("all" == drillDirection) 16 else 23,
                text,
                true
            )
        )
        targetBody.addView(total)
        gap(targetBody, 16)
        var previous = ""
        for (i in entries.indices) {
            val item = entries[i]
            val time = item.optLong("transactionTime")
            val current = day(time)
            if (drillDay == 0 && current != previous) {
                val heading = label(current, 13, muted, true)
                pad(heading, 2, 8, 0, 8)
                targetBody.addView(heading)
                previous = current
            }
            val code = item.optString("category")
            val name = CategoryStore.displayName(categories, code)
            var who = item.optString("merchant_name")
            if (who.isEmpty()) who = item.optString("product_name")
            if (who.isEmpty()) who = name
            if (BillAccounting.refund(item)) who = "退款 · $who"
            val source = item.optString("paymentSource")
            val subtitle = date(time) + " · " + name + (if (source.isEmpty()) "" else " · $source") +
                (if (item.optBoolean("isDuplicate")) " · 疑似重复" else "")
            val amount = (if ("transfer" == item.optString("transactionType")) "↔" else if ("income" == item.optString("transactionType")) "+" else "−") +
                "¥" + item.optString("amount")
            targetBody.addView(SwipeDeleteRow(this, action("$who  $amount", subtitle) { billDetail(item) }) { confirmBillDeletion(item, false) })
            gap(targetBody, 6)
        }
        if (entries.isEmpty()) targetBody.addView(label("当前条件下没有账单。", 14, muted, false))
    }

    private fun billMatches(b: JSONObject): Boolean {
        val dir = BillAccounting.direction(b)
        if (billDirection == "支出" && dir != "expenses") return false
        if (billDirection == "收入" && dir != "income") return false
        if (billDirection == "转账" && dir != "transfer") return false
        if (duplicateOnly && !b.optBoolean("isDuplicate")) return false
        return billSearch.isEmpty() ||
            b.toString().lowercase(Locale.ROOT).contains(billSearch.lowercase(Locale.ROOT)) ||
            TransferDetails.matchesAccountNames(this, b, billSearch)
    }

    private fun billFilter() {
        val box = col()
        pad(box, 20, 0, 20, 0)
        val query = EditText(this)
        query.setSingleLine(true)
        query.hint = "搜索商户、账户、分类或备注"
        query.setText(billSearch)
        box.addView(query)
        val dir = Spinner(this)
        val options = arrayOf("全部", "支出", "收入", "转账")
        dir.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, options)
        dir.setSelection(options.indexOf(billDirection))
        box.addView(dir)
        val dup = CheckBox(this)
        dup.text = "只看疑似重复"
        dup.isChecked = duplicateOnly
        box.addView(dup)
        MaterialAlertDialogBuilder(this)
            .setTitle("筛选当月账单")
            .setView(box)
            .setPositiveButton("应用") { _, _ ->
                billSearch = query.text.toString().trim()
                billDirection = options[dir.selectedItemPosition]
                duplicateOnly = dup.isChecked
                offset = 0
                tabDirty[TAB_HOME] = true
                renderTab(TAB_HOME, 0)
            }
            .setNeutralButton("清除") { _, _ ->
                billSearch = ""
                billDirection = "全部"
                duplicateOnly = false
                offset = 0
                tabDirty[TAB_HOME] = true
                renderTab(TAB_HOME, 0)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openFile(request: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        startActivityForResult(i, request)
    }

    private fun manageCategoryRules() {
        val sources = ArrayList<String>()
        val merchants = ArrayList<String>()
        val directions = ArrayList<String>()
        val labels = ArrayList<String>()
        val db = Ledger(this)
        try {
            val rdb = db.readableDatabase
            val catMap = CategoryStore.byId(rdb)
            rdb.rawQuery("SELECT source,merchant,direction,category FROM category_rules ORDER BY source,merchant", null).use { c ->
                while (c.moveToNext()) {
                    val source = c.getString(0)
                    val merchant = c.getString(1)
                    val direction = c.getString(2)
                    sources.add(source)
                    merchants.add(merchant)
                    directions.add(direction)
                    labels.add(source + " · " + merchant + " · " + (if ("income" == direction) "收入" else "支出") + " → " + CategoryStore.displayName(catMap, c.getString(3)))
                }
            }
        } finally {
            db.close()
        }
        if (labels.isEmpty()) {
            notice("还没有保存商户分类规则。确认识别账单时可勾选“记住此商户的分类”。")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("商户分类规则")
            .setItems(labels.toTypedArray()) { _, index ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("删除此规则？")
                    .setMessage(labels[index] + "\n删除后不再自动套用此规则，已有账单不会改变。")
                    .setPositiveButton("删除") { _, _ ->
                        val delDb = Ledger(this)
                        try {
                            delDb.writableDatabase.delete(
                                "category_rules",
                                "source=? AND merchant=? AND direction=?",
                                arrayOf(sources[index], merchants[index], directions[index])
                            )
                        } finally {
                            delDb.close()
                        }
                        notice("规则已删除。")
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun addCategory() {
        SettingsActivity.start(this, SettingsActivity.PAGE_CATEGORIES)
    }

    private fun memoryMatches(m: JSONObject): Boolean {
        if (memorySearch.isNotEmpty() && !m.toString().lowercase(Locale.ROOT).contains(memorySearch.lowercase(Locale.ROOT))) {
            return false
        }
        if (memoryCollection.isEmpty()) return true
        val ids = m.optJSONArray("collectionIds")
        if (ids != null) {
            for (i in 0 until ids.length()) {
                if (memoryCollection == ids.optString(i)) return true
            }
        }
        return false
    }

    private fun showMemories() {
        val targetBody = body ?: return
        header("记忆", "浏览已导入的文字、合集和附件")
        val tools = row()
        tools.addView(
            smallButton("搜索") {
                val q = EditText(this)
                q.setSingleLine(true)
                q.hint = "标题、内容或来源"
                q.setText(memorySearch)
                MaterialAlertDialogBuilder(this)
                    .setTitle("搜索记忆")
                    .setView(q)
                    .setPositiveButton("搜索") { _, _ ->
                        memorySearch = q.text.toString().trim()
                        memoryOffset = 0
                        show()
                    }
                    .setNeutralButton("清除") { _, _ ->
                        memorySearch = ""
                        memoryOffset = 0
                        show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        )
        tools.addView(smallButton("合集") { chooseMemoryCollection() })
        targetBody.addView(tools)
        gap(targetBody, 12)
        val list = ArrayList<JSONObject>()
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery("SELECT raw FROM memories ORDER BY created_time DESC, id", null).use { c ->
                while (c.moveToNext()) {
                    try {
                        val m = JSONObject(c.getString(0))
                        if (memoryMatches(m)) list.add(m)
                    } catch (_: JSONException) {
                    }
                }
            }
        } finally {
            db.close()
        }
        targetBody.addView(
            label(
                "记忆 · " + list.size + " 条" + (if (memorySearch.isEmpty()) "" else " · 搜索中") + (if (memoryCollection.isEmpty()) "" else " · 已选合集"),
                17,
                text,
                true
            )
        )
        gap(targetBody, 10)
        val end = Math.min(list.size, memoryOffset + PAGE_SIZE)
        for (i in memoryOffset until end) {
            val m = list[i]
            var title = m.optString("title")
            if (title.isEmpty()) title = "未命名记忆"
            var summary = m.optString("summary")
            if (summary.isEmpty()) summary = m.optString("dataText")
            summary = summary.replace("\n", " ")
            if (summary.length > 90) summary = summary.substring(0, 90) + "…"
            val desc = date(m.optLong("createdTime")) + " · " + m.optString("appName") + "\n" + summary
            targetBody.addView(action(title, desc) { memoryDetail(m) })
            gap(targetBody, 8)
        }
        if (list.isEmpty()) targetBody.addView(label("没有匹配的记忆，可在数据管理中导入。", 14, muted, false))
        val paging = row()
        paging.gravity = Gravity.CENTER
        if (memoryOffset > 0) {
            paging.addView(
                smallButton("上一页") {
                    memoryOffset = Math.max(0, memoryOffset - PAGE_SIZE)
                    show()
                }
            )
        }
        if (end < list.size) {
            paging.addView(
                smallButton("下一页") {
                    memoryOffset += PAGE_SIZE
                    show()
                }
            )
        }
        targetBody.addView(paging)
    }

    private fun chooseMemoryCollection() {
        val ids = ArrayList<String>()
        val names = ArrayList<String>()
        ids.add("")
        names.add("全部记忆")
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery("SELECT id,raw FROM memory_collections ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    try {
                        val x = JSONObject(c.getString(1))
                        ids.add(c.getString(0))
                        val n = x.optString("collectionName")
                        names.add(if (n == "#bill_collection#") "账单合集" else n)
                    } catch (_: JSONException) {
                    }
                }
            }
        } finally {
            db.close()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择合集")
            .setItems(names.toTypedArray()) { _, w ->
                memoryCollection = ids[w]
                memoryOffset = 0
                show()
            }
            .show()
    }

    private fun memoryDetail(m: JSONObject) {
        val detail = col()
        pad(detail, 20, 0, 20, 12)
        detail.addView(label(date(m.optLong("createdTime")) + " · " + m.optString("appName"), 12, muted, false))
        val summary = m.optString("summary")
        var content = m.optString("dataTextCleanup")
        if (content.isEmpty()) content = m.optString("dataText")
        if (summary.isNotEmpty()) detail.addView(label(summary, 14, text, false))
        if (content.isNotEmpty() && content != summary) {
            gap(detail, 12)
            detail.addView(label(content, 14, text, false))
        }
        val attachments = LinkedHashSet<String>()
        val shot = m.optString("screenshot")
        val audio = m.optString("audioFile")
        if (shot.isNotEmpty()) attachments.add(shot)
        if (audio.isNotEmpty()) attachments.add(audio)
        val arr = m.optJSONArray("attachments")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i)
                if (a != null) {
                    var path = a.optString("path")
                    if (path.isEmpty()) path = a.optString("uri")
                    if (path.isNotEmpty()) attachments.add(path)
                }
            }
        }
        if (attachments.isNotEmpty()) {
            gap(detail, 14)
            detail.addView(label("附件", 16, text, true))
            var n = 0
            for (path in attachments) {
                n++
                detail.addView(action("打开附件 $n", null) { MemoryAttachments.open(this, path) })
                gap(detail, 4)
            }
        }
        val scroll = ScrollView(this)
        scroll.addView(detail)
        MaterialAlertDialogBuilder(this)
            .setTitle(m.optString("title", "记忆详情"))
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun categoryDisplay(db: Ledger, code: String): String =
        CategoryStore.displayName(CategoryStore.byId(db.readableDatabase), code)

    private fun showCapture() {
        val targetBody = body ?: return
        header("自动识别", "开启后识别的交易会先等待确认")
        targetBody.addView(action("支付页面识别", "识别微信、支付宝及购物应用的支付成功页面") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        gap(targetBody, 8)
        targetBody.addView(action("支付宝通知识别", "通过通知访问读取支付提醒") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        gap(targetBody, 8)
        targetBody.addView(
            action(
                "通知识别悬浮提示",
                if (Settings.canDrawOverlays(this)) "已允许在其他应用上显示" else "为支付宝通知启用悬浮显示权限"
            ) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    notice("无法打开悬浮窗设置，请在系统设置中为拾账允许显示在其他应用上层。")
                }
            }
        )
        gap(targetBody, 24)
        targetBody.addView(label("待确认", 19, text, true))
        gap(targetBody, 12)
        var count = 0
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery(
                "SELECT id,time,amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time_source FROM candidates ORDER BY observed_at DESC LIMIT 100",
                null
            ).use { c ->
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
                    val desc = date(time) + " · 建议分类：" + categoryDisplay(db, suggested) +
                        (if (merchant.isEmpty()) "" else " · $merchant") +
                        (if (duplicate.isEmpty()) "" else " · 疑似重复")
                    targetBody.addView(
                        action(source + "  " + (if ("income" == dir) "收入" else "支出") + " ¥" + amount, desc) {
                            confirmCandidate(id, amount, dir, status, source, merchant, suggested, reason, method, duplicate, timeSource, time)
                        }
                    )
                    gap(targetBody, 8)
                }
            }
        } finally {
            db.close()
        }
        if (count == 0) {
            val empty = col()
            pad(empty, 20, 22, 20, 22)
            empty.background = shape(surface, 20)
            empty.addView(label("暂无待确认记录", 15, text, true))
            gap(empty, 4)
            empty.addView(label("识别到交易后会显示在这里。", 13, muted, false))
            targetBody.addView(empty)
        }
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
        CandidateConfirmDialog.show(this, id, amount, direction, status, source, merchant, suggested, reason, method, duplicate, timeSource, time) { show() }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == CALENDAR) {
            if (result == RESULT_OK && data != null) {
                val nextShift = data.getIntExtra("monthShift", monthShift)
                if (nextShift != monthShift) {
                    monthShift = nextShift
                    offset = 0
                }
            }
            show()
        }
    }

    companion object {
        const val EXTRA_OPEN_CANDIDATE = "cn.localledger.app.OPEN_CANDIDATE"
        private const val CALENDAR = 15
        private const val PAGE_SIZE = 40
        private const val TAB_HOME = 0
        private const val TAB_ACCOUNT = 1
        private const val TAB_REPORT = 2
    }
}
