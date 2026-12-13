package cn.localledger.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Refund lists use the reference list margins and two-column refund item structure. */
class RefundBrowser(
    private val activity: Activity,
    private val parent: String,
    private val changed: Runnable
) {
    private val background: Int
    private val surface: Int
    private val surfaceContainer: Int
    private val ink: Int
    private val muted: Int
    private val accentSoft: Int
    private val onAccentSoft: Int
    private val green: Int
    private val red: Int
    private var dialog: Dialog? = null
    private lateinit var search: EditText
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var list: RecyclerView
    private lateinit var add: ExtendedFloatingActionButton
    private val adapter = Rows()
    private var picking = false
    private var generation = 0
    private var debounce: Runnable? = null

    init {
        val dark =
            (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        background = if (dark) 0xff101418.toInt() else 0xfff8f9ff.toInt()
        surface = if (dark) 0xff191c20.toInt() else 0xfff2f3f9.toInt()
        surfaceContainer = if (dark) 0xff1d2024.toInt() else 0xffeceef4.toInt()
        ink = if (dark) 0xffe1e2e8.toInt() else 0xff191c20.toInt()
        muted = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        accentSoft = if (dark) 0xff184974.toInt() else 0xffd1e4ff.toInt()
        onAccentSoft = if (dark) 0xffd1e4ff.toInt() else 0xff184974.toInt()
        green = if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
        red = if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).roundToInt()

    private fun column(): LinearLayout {
        val view = LinearLayout(activity)
        view.orientation = LinearLayout.VERTICAL
        return view
    }

    private fun text(value: String, size: Int, color: Int): TextView {
        val view = TextView(activity)
        view.text = value
        view.textSize = size.toFloat()
        view.setTextColor(color)
        return view
    }

    fun show() {
        val root = column()
        root.setBackgroundColor(background)
        SystemBars.apply(root)
        val toolbar = LinearLayout(activity)
        toolbar.gravity = Gravity.CENTER_VERTICAL
        val back = icon(R.drawable.manual_entry_back, "返回")
        back.setPadding(dp(16), dp(16), dp(16), dp(16))
        back.setOnClickListener {
            if (picking) {
                picking = false
                search.setText("")
                reload()
            } else {
                dialog?.dismiss()
            }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(56), dp(56)))

        title = text("退款记录", 20, ink)
        toolbar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))

        val find = icon(R.drawable.reference_ic_action_search, "搜索退款")
        find.setOnClickListener {
            search.visibility = if (search.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (search.visibility == View.VISIBLE) {
                search.requestFocus()
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
            } else {
                search.setText("")
                hideKeyboard()
            }
        }
        toolbar.addView(find, LinearLayout.LayoutParams(dp(48), dp(56)))
        root.addView(toolbar)

        search = EditText(activity)
        search.isSingleLine = true
        search.setTextColor(ink)
        search.setHintTextColor(muted)
        search.hint = "搜索商户、备注或金额"
        search.textSize = 14f
        val searchBg = GradientDrawable()
        searchBg.setColor(surfaceContainer)
        searchBg.cornerRadius = dp(16).toFloat()
        search.background = searchBg
        search.setPadding(dp(16), 0, dp(16), 0)
        search.visibility = View.GONE
        val searchLp = LinearLayout.LayoutParams(-1, dp(48))
        searchLp.setMargins(dp(16), dp(4), dp(16), dp(4))
        root.addView(search, searchLp)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                debounce?.let { MAIN.removeCallbacks(it) }
                val next = Runnable { reload() }
                debounce = next
                MAIN.postDelayed(next, 200)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        status = text("正在读取退款…", 12, muted)
        status.setPadding(dp(16), dp(4), dp(16), dp(8))
        status.setOnClickListener { reload() }
        root.addView(status)

        val container = FrameLayout(activity)
        list = RecyclerView(activity)
        list.layoutManager = LinearLayoutManager(activity)
        list.adapter = adapter
        list.clipToPadding = false
        list.setPadding(dp(8), dp(8), dp(8), dp(88))
        container.addView(list, FrameLayout.LayoutParams(-1, -1))

        add = ExtendedFloatingActionButton(activity)
        add.text = "添加退款"
        add.setIconResource(R.drawable.reference_ic_action_add)
        add.backgroundTintList = ColorStateList.valueOf(accentSoft)
        add.setTextColor(onAccentSoft)
        add.iconTint = ColorStateList.valueOf(onAccentSoft)
        add.setOnClickListener {
            hideKeyboard()
            if (parent.isEmpty()) {
                picking = true
                search.setText("")
                search.visibility = View.VISIBLE
                reload()
            } else {
                createFor(parent)
            }
        }
        val fab = FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM)
        fab.setMargins(dp(16), dp(16), dp(16), dp(16))
        container.addView(add, fab)
        root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))

        val dlg = Dialog(activity, R.style.AppTheme)
        dialog = dlg
        dlg.setContentView(root)
        dlg.setOnShowListener {
            val window = dlg.window
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent)
                window.setLayout(-1, -1)
                @Suppress("DEPRECATION")
                window.statusBarColor = background
                @Suppress("DEPRECATION")
                window.navigationBarColor = background
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                val bars = WindowInsetsControllerCompat(window, window.decorView)
                val light =
                    (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
                        Configuration.UI_MODE_NIGHT_YES
                bars.isAppearanceLightStatusBars = light
                bars.isAppearanceLightNavigationBars = light
            }
        }
        dlg.setOnDismissListener {
            generation++
            debounce?.let { MAIN.removeCallbacks(it) }
            hideKeyboard()
        }
        dlg.show()
        reload()
    }

    private fun icon(drawable: Int, description: String): ImageButton {
        val button = ImageButton(activity)
        button.setImageResource(drawable)
        button.imageTintList = ColorStateList.valueOf(ink)
        button.setBackgroundColor(Color.TRANSPARENT)
        button.setPadding(dp(12), dp(12), dp(12), dp(12))
        button.contentDescription = description
        return button
    }

    private fun hideKeyboard() {
        if (this::search.isInitialized) {
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(search.windowToken, 0)
        }
    }

    private fun reload() {
        val dlg = dialog ?: return
        if (!dlg.isShowing || activity.isFinishing || activity.isDestroyed) return
        debounce?.let {
            MAIN.removeCallbacks(it)
            debounce = null
        }
        val version = ++generation
        val choose = picking
        val filter = search.text.toString().trim()
        val scope = parent
        val context = activity.applicationContext
        val weak = WeakReference(this)
        title.text = if (choose) "选择退款原单" else if (scope.isEmpty()) "退款记录" else "原单退款记录"
        add.visibility = if (choose) View.GONE else View.VISIBLE
        status.text = if (choose) "选择已记录的收入或支出作为退款原单" else "正在读取退款…"
        adapter.set(emptyList())
        WORK.execute {
            var result: List<Row>
            var error: String? = null
            try {
                result = load(context, scope, filter, choose)
            } catch (e: Exception) {
                result = emptyList()
                error = e.message
            }
            val ready = result
            val failure = error
            MAIN.post {
                val browser = weak.get()
                if (browser == null || version != browser.generation ||
                    browser.dialog?.isShowing != true || browser.activity.isDestroyed
                ) {
                    return@post
                }
                browser.adapter.set(ready)
                browser.status.text = when {
                    failure != null -> "读取失败，点击重试：$failure"
                    ready.isEmpty() -> if (choose) "没有符合条件的原单" else "没有符合条件的退款记录"
                    else -> (if (choose) "可选原单 " else "退款记录 ") + ready.size + " 笔"
                }
            }
        }
    }

    private class Row(
        val bill: JSONObject,
        val title: String,
        val date: String,
        val account: String,
        val amount: String
    )

    private inner class Holder(
        root: LinearLayout,
        val title: TextView,
        val date: TextView,
        val amount: TextView,
        val account: TextView
    ) : RecyclerView.ViewHolder(root)

    private inner class Rows : RecyclerView.Adapter<Holder>() {
        private var rows: List<Row> = emptyList()

        fun set(rows: List<Row>) {
            this.rows = rows
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Holder {
            val root = LinearLayout(activity)
            root.orientation = LinearLayout.HORIZONTAL
            root.isBaselineAligned = false
            root.setPadding(dp(16), dp(12), dp(16), dp(12))
            val shape = GradientDrawable()
            shape.setColor(surface)
            shape.cornerRadius = dp(16).toFloat()
            root.background = shape
            val rp = RecyclerView.LayoutParams(-1, -2)
            rp.bottomMargin = dp(10)
            root.layoutParams = rp
            root.minimumHeight = dp(64)
            root.isClickable = true
            root.isFocusable = true
            val left = column()
            val right = column()
            right.gravity = Gravity.END
            val title = text("", 14, ink)
            val date = text("", 11, muted)
            val amount = text("", 14, ink)
            val account = text("", 11, muted)
            title.isSingleLine = true
            title.ellipsize = TextUtils.TruncateAt.END
            date.setPadding(0, dp(4), 0, 0)
            account.setPadding(0, dp(4), 0, 0)
            amount.typeface = ResourcesCompat.getFont(activity, R.font.manual_entry_number)
            left.addView(title)
            left.addView(date)
            right.addView(amount)
            right.addView(account)
            val lp = LinearLayout.LayoutParams(0, -2, 1f)
            lp.rightMargin = dp(8)
            root.addView(left, lp)
            root.addView(right, LinearLayout.LayoutParams(-2, -2))
            return Holder(root, title, date, amount, account)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            holder.title.text = row.title
            holder.date.text = row.date
            holder.amount.text = row.amount
            holder.amount.setTextColor(
                when {
                    row.amount.startsWith("+") -> green
                    row.amount.startsWith("−") || row.amount.startsWith("-") -> red
                    else -> ink
                }
            )
            holder.account.text = row.account
            holder.itemView.setOnClickListener {
                hideKeyboard()
                if (picking) {
                    createFor(row.bill.optString("billId"))
                } else {
                    detail(row.bill.optString("billId"))
                }
            }
        }
    }

    @Throws(Exception::class)
    private fun read(id: String): JSONObject {
        val ledger = Ledger(activity)
        try {
            ledger.readableDatabase.rawQuery(
                "SELECT raw FROM bills WHERE id=?",
                arrayOf(id)
            ).use { cursor ->
                if (!cursor.moveToFirst()) throw IllegalStateException("账单已移除，请刷新列表")
                return JSONObject(cursor.getString(0))
            }
        } finally {
            ledger.close()
        }
    }

    private fun createFor(id: String) {
        try {
            Refunds.create(activity, read(id)) {
                picking = false
                search.setText("")
                reload()
                notifyChanged()
            }
        } catch (e: Exception) {
            error(e)
        }
    }

    private fun detail(id: String) {
        try {
            val bill = read(id)
            val original = try {
                read(bill.getString("refundOf"))
            } catch (_: Exception) {
                null
            }
            var sourceName = "原账单已移除"
            if (original != null) {
                val merchant = original.optString("merchant_name")
                sourceName =
                    (if (merchant.isEmpty()) displayCategory(original.optString("category")) else merchant) +
                        " · " + unit(original) + original.optString("amount")
            }
            val ui = SettingsUi.create(activity)
            val content = column()
            content.setPadding(dp(20), dp(8), dp(20), dp(12))
            val card = column()
            val cardBg = GradientDrawable()
            cardBg.setColor(surface)
            cardBg.cornerRadius = dp(16).toFloat()
            card.background = cardBg
            card.setPadding(dp(14), dp(12), dp(14), dp(12))
            val incoming = bill.optString("transactionType") == "income"
            val summary = text(
                (if (incoming) "+" else "−") + unit(bill) + bill.optString("amount") +
                    "\n" + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(bill.getLong("transactionTime"))) +
                    "\n原账单：" + sourceName +
                    "\n备注：" + bill.optString("remarks"),
                14,
                ink
            )
            summary.setTextIsSelectable(true)
            card.addView(summary)
            content.addView(card)
            if (original != null) {
                val originalButton = MaterialButton(activity)
                originalButton.text = "进入原账单明细"
                BudgetUiKit.styleOutlinedButton(
                    originalButton,
                    ui,
                    ui.accent,
                    BudgetUiKit.outlineVariantColor(ui)
                )
                originalButton.cornerRadius = dp(20)
                originalButton.setOnClickListener { originalDetail(original.optString("billId")) }
                val bp1 = LinearLayout.LayoutParams(-1, -2)
                bp1.topMargin = dp(10)
                content.addView(originalButton, bp1)

                val related = MaterialButton(activity)
                related.text = "原单退款记录"
                BudgetUiKit.styleOutlinedButton(
                    related,
                    ui,
                    ui.accent,
                    BudgetUiKit.outlineVariantColor(ui)
                )
                related.cornerRadius = dp(20)
                related.setOnClickListener {
                    RefundBrowser(activity, original.optString("billId")) {
                        reload()
                        notifyChanged()
                    }.show()
                }
                val bp2 = LinearLayout.LayoutParams(-1, -2)
                bp2.topMargin = dp(6)
                content.addView(related, bp2)
            }
            val scroll = ScrollView(activity)
            scroll.addView(content)
            MaterialAlertDialogBuilder(activity)
                .setTitle("退款单")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton("编辑") { _, _ ->
                    Refunds.edit(activity, bill) {
                        reload()
                        notifyChanged()
                    }
                }
                .setNeutralButton("移入回收站") { _, _ ->
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("移入回收站？")
                        .setMessage("可以在账单回收站恢复。" + AccountPosting.removalMessage(bill))
                        .setNegativeButton("取消", null)
                        .setPositiveButton("移入") { _, _ ->
                            try {
                                if (!BillRecycleBin.moveToTrash(activity, id, bill)) {
                                    throw IllegalStateException("退款单已变更或存在关联，请刷新后核对")
                                }
                                reload()
                                notifyChanged()
                            } catch (e: Exception) {
                                error(e)
                            }
                        }
                        .show()
                }
                .show()
        } catch (e: Exception) {
            error(e)
        }
    }

    private fun displayCategory(category: String): String {
        val ledger = Ledger(activity)
        return try {
            CategoryStore.displayName(CategoryStore.byId(ledger.readableDatabase), category)
        } catch (_: Exception) {
            CategoryNames.display(category)
        } finally {
            ledger.close()
        }
    }

    private fun originalDetail(id: String) {
        try {
            val bill = read(id)
            var merchant = bill.optString("merchant_name")
            val catName = displayCategory(bill.optString("category"))
            if (merchant.isEmpty()) merchant = catName
            val body = column()
            body.setPadding(dp(20), 0, dp(20), dp(12))
            val summary = text(
                (if (bill.optString("transactionType") == "income") "收入" else "支出") +
                    " " + unit(bill) + bill.optString("amount") +
                    "\n" + merchant +
                    "\n" + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(bill.getLong("transactionTime"))) +
                    "\n分类：" + catName +
                    "\n备注：" + bill.optString("remarks"),
                15,
                ink
            )
            summary.setTextIsSelectable(true)
            body.addView(summary)
            val scroll = ScrollView(activity)
            scroll.addView(body)
            val managed = !bill.optString("creditInstallmentId").isEmpty()
            MaterialAlertDialogBuilder(activity)
                .setTitle("原账单明细")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton("新增退款") { _, _ -> createFor(id) }
                .setNeutralButton(if (managed) "分期明细" else "编辑原单") { _, _ ->
                    if (managed) {
                        InstallmentBillDetails.show(activity, id) {
                            reload()
                            notifyChanged()
                        }
                    } else {
                        EditBillDialog.show(activity, bill) {
                            reload()
                            notifyChanged()
                        }
                    }
                }
                .show()
        } catch (e: Exception) {
            error(e)
        }
    }

    private fun notifyChanged() {
        try {
            changed.run()
        } catch (_: Exception) {
            Toast.makeText(activity, "操作已保存，原页面刷新失败", Toast.LENGTH_LONG).show()
        }
    }

    private fun error(e: Exception) {
        Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private val WORK = Executors.newSingleThreadExecutor()
        private val MAIN = Handler(Looper.getMainLooper())

        @Throws(Exception::class)
        private fun load(
            context: Context,
            parent: String,
            query: String,
            picking: Boolean
        ): List<Row> {
            val rows = ArrayList<Row>()
            val names = HashMap<String, String>()
            val refunds = HashMap<String, BigDecimal>()
            val parents = HashMap<String, JSONObject>()
            val lower = query.lowercase(Locale.ROOT)
            val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            val ledger = Ledger(context)
            try {
                val categoryMap = CategoryStore.byId(ledger.readableDatabase)
                ledger.readableDatabase.rawQuery("SELECT id,name FROM asset_accounts", null)
                    .use { c ->
                        while (c.moveToNext()) names[c.getString(0)] = c.getString(1)
                    }
                if (picking) {
                    ledger.readableDatabase.rawQuery(
                        "SELECT raw FROM bills WHERE raw LIKE ?",
                        arrayOf("%refundOf%")
                    ).use { c ->
                        while (c.moveToNext()) {
                            val bill = JSONObject(c.getString(0))
                            if (BillAccounting.refund(bill)) {
                                Ledger.validateBill(bill)
                                val id = bill.getString("refundOf")
                                refunds[id] = (refunds[id] ?: BigDecimal.ZERO).add(
                                    MoneyValues.parse(bill.getString("amount"), false)
                                )
                            }
                        }
                    }
                }
                val sql =
                    if (picking) {
                        "SELECT raw FROM bills ORDER BY transaction_time DESC,id"
                    } else {
                        "SELECT raw FROM bills WHERE raw LIKE ? ORDER BY transaction_time DESC,id"
                    }
                ledger.readableDatabase.rawQuery(
                    sql,
                    if (picking) null else arrayOf("%refundOf%")
                ).use { c ->
                    while (c.moveToNext()) {
                        val bill = JSONObject(c.getString(0))
                        val refund = BillAccounting.refund(bill)
                        if (picking == refund) continue
                        val id = bill.getString("billId")
                        val source = bill.optString("refundOf")
                        if (!parent.isEmpty() && parent != source) continue
                        if (picking) {
                            val direction = bill.optString("transactionType")
                            if (direction != "expenses" && direction != "income") continue
                            if (!BudgetStore.isCny(bill) ||
                                (!bill.optString("creditInstallmentId").isEmpty() &&
                                    !InstallmentRefundPolicy.eligible(bill))
                            ) {
                                continue
                            }
                            if (MoneyValues.parse(bill.getString("amount"), false)
                                    .subtract(refunds[id] ?: BigDecimal.ZERO)
                                    .signum() <= 0
                            ) {
                                continue
                            }
                        }
                        Ledger.validateBill(bill)
                        var original: JSONObject? = bill
                        if (!picking) {
                            original = parents[source]
                            if (original == null) {
                                ledger.readableDatabase.rawQuery(
                                    "SELECT raw FROM bills WHERE id=?",
                                    arrayOf(source)
                                ).use { pc ->
                                    if (pc.moveToFirst()) original = JSONObject(pc.getString(0))
                                }
                                original?.let { parents[source] = it }
                            }
                        }
                        var merchant = bill.optString("merchant_name")
                        val orig = original
                        if (merchant.isEmpty() && orig != null) {
                            merchant = orig.optString("merchant_name")
                        }
                        val rowTitle =
                            if (picking) {
                                if (merchant.isEmpty()) {
                                    CategoryStore.displayName(categoryMap, bill.optString("category"))
                                } else {
                                    merchant
                                }
                            } else {
                                if (merchant.isEmpty()) "退款" else "退款 · $merchant"
                            }
                        val acc = bill.optString("accountId")
                        val accountName =
                            if (acc.isEmpty()) "不关联账户" else names[acc] ?: "已移除的账户"
                        val searchText =
                            "$rowTitle ${bill.optString("remarks")} ${bill.optString("amount")} $accountName"
                        if (!searchText.lowercase(Locale.ROOT).contains(lower)) continue
                        rows.add(
                            Row(
                                bill,
                                rowTitle,
                                date.format(Date(bill.getLong("transactionTime"))),
                                accountName,
                                (if ("income" == bill.optString("transactionType")) "+" else "−") +
                                    unit(bill) +
                                    MoneyValues.parse(bill.getString("amount"), false)
                                        .setScale(2)
                                        .toPlainString()
                            )
                        )
                    }
                }
            } finally {
                ledger.close()
            }
            return rows
        }

        private fun unit(bill: JSONObject): String {
            if (BudgetStore.isCny(bill)) return "¥"
            var currency = bill.optString("currency", "").trim()
            if (currency.isEmpty()) currency = bill.optString("primaryCurrency", "").trim()
            return "$currency "
        }
    }
}
