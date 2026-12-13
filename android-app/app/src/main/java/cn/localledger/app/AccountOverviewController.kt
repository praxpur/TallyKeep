package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Collections
import java.util.LinkedHashMap
import kotlin.math.roundToInt

/** Shared Account Overview UI & CRUD controller used by MainActivity ViewPager and AssetsActivity. */
internal class AccountOverviewController(
    private val activity: Activity,
    private val host: Host
) {
    internal interface Host {
        fun onOpenDrawer()
        fun onOpenAccountDetail(accountId: String)
        fun onOpenAccountManage()
        fun onOpenAccountChart()
        fun onOpenBudgetManagement()
        fun onAccountsMutated()
    }

    private class AmountBinding(
        val view: TextView,
        val value: BigDecimal,
        val prefix: String
    )

    private val collapsedGroups = HashSet<String>()
    private val amountBindings = ArrayList<AmountBinding>()

    private var root: LinearLayout? = null
    private var toolbar: LinearLayout? = null
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private var titleView: TextView? = null
    private lateinit var menuBtn: ImageView
    private lateinit var addBtn: ImageView
    private lateinit var chartBtn: ImageView
    private lateinit var budgetBtn: ImageView
    private lateinit var moreBtn: ImageView

    private var summaryNetView: TextView? = null
    private var summaryAssetsView: TextView? = null
    private var summaryLiabilitiesView: TextView? = null
    private var summaryEyeView: ImageView? = null
    private var netTotal = BigDecimal.ZERO
    private var grossAssets = BigDecimal.ZERO
    private var grossLiabilities = BigDecimal.ZERO
    private var baseCurrencyPrefix = ""

    private var ink = 0
    private var muted = 0
    private var bg = 0
    private var surface = 0
    private var accent = 0
    private var amountGreen = 0
    private var amountRed = 0
    var isHideAmounts: Boolean = false
        private set

    fun view(): View {
        root?.let { return it }
        resolvePalette()
        val r = col()
        root = r
        r.setBackgroundColor(bg)

        val tb = LinearLayout(activity)
        toolbar = tb
        tb.gravity = Gravity.CENTER_VERTICAL
        menuBtn = iconButton(R.drawable.reference_ic_action_menu, "打开侧栏") { host.onOpenDrawer() }
        tb.addView(menuBtn, LinearLayout.LayoutParams(dp(56), dp(56)))
        val tv = text("账户", 18, ink)
        titleView = tv
        tv.gravity = Gravity.CENTER_VERTICAL
        tv.setSingleLine(true)
        tv.ellipsize = TextUtils.TruncateAt.END
        tv.setPadding(dp(4), dp(8), dp(4), dp(8))
        tv.compoundDrawablePadding = dp(4)
        applyTitleDropdownIcon()
        tv.contentDescription = "切换账本"
        tv.setOnClickListener { BooksActivity.start(activity) }
        tb.addView(tv, LinearLayout.LayoutParams(-2, dp(56)))
        tb.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        addBtn = iconButton(R.drawable.account_ref_add, "新增账户") {
            showAccountDialog(activity, null) { afterMutation() }
        }
        tb.addView(addBtn, LinearLayout.LayoutParams(dp(48), dp(56)))
        chartBtn = iconButton(R.drawable.account_ref_chart, "资产报表") { host.onOpenAccountChart() }
        tb.addView(chartBtn, LinearLayout.LayoutParams(dp(48), dp(56)))
        budgetBtn = iconButton(R.drawable.account_ref_budget, "预算与周期") { host.onOpenBudgetManagement() }
        tb.addView(budgetBtn, LinearLayout.LayoutParams(dp(48), dp(56)))
        moreBtn = iconButton(R.drawable.account_ref_more, "更多选项") { accountMore() }
        tb.addView(moreBtn, LinearLayout.LayoutParams(dp(48), dp(56)))
        r.addView(tb, LinearLayout.LayoutParams(-1, dp(56)))

        scroll = ScrollView(activity)
        scroll.isFillViewport = true
        scroll.clipToPadding = false
        content = col()
        content.setPadding(dp(8), dp(8), dp(8), dp(16))
        scroll.addView(content)
        r.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        return r
    }

    fun setHideAmounts(hide: Boolean) {
        isHideAmounts = hide
        updateAmountTexts()
    }

    fun collapsedGroupsList(): ArrayList<String> {
        return ArrayList(collapsedGroups)
    }

    fun restoreCollapsedGroups(groups: List<String>?) {
        collapsedGroups.clear()
        if (groups != null) collapsedGroups.addAll(groups)
    }

    fun refresh() {
        if (root == null) view()
        resolvePalette()
        root?.setBackgroundColor(bg)
        titleView?.setTextColor(ink)
        applyTitleDropdownIcon()
        for (btn in arrayOf(menuBtn, addBtn, chartBtn, budgetBtn, moreBtn)) {
            btn.setColorFilter(muted)
        }

        amountBindings.clear()
        content.removeAllViews()

        val baseCurrency = CurrencyStore.getBaseCurrency(activity)
        baseCurrencyPrefix = if (CurrencyStore.DEFAULT_BASE_CURRENCY == baseCurrency) {
            ""
        } else {
            CurrencyStore.symbol(baseCurrency)
        }

        val rawGroups = LinkedHashMap<String, ArrayList<Array<String>>>()
        var total = BigDecimal.ZERO
        var assets = BigDecimal.ZERO
        var liabilities = BigDecimal.ZERO
        val expiryDescriptions = LinkedHashMap<String, String>()
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            initTables(db)
            AccountProfiles.ensure(db)
            CurrencyStore.ensure(db)
            val reservedMap = AccountBalances.reservedByAccount(db)
            expiryDescriptions.putAll(AccountExpiry.descriptions(db))
            val profileFlags = HashMap<String, BooleanArray>()
            val profileCurrencies = HashMap<String, String>()
            db.rawQuery("SELECT account_id,include_in_net,hidden,auto_hide_zero,currency FROM account_profiles", null).use { pc ->
                while (pc.moveToNext()) {
                    val accountId = pc.getString(0)
                    profileFlags[accountId] = booleanArrayOf(
                        pc.getInt(1) != 0,
                        pc.getInt(2) != 0,
                        pc.getInt(3) != 0
                    )
                    val currency = CurrencyStore.normalizeCode(pc.getString(4))
                    if (currency.isNotEmpty()) {
                        profileCurrencies[accountId] = currency
                    }
                }
            }
            db.rawQuery(
                "SELECT id,name,account_group,bank,icon,balance FROM asset_accounts ORDER BY sort_order,rowid", null
            ).use { c ->
                while (c.moveToNext()) {
                    val item = Array(8) { "" }
                    for (i in 0 until 6) item[i] = c.getString(i) ?: ""
                    val value: BigDecimal
                    val baseValue: BigDecimal
                    val accountCurrency = profileCurrencies[item[0]] ?: ""
                    try {
                        val base = MoneyValues.parse(item[5], true)
                        val reserved = reservedMap[item[0]]
                        value = if (reserved == null) base else base.subtract(reserved)
                        baseValue = CurrencyStore.convertToBase(db, value, accountCurrency) ?: value
                        item[5] = value.toPlainString()
                        item[6] = baseValue.toPlainString()
                        item[7] = accountCurrency
                    } catch (_: IllegalArgumentException) {
                        continue
                    }
                    val flags = profileFlags[item[0]]
                    val includeInNet = flags == null || flags[0]
                    val hidden = flags != null && flags[1]
                    val autoHideZero = flags != null && flags[2]
                    if (includeInNet) {
                        total = total.add(baseValue)
                        if (baseValue.signum() >= 0) assets = assets.add(baseValue)
                        else liabilities = liabilities.add(baseValue.abs())
                    }
                    if (hidden || (autoHideZero && value.signum() == 0)) {
                        continue
                    }
                    val groupName = if (item[2].trim().isEmpty()) "默认分组" else item[2]
                    item[2] = groupName
                    var list = rawGroups[groupName]
                    if (list == null) {
                        list = ArrayList()
                        rawGroups[groupName] = list
                    }
                    list.add(item)
                }
            }
        } finally {
            ledger.close()
        }

        val groups = LinkedHashMap<String, ArrayList<Array<String>>>()
        for (savedGroup in AccountSortActivity.readSavedGroupOrder(activity)) {
            val list = rawGroups.remove(savedGroup)
            if (list != null) {
                groups[savedGroup] = list
            }
        }
        groups.putAll(rawGroups)

        netTotal = total
        grossAssets = assets
        grossLiabilities = liabilities
        content.addView(accountSummaryCard())

        gap(content, 8)
        content.addView(budgetAndRecurringEntries())

        if (groups.isEmpty()) {
            gap(content, 12)
            content.addView(emptyAccountBox())
        }

        for ((group, list) in groups) {
            var sum = BigDecimal.ZERO
            for (item in list) sum = sum.add(BigDecimal(item[6]))

            gap(content, 12)
            val collapsed = collapsedGroups.contains(group)
            val hasItems = list.isNotEmpty()

            val heading = LinearLayout(activity)
            heading.gravity = Gravity.CENTER_VERTICAL
            heading.setPadding(dp(16), dp(4), dp(12), dp(4))
            heading.background = segmentedShape(surface, if (!collapsed && hasItems) 0 else 3)

            val groupName = text(group, 14, ink)
            groupName.setTypeface(null, Typeface.BOLD)
            groupName.setSingleLine(true)
            groupName.ellipsize = TextUtils.TruncateAt.END
            heading.addView(groupName, LinearLayout.LayoutParams(0, dp(46), 1f))

            val groupAmount = text(displayMoney(sum, baseCurrencyPrefix), 13, if (sum.signum() < 0) amountRed else ink)
            amountBindings.add(AmountBinding(groupAmount, sum, baseCurrencyPrefix))
            heading.addView(groupAmount)

            val arrow = ImageView(activity)
            arrow.setImageResource(R.drawable.account_ref_arrow_right)
            arrow.setColorFilter(muted)
            arrow.rotation = if (collapsed) 0f else 90f
            val arrowLp = LinearLayout.LayoutParams(dp(20), dp(20))
            arrowLp.leftMargin = dp(4)
            heading.addView(arrow, arrowLp)
            content.addView(heading)

            val rowsContainer = col()
            rowsContainer.visibility = if (collapsed) View.GONE else View.VISIBLE
            for (idx in list.indices) {
                val item = list[idx]
                gap(rowsContainer, 2)
                val row = LinearLayout(activity)
                row.gravity = Gravity.CENTER_VERTICAL
                row.minimumHeight = dp(60)
                row.setPadding(dp(16), dp(12), dp(16), dp(12))
                val rowMode = if (idx == list.size - 1) 2 else 1
                row.background = segmentedShape(surface, rowMode)
                if (item[4].isEmpty() || accountIconResource(item[4]) != 0) {
                    val icon = ImageView(activity)
                    val resource = accountIconResource(item[4])
                    icon.setImageResource(if (resource == 0) R.drawable.account_ref_cash else resource)
                    row.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
                } else {
                    val icon = text(item[4], 15, accent)
                    icon.gravity = Gravity.CENTER
                    icon.setSingleLine(true)
                    row.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
                }
                val labels = col()
                labels.gravity = Gravity.CENTER_VERTICAL
                val nameLp = LinearLayout.LayoutParams(0, -2, 1f)
                nameLp.leftMargin = dp(12)
                val nameLabel = text(item[1], 14, ink)
                nameLabel.setSingleLine(true)
                nameLabel.ellipsize = TextUtils.TruncateAt.END
                labels.addView(nameLabel)
                val expiry = expiryDescriptions[item[0]]
                if (expiry != null) {
                    val expiryLabel = text(expiry, 11, muted)
                    expiryLabel.setPadding(0, dp(4), 0, 0)
                    labels.addView(expiryLabel)
                }
                row.addView(labels, nameLp)

                val rowVal = BigDecimal(item[5])
                val rowCurrency = item[7]
                val rowPrefix = if (rowCurrency.isNotEmpty() && rowCurrency != baseCurrency) {
                    CurrencyStore.symbol(rowCurrency)
                } else {
                    baseCurrencyPrefix
                }
                val amountView = text(displayMoney(rowVal, rowPrefix), 15, if (rowVal.signum() < 0) amountRed else ink)
                amountBindings.add(AmountBinding(amountView, rowVal, rowPrefix))
                val amtLp = LinearLayout.LayoutParams(-2, -2)
                amtLp.leftMargin = dp(16)
                row.addView(amountView, amtLp)
                row.setOnClickListener { host.onOpenAccountDetail(item[0]) }
                rowsContainer.addView(row)
            }
            content.addView(rowsContainer)

            heading.setOnClickListener {
                val nowCollapsed = collapsedGroups.add(group)
                if (!nowCollapsed) collapsedGroups.remove(group)
                UiTransitions.beginLayoutTransition(content)
                rowsContainer.visibility = if (nowCollapsed) View.GONE else View.VISIBLE
                heading.background = segmentedShape(surface, if (!nowCollapsed && hasItems) 0 else 3)
                arrow.rotation = if (nowCollapsed) 0f else 90f
            }
        }
    }

    private fun afterMutation() {
        refresh()
        host.onAccountsMutated()
    }

    private fun resolvePalette() {
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        bg = if (dark) 0xff101418.toInt() else 0xfff8f9ff.toInt()
        surface = if (dark) 0xff191c20.toInt() else 0xfff2f3f9.toInt()
        ink = if (dark) 0xffe1e2e8.toInt() else 0xff191c20.toInt()
        muted = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        accent = if (dark) 0xffa0cafd.toInt() else 0xff35618e.toInt()
        amountGreen = if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
        amountRed = if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
    }

    /** Budget & recurring entries promoted out of the overflow menu into the page body. */
    private fun budgetAndRecurringEntries(): View {
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val chipBg = if (dark) 0xff184974.toInt() else 0xffd1e4ff.toInt()
        val chipFg = if (dark) 0xffd1e4ff.toInt() else 0xff184974.toInt()

        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL

        val budget = entryChip(
            R.drawable.account_ref_budget, "预算与目标", chipBg, chipFg
        ) { host.onOpenBudgetManagement() }
        val left = LinearLayout.LayoutParams(0, dp(44), 1f)
        left.rightMargin = dp(4)
        row.addView(budget, left)

        val recurring = entryChip(
            R.drawable.reference_ic_menu_cycle, "周期记账", chipBg, chipFg
        ) { activity.startActivity(Intent(activity, RecurringActivity::class.java)) }
        val right = LinearLayout.LayoutParams(0, dp(44), 1f)
        right.leftMargin = dp(4)
        row.addView(recurring, right)
        return row
    }

    private fun entryChip(iconRes: Int, label: String, bg: Int, fg: Int, click: () -> Unit): View {
        val chip = LinearLayout(activity)
        chip.orientation = LinearLayout.HORIZONTAL
        chip.gravity = Gravity.CENTER
        chip.background = segmentedShape(bg, 16)
        val icon = ImageView(activity)
        icon.setImageResource(iconRes)
        icon.setColorFilter(fg)
        chip.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)))
        val textView = text(label, 13, fg)
        textView.setTypeface(null, Typeface.BOLD)
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.leftMargin = dp(6)
        chip.addView(textView, lp)
        chip.contentDescription = label
        chip.setOnClickListener { click() }
        return chip
    }

    private fun accountSummaryCard(): View {
        val card = FrameLayout(activity)
        card.background = shape(0xff54778a.toInt(), 24)
        card.clipToOutline = true
        card.layoutParams = LinearLayout.LayoutParams(-1, dp(136))

        val image = ImageView(activity)
        image.setImageResource(R.drawable.account_ref_cover)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(image, FrameLayout.LayoutParams(-1, -1))

        val mask = View(activity)
        mask.setBackgroundColor(if (bg == 0xff101418.toInt()) 0x55000000 else 0x26000000)
        card.addView(mask, FrameLayout.LayoutParams(-1, -1))

        val overlay = col()
        overlay.setPadding(dp(16), dp(24), dp(16), dp(12))
        card.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        overlay.addView(text("净资产", 12, 0xE5FFFFFF.toInt()))
        val netView = TextView(activity)
        summaryNetView = netView
        netView.setTextColor(0xE5FFFFFF.toInt())
        netView.setSingleLine(true)
        netView.text = formatSplitAmount(netTotal, baseCurrencyPrefix, 26, 14)
        val np = LinearLayout.LayoutParams(-1, 0, 1f)
        np.topMargin = dp(2)
        overlay.addView(netView, np)

        val sums = LinearLayout(activity)
        sums.gravity = Gravity.CENTER_VERTICAL
        val assetsView = TextView(activity)
        summaryAssetsView = assetsView
        assetsView.setTextColor(0xE5FFFFFF.toInt())
        assetsView.setSingleLine(true)
        assetsView.text = formatLabeledSplitAmount("总资产  ", grossAssets, baseCurrencyPrefix, 12, 16, 12)
        sums.addView(assetsView, LinearLayout.LayoutParams(0, -2, 1f))

        val liabView = TextView(activity)
        summaryLiabilitiesView = liabView
        liabView.setTextColor(0xE5FFFFFF.toInt())
        liabView.setSingleLine(true)
        liabView.text = formatLabeledSplitAmount("总负债  ", grossLiabilities, baseCurrencyPrefix, 12, 16, 12)
        sums.addView(liabView)
        overlay.addView(sums)

        val eyeView = ImageView(activity)
        summaryEyeView = eyeView
        eyeView.setPadding(dp(15), dp(15), dp(15), dp(15))
        updateEyeIcon()
        eyeView.setOnClickListener {
            isHideAmounts = !isHideAmounts
            updateAmountTexts()
        }
        val ep = FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL)
        card.addView(eyeView, ep)
        return card
    }

    private fun updateAmountTexts() {
        summaryNetView?.text = formatSplitAmount(netTotal, baseCurrencyPrefix, 26, 14)
        summaryAssetsView?.text = formatLabeledSplitAmount("总资产  ", grossAssets, baseCurrencyPrefix, 12, 16, 12)
        summaryLiabilitiesView?.text = formatLabeledSplitAmount("总负债  ", grossLiabilities, baseCurrencyPrefix, 12, 16, 12)
        if (summaryEyeView != null) updateEyeIcon()
        for (binding in amountBindings) {
            binding.view.text = displayMoney(binding.value, binding.prefix)
        }
    }

    private fun emptyAccountBox(): View {
        val card = col()
        card.setPadding(dp(16), dp(14), dp(16), dp(14))
        card.background = shape(surface, 18)
        val t = text("还没有账户", 16, ink)
        t.setTypeface(null, Typeface.BOLD)
        card.addView(t)
        val sub = text("点击右上角新增账户；记账时可选择关联账户。", 12, muted)
        sub.setPadding(0, dp(6), 0, 0)
        card.addView(sub)
        card.setOnClickListener { showAccountDialog(activity, null) { afterMutation() } }
        card.layoutParams = LinearLayout.LayoutParams(-1, -2)
        return card
    }

    private fun accountMore() {
        MaterialAlertDialogBuilder(activity).setTitle("账户")
            .setItems(arrayOf("账户排序与管理", "分组排序", "隐藏账户")) { _, i ->
                when (i) {
                    0 -> host.onOpenAccountManage()
                    1 -> groupSort()
                    else -> showHiddenAccountsDialog()
                }
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showHiddenAccountsDialog() {
        val hiddenList = ArrayList<Array<String>>()
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            initTables(db)
            AccountProfiles.ensure(db)
            val reservedMap = AccountBalances.reservedByAccount(db)
            val profileFlags = HashMap<String, BooleanArray>()
            db.rawQuery("SELECT account_id,hidden,auto_hide_zero FROM account_profiles", null).use { pc ->
                while (pc.moveToNext()) {
                    profileFlags[pc.getString(0)] = booleanArrayOf(pc.getInt(1) != 0, pc.getInt(2) != 0)
                }
            }
            db.rawQuery("SELECT id,name,account_group,balance FROM asset_accounts ORDER BY sort_order,rowid", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val flags = profileFlags[id] ?: continue
                    var valAmt = BigDecimal.ZERO
                    try {
                        val base = MoneyValues.parse(c.getString(3), true)
                        val reserved = reservedMap[id]
                        valAmt = if (reserved == null) base else base.subtract(reserved)
                    } catch (_: Exception) {
                    }
                    if (flags[0] || (flags[1] && valAmt.signum() == 0)) {
                        hiddenList.add(arrayOf(id, "${c.getString(1)}（${c.getString(2)}）"))
                    }
                }
            }
        } finally {
            ledger.close()
        }
        if (hiddenList.isEmpty()) {
            Toast.makeText(activity, "暂无已隐藏的账户", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(hiddenList.size) { i -> hiddenList[i][1] }
        MaterialAlertDialogBuilder(activity).setTitle("已隐藏账户")
            .setItems(labels) { _, idx -> host.onOpenAccountDetail(hiddenList[idx][0]) }
            .setNegativeButton("关闭", null).show()
    }

    private fun groupSort() {
        val rawGroups = ArrayList<String>()
        val ledger = Ledger(activity)
        try {
            ledger.readableDatabase.rawQuery("SELECT account_group FROM asset_accounts ORDER BY sort_order,rowid", null).use { c ->
                while (c.moveToNext()) {
                    val raw = c.getString(0)
                    val group = if (raw.isNullOrBlank()) "默认分组" else raw
                    if (!rawGroups.contains(group)) rawGroups.add(group)
                }
            }
        } finally {
            ledger.close()
        }
        val groups = ArrayList<String>()
        for (saved in AccountSortActivity.readSavedGroupOrder(activity)) {
            if (rawGroups.remove(saved)) {
                groups.add(saved)
            }
        }
        groups.addAll(rawGroups)
        if (groups.isEmpty()) {
            Toast.makeText(activity, "暂无账户分组", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(activity).setTitle("分组排序")
            .setItems(groups.toTypedArray()) { _, index ->
                MaterialAlertDialogBuilder(activity)
                    .setTitle(groups[index])
                    .setItems(arrayOf("上移", "下移")) { _, which ->
                        moveGroup(groups[index], if (which == 0) -1 else 1)
                    }
                    .setNegativeButton("取消", null).show()
            }
            .setNegativeButton("关闭", null).show()
    }

    private fun moveGroup(target: String, delta: Int) {
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            val groups = ArrayList<String>()
            db.beginTransaction()
            try {
                val grouped = LinkedHashMap<String, ArrayList<String>>()
                db.rawQuery("SELECT id,account_group FROM asset_accounts ORDER BY sort_order,rowid", null).use { c ->
                    while (c.moveToNext()) {
                        val raw = c.getString(1)
                        val group = if (raw.isNullOrBlank()) "默认分组" else raw
                        var ids = grouped[group]
                        if (ids == null) {
                            ids = ArrayList()
                            grouped[group] = ids
                        }
                        ids.add(c.getString(0))
                    }
                }
                val dbGroups = ArrayList(grouped.keys)
                for (saved in AccountSortActivity.readSavedGroupOrder(activity)) {
                    if (dbGroups.remove(saved)) {
                        groups.add(saved)
                    }
                }
                groups.addAll(dbGroups)
                val from = groups.indexOf(target)
                val to = from + delta
                if (from >= 0 && to >= 0 && to < groups.size) Collections.swap(groups, from, to)
                var order = 0
                for (group in groups) {
                    val ids = grouped[group] ?: continue
                    for (id in ids) {
                        val values = ContentValues()
                        values.put("sort_order", order++)
                        if (db.update("asset_accounts", values, "id=?", arrayOf(id)) != 1) {
                            throw IllegalStateException("账户列表已变化")
                        }
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            AccountSortActivity.saveGroupOrder(activity, groups)
            afterMutation()
        } catch (e: Exception) {
            Toast.makeText(activity, "排序失败：" + e.message, Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }
    }

    private fun dp(n: Int): Int {
        return (n * activity.resources.displayMetrics.density).roundToInt()
    }

    private fun text(s: String, size: Int, color: Int): TextView {
        val v = TextView(activity)
        v.text = s
        v.textSize = size.toFloat()
        v.setTextColor(color)
        return v
    }

    private fun col(): LinearLayout {
        val v = LinearLayout(activity)
        v.orientation = LinearLayout.VERTICAL
        return v
    }

    private fun gap(target: LinearLayout, h: Int) {
        target.addView(View(activity), LinearLayout.LayoutParams(1, dp(h)))
    }

    private fun shape(color: Int, radius: Int): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.cornerRadius = dp(radius).toFloat()
        return shape
    }

    /** mode: 0 = top (16/4), 1 = center (4/4), 2 = bottom (4/16), 3 = single (16/16). */
    private fun segmentedShape(color: Int, mode: Int): GradientDrawable {
        val big = dp(16).toFloat()
        val small = dp(4).toFloat()
        val topR = if (mode == 0 || mode == 3) big else small
        val botR = if (mode == 2 || mode == 3) big else small
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
        return shape
    }

    private fun applyTitleDropdownIcon() {
        val tv = titleView ?: return
        var down = ContextCompat.getDrawable(activity, R.drawable.reference_ic_menu_down)
        if (down != null) {
            down = down.mutate()
            down.setTint(ink)
            tv.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, down, null)
        }
    }

    private fun updateEyeIcon() {
        val eye = summaryEyeView ?: return
        eye.setImageResource(if (isHideAmounts) R.drawable.budget_ic_eye_off else R.drawable.account_ref_eye)
        if (isHideAmounts) {
            eye.setColorFilter(0x80FFFFFF.toInt())
        } else {
            eye.clearColorFilter()
        }
        eye.contentDescription = if (isHideAmounts) "显示金额" else "隐藏金额"
    }

    private fun formatSplitAmount(
        value: BigDecimal,
        prefix: String,
        integerSp: Int,
        decimalSp: Int
    ): CharSequence {
        val raw = displayMoney(value, prefix)
        val span = SpannableString(raw)
        val dot = raw.lastIndexOf('.')
        if (dot > 0 && !isHideAmounts) {
            span.setSpan(AbsoluteSizeSpan(integerSp, true), 0, dot, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(AbsoluteSizeSpan(decimalSp, true), dot, raw.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            span.setSpan(AbsoluteSizeSpan(integerSp, true), 0, raw.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return span
    }

    private fun formatLabeledSplitAmount(
        label: String,
        value: BigDecimal,
        prefix: String,
        labelSp: Int,
        integerSp: Int,
        decimalSp: Int
    ): CharSequence {
        val sb = SpannableStringBuilder(label)
        sb.setSpan(AbsoluteSizeSpan(labelSp, true), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(0xCCFFFFFF.toInt()), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val start = sb.length
        sb.append(formatSplitAmount(value, prefix, integerSp, decimalSp))
        sb.setSpan(ForegroundColorSpan(0xE5FFFFFF.toInt()), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private fun displayMoney(n: BigDecimal, prefix: String?): String {
        if (isHideAmounts) return "••••"
        val formatted = n.setScale(2, RoundingMode.HALF_UP).toPlainString()
        return if (prefix.isNullOrEmpty()) formatted else prefix + formatted
    }

    private fun iconButton(resource: Int, description: String, click: () -> Unit): ImageView {
        val view = ImageView(activity)
        view.setImageResource(resource)
        view.setColorFilter(muted)
        view.setPadding(dp(14), dp(14), dp(14), dp(14))
        view.contentDescription = description
        view.setOnClickListener { click() }
        return view
    }

    companion object {
        @JvmStatic
        fun initTables(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS asset_accounts(id TEXT PRIMARY KEY,name TEXT NOT NULL,account_group TEXT NOT NULL,bank TEXT NOT NULL,icon TEXT NOT NULL,balance TEXT NOT NULL,sort_order INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE IF NOT EXISTS monthly_budgets(month TEXT PRIMARY KEY, amount TEXT NOT NULL)")
        }

        @JvmStatic
        fun accountIconResource(value: String?): Int {
            return when (value) {
                "@account:cash" -> R.drawable.account_choice_ic_account_cash
                "@account:card" -> R.drawable.account_choice_ic_account_card
                "@account:credit" -> R.drawable.account_choice_ic_account_card2
                "@account:borrow" -> R.drawable.account_choice_ic_account_borrow
                "@account:online" -> R.drawable.account_choice_ic_account_net
                "@account:car" -> R.drawable.account_choice_ic_account_car
                "@account:card3" -> R.drawable.account_choice_ic_account_card3
                "@account:card4" -> R.drawable.account_choice_ic_account_card4
                "@account:prepaid" -> R.drawable.account_choice_ic_account_chongdian
                "@account:cloud" -> R.drawable.account_choice_ic_account_cloud
                "@account:fuel" -> R.drawable.account_choice_ic_account_jiayou
                "@account:custom" -> R.drawable.account_choice_ic_account_custom
                else -> 0
            }
        }

        private fun accountIconLabel(value: String): String {
            return when (value) {
                "@account:cash" -> "现金"
                "@account:card" -> "银行卡"
                "@account:credit" -> "信用卡"
                "@account:borrow" -> "借贷"
                "@account:online" -> "网络账户"
                "@account:car" -> "车辆"
                "@account:card3" -> "卡片样式二"
                "@account:card4" -> "卡片样式三"
                "@account:prepaid" -> "充值账户"
                "@account:cloud" -> "云账户"
                "@account:fuel" -> "加油账户"
                else -> if (value.isEmpty()) "默认" else value
            }
        }

        @Suppress("unused")
        private fun showAccountIconPicker(
            activity: Activity,
            selected: Array<String>,
            target: TextView,
            @Suppress("UNUSED_PARAMETER") accent: Int,
            muted: Int
        ) {
            val density = activity.resources.displayMetrics.density
            val p8 = (8 * density).roundToInt()
            val p24 = (24 * density).roundToInt()
            val p72 = (72 * density).roundToInt()
            val labels = arrayOf("现金", "银行卡", "信用卡", "借贷", "网络账户", "车辆", "卡片样式二", "卡片样式三", "充值账户", "云账户", "加油账户", "自定义文字")
            val values = arrayOf("@account:cash", "@account:card", "@account:credit", "@account:borrow", "@account:online", "@account:car", "@account:card3", "@account:card4", "@account:prepaid", "@account:cloud", "@account:fuel", "")
            val icons = intArrayOf(
                R.drawable.account_choice_ic_account_cash, R.drawable.account_choice_ic_account_card,
                R.drawable.account_choice_ic_account_card2, R.drawable.account_choice_ic_account_borrow,
                R.drawable.account_choice_ic_account_net, R.drawable.account_choice_ic_account_car,
                R.drawable.account_choice_ic_account_card3, R.drawable.account_choice_ic_account_card4,
                R.drawable.account_choice_ic_account_chongdian, R.drawable.account_choice_ic_account_cloud,
                R.drawable.account_choice_ic_account_jiayou, R.drawable.account_choice_ic_account_custom
            )
            val grid = LinearLayout(activity)
            grid.orientation = LinearLayout.VERTICAL
            grid.setPadding(p8, 0, p8, p8)
            val scroll = ScrollView(activity)
            scroll.addView(grid)
            val picker = MaterialAlertDialogBuilder(activity)
                .setTitle("账户图标").setView(scroll).setNegativeButton("取消", null).create()
            for (row in 0 until (labels.size + 3) / 4) {
                val line = LinearLayout(activity)
                for (column in 0 until 4) {
                    val index = row * 4 + column
                    if (index >= labels.size) {
                        line.addView(View(activity), LinearLayout.LayoutParams(0, p72, 1f))
                        continue
                    }
                    val cell = LinearLayout(activity)
                    cell.orientation = LinearLayout.VERTICAL
                    cell.gravity = Gravity.CENTER
                    cell.setPadding(0, p8, 0, p8)
                    val image = ImageView(activity)
                    image.setImageResource(icons[index])
                    val imageParams = LinearLayout.LayoutParams(p24, p24)
                    imageParams.setMargins(p8, p8, p8, p8)
                    cell.addView(image, imageParams)
                    val label = TextView(activity)
                    label.text = labels[index]
                    label.textSize = 12f
                    label.setTextColor(muted)
                    label.gravity = Gravity.CENTER
                    cell.addView(label)
                    cell.contentDescription = labels[index]
                    cell.setOnClickListener {
                        picker.dismiss()
                        if (index == labels.size - 1) {
                            val custom = EditText(activity)
                            custom.setSingleLine(true)
                            custom.hint = "图标文字"
                            if (!selected[0].startsWith("@account:")) custom.setText(selected[0])
                            MaterialAlertDialogBuilder(activity).setTitle("自定义图标文字").setView(custom)
                                .setNegativeButton("取消", null)
                                .setPositiveButton("确定") { _, _ ->
                                    selected[0] = custom.text.toString().trim()
                                    target.text = "账户图标  ${accountIconLabel(selected[0])}  ›"
                                }.show()
                        } else {
                            selected[0] = values[index]
                            target.text = "账户图标  ${labels[index]}  ›"
                        }
                    }
                    line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                }
                grid.addView(line)
            }
            picker.show()
        }

        @Suppress("unused")
        private fun dialogField(activity: Activity, form: LinearLayout, hint: String, value: String, number: Boolean): EditText {
            val e = EditText(activity)
            e.setSingleLine(true)
            e.hint = hint
            e.setText(value)
            if (number) {
                e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            }
            form.addView(e)
            return e
        }

        @Suppress("unused")
        private fun dialogChoice(activity: Activity, form: LinearLayout, hint: String, value: String, options: List<String>): AutoCompleteTextView {
            val field = AutoCompleteTextView(activity)
            field.setSingleLine(true)
            field.hint = hint
            field.setAdapter(ArrayAdapter(activity, android.R.layout.simple_dropdown_item_1line, options))
            field.threshold = 0
            field.setText(value, false)
            form.addView(field)
            return field
        }

        @Suppress("unused")
        private fun optionalDay(value: String, label: String, max: Int): Int {
            val raw = value.trim()
            if (raw.isEmpty()) return 0
            return try {
                val number = raw.toInt()
                if (number < 1 || number > max) throw NumberFormatException()
                number
            } catch (_: NumberFormatException) {
                throw IllegalArgumentException("${label}须为 1–$max")
            }
        }

        @JvmStatic
        fun showAccountDialog(activity: Activity, item: Array<String>?, @Suppress("UNUSED_PARAMETER") onSaved: Runnable?) {
            if (item == null) {
                AccountTypeSelectActivity.startForCreate(activity)
            } else {
                val intent = Intent(activity, AccountCreateActivity::class.java)
                    .putExtra(AccountCreateActivity.EXTRA_ACCOUNT_ID, item[0])
                activity.startActivity(intent)
            }
        }
    }
}
