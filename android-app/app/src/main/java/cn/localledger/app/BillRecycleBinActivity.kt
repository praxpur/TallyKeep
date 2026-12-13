package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen bill recycle bin with explicit selection indicators and bulk restore / delete.
 */
class BillRecycleBinActivity : Activity() {
    companion object {
        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, BillRecycleBinActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun formatMoney(value: BigDecimal?): String {
            if (value == null) return "0.00"
            return value.setScale(2, RoundingMode.HALF_UP).toPlainString()
        }
    }

    private var ui: SettingsUi? = null
    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var clearSelectionBtn: TextView
    private lateinit var summaryCountLabel: TextView
    private lateinit var summarySelectedLabel: TextView
    private lateinit var billRecycler: RecyclerView
    private lateinit var emptyView: LinearLayout
    private lateinit var trashAdapter: TrashAdapter
    private lateinit var selectAllCheck: MaterialCheckBox
    private lateinit var bottomSelectedCount: TextView
    private lateinit var bottomSelectedTotal: TextView
    private lateinit var restoreBtn: MaterialButton
    private lateinit var deleteBtn: MaterialButton

    private var updatingSelectAll = false
    private var pausedSinceCreate = false

    private val selectedIds = LinkedHashSet<String>()
    private val trashedBills = ArrayList<BillRecycleBin.TrashedBill>()
    private val accountNames = LinkedHashMap<String, String>()
    private var categoryLookup: Map<String, CategoryStore.Category> = LinkedHashMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            val restoredIds = savedInstanceState.getStringArrayList("selectedIds")
            if (restoredIds != null) selectedIds.addAll(restoredIds)
        }
        val settingsUi = SettingsUi.create(this)
        ui = settingsUi
        root = settingsUi.applyWindow()
        setContentView(root)
        buildShell()
        loadData()
        updateSelectionSummary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("selectedIds", ArrayList(selectedIds))
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate && ui != null) {
            pausedSinceCreate = false
            loadData()
            updateSelectionSummary()
        }
    }

    override fun onPause() {
        pausedSinceCreate = true
        super.onPause()
    }

    private fun buildShell() {
        val settingsUi = ui!!
        toolbar = settingsUi.toolbar("回收站") { finish() }
        clearSelectionBtn = settingsUi.label("清空选择", 13, BudgetUiKit.fabContentColor(settingsUi), true).apply {
            background = settingsUi.shape(BudgetUiKit.fabContainerColor(settingsUi), 16f)
            visibility = View.GONE
            setOnClickListener {
                selectedIds.clear()
                trashAdapter.notifyDataSetChanged()
                updateSelectionSummary()
            }
        }
        settingsUi.pad(clearSelectionBtn, 12, 6, 12, 6)
        val clearLp = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = settingsUi.dp(12f) }
        toolbar.addView(clearSelectionBtn, clearLp)
        root.addView(toolbar, LinearLayout.LayoutParams(-1, -2))

        root.addView(
            RecycleBinTabs.build(this, settingsUi, RecycleBinTabs.TAB_BILLS),
            LinearLayout.LayoutParams(-1, -2)
        )

        val summaryRow = settingsUi.row()
        settingsUi.pad(summaryRow, 16, 4, 16, 6)
        summaryCountLabel = settingsUi.label("共 0 笔已删除账单", 12, settingsUi.muted, false)
        summaryRow.addView(summaryCountLabel, LinearLayout.LayoutParams(0, -2, 1f))
        summarySelectedLabel = settingsUi.label("已选 0 笔", 12, settingsUi.muted, false).apply {
            gravity = Gravity.END
        }
        summaryRow.addView(summarySelectedLabel)
        root.addView(summaryRow, LinearLayout.LayoutParams(-1, -2))

        val listHost = FrameLayout(this)
        trashAdapter = TrashAdapter()
        billRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BillRecycleBinActivity)
            clipToPadding = false
            setPadding(settingsUi.dp(12f), settingsUi.dp(4f), settingsUi.dp(12f), settingsUi.dp(12f))
            adapter = trashAdapter
        }
        listHost.addView(billRecycler, FrameLayout.LayoutParams(-1, -1))

        emptyView = buildEmptyState().apply { visibility = View.GONE }
        listHost.addView(emptyView, FrameLayout.LayoutParams(-1, -1))
        root.addView(listHost, LinearLayout.LayoutParams(-1, 0, 1f))

        root.addView(buildBottomBar(), LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildEmptyState(): LinearLayout {
        val settingsUi = ui!!
        val box = settingsUi.col().apply { gravity = Gravity.CENTER }
        settingsUi.pad(box, 24, 32, 24, 32)
        val lottie = LottieAnimationView(this).apply {
            setAnimation("reference_puzzle.json")
            repeatCount = LottieDrawable.INFINITE
            playAnimation()
        }
        box.addView(lottie, LinearLayout.LayoutParams(settingsUi.dp(160f), settingsUi.dp(160f)))
        settingsUi.gap(box, 12)
        val title = settingsUi.label("回收站暂无账单", 15, settingsUi.text, true).apply { gravity = Gravity.CENTER }
        box.addView(title)
        settingsUi.gap(box, 4)
        val sub = settingsUi.label("删除的账单会保留在这里，可恢复或永久删除", 13, settingsUi.muted, false).apply {
            gravity = Gravity.CENTER
        }
        box.addView(sub)
        return box
    }

    private fun buildBottomBar(): LinearLayout {
        val settingsUi = ui!!
        val wrapper = settingsUi.col()
        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor(if (settingsUi.dark) "#272A2F" else "#E1E2E8"))
        }
        wrapper.addView(divider, LinearLayout.LayoutParams(-1, settingsUi.dp(1f)))

        val bar = settingsUi.row().apply {
            setBackgroundColor(Color.parseColor(if (settingsUi.dark) "#1D2024" else "#ECEEF4"))
        }
        settingsUi.pad(bar, 12, 8, 16, 8)

        selectAllCheck = MaterialCheckBox(this).apply {
            text = "全选"
            textSize = 14f
            setTextColor(settingsUi.text)
            buttonTintList = BudgetUiKit.checkTintList(settingsUi)
            setOnCheckedChangeListener { _, isChecked ->
                if (updatingSelectAll) return@setOnCheckedChangeListener
                if (isChecked) {
                    for (bill in trashedBills) selectedIds.add(bill.id)
                } else {
                    for (bill in trashedBills) selectedIds.remove(bill.id)
                }
                trashAdapter.notifyDataSetChanged()
                updateSelectionSummary()
            }
        }
        bar.addView(selectAllCheck, LinearLayout.LayoutParams(-2, -2))

        val summaryCol = settingsUi.col().apply { gravity = Gravity.END }
        bottomSelectedCount = settingsUi.label("已选 0 笔", 14, settingsUi.text, true).apply {
            gravity = Gravity.END
        }
        summaryCol.addView(bottomSelectedCount)
        bottomSelectedTotal = settingsUi.label("点击账单行勾选", 12, settingsUi.muted, false).apply {
            gravity = Gravity.END
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        summaryCol.addView(bottomSelectedTotal)
        val sumLp = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = settingsUi.dp(8f) }
        bar.addView(summaryCol, sumLp)

        restoreBtn = settingsUi.primaryButton("恢复") { confirmRestore() }.apply {
            textSize = 14f
            cornerRadius = settingsUi.dp(20f)
            minimumHeight = settingsUi.dp(44f)
        }
        val restoreLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = settingsUi.dp(10f) }
        bar.addView(restoreBtn, restoreLp)

        deleteBtn = settingsUi.outlinedButton("永久删除") { confirmDelete() }.apply {
            textSize = 14f
            cornerRadius = settingsUi.dp(20f)
            minimumHeight = settingsUi.dp(44f)
        }
        val deleteLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = settingsUi.dp(8f) }
        bar.addView(deleteBtn, deleteLp)

        wrapper.addView(bar, LinearLayout.LayoutParams(-1, -2))
        return wrapper
    }

    private fun loadData() {
        accountNames.clear()
        trashedBills.clear()
        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            categoryLookup = CategoryStore.byId(db)
            try {
                db.rawQuery("SELECT id, name FROM asset_accounts ORDER BY sort_order, rowid", null).use { c ->
                    while (c.moveToNext()) accountNames[c.getString(0)] = c.getString(1)
                }
            } catch (_: Exception) {
            }
            try {
                db.rawQuery("SELECT id, raw FROM recycled_accounts", null).use { c ->
                    while (c.moveToNext()) {
                        try {
                            val acc = JSONObject(c.getString(1))
                            val name = acc.optString("name", "")
                            if (name.isNotEmpty()) accountNames.putIfAbsent(c.getString(0), name)
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            }
            trashedBills.addAll(BillRecycleBin.loadTrashed(db, categoryLookup, accountNames))
        } catch (e: Exception) {
            Toast.makeText(this, "读取回收站失败：${e.message}", Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }
        val validIds = LinkedHashSet<String>()
        for (bill in trashedBills) validIds.add(bill.id)
        selectedIds.retainAll(validIds)
        trashAdapter.notifyDataSetChanged()
        val empty = trashedBills.isEmpty()
        billRecycler.visibility = if (empty) View.GONE else View.VISIBLE
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
    }

    private fun updateSelectionSummary() {
        val settingsUi = ui ?: return
        summaryCountLabel.text = "共 ${trashedBills.size} 笔已删除账单"
        val selectedCount = selectedIds.size
        summarySelectedLabel.text = "已选 $selectedCount 笔"
        summarySelectedLabel.setTextColor(if (selectedCount > 0) settingsUi.accent else settingsUi.muted)
        summarySelectedLabel.setTypeface(null, if (selectedCount > 0) Typeface.BOLD else Typeface.NORMAL)
        clearSelectionBtn.visibility = if (selectedCount > 0) View.VISIBLE else View.GONE

        updatingSelectAll = true
        selectAllCheck.isEnabled = trashedBills.isNotEmpty()
        selectAllCheck.isChecked = trashedBills.isNotEmpty() && selectedCount == trashedBills.size
        updatingSelectAll = false

        var expenseSum = BigDecimal.ZERO
        var incomeSum = BigDecimal.ZERO
        for (bill in trashedBills) {
            if (!selectedIds.contains(bill.id)) continue
            if (bill.isIncome()) incomeSum = incomeSum.add(bill.numericAmount)
            else expenseSum = expenseSum.add(bill.numericAmount)
        }
        bottomSelectedCount.text = "已选 $selectedCount 笔"
        bottomSelectedTotal.text = when {
            selectedCount == 0 -> "点击账单行勾选"
            expenseSum.signum() > 0 && incomeSum.signum() > 0 ->
                "支 ¥${formatMoney(expenseSum)} · 收 ¥${formatMoney(incomeSum)}"
            incomeSum.signum() > 0 -> "收入 ¥${formatMoney(incomeSum)}"
            else -> "支出 ¥${formatMoney(expenseSum)}"
        }

        val canAct = selectedCount > 0
        restoreBtn.isEnabled = canAct
        restoreBtn.backgroundTintList = ColorStateList.valueOf(
            if (canAct) settingsUi.accent else BudgetUiKit.surfaceHighColor(settingsUi)
        )
        restoreBtn.setTextColor(if (canAct) BudgetUiKit.onPrimaryColor(settingsUi) else settingsUi.muted)
        deleteBtn.isEnabled = canAct
        deleteBtn.setTextColor(if (canAct) BudgetUiKit.errorColor(settingsUi) else settingsUi.muted)
        deleteBtn.strokeColor = ColorStateList.valueOf(
            if (canAct) BudgetUiKit.errorColor(settingsUi) else BudgetUiKit.outlineVariantColor(settingsUi)
        )
        deleteBtn.rippleColor = ColorStateList.valueOf(
            BudgetUiKit.softTint(if (canAct) BudgetUiKit.errorColor(settingsUi) else settingsUi.muted, settingsUi.dark)
        )
    }

    private fun confirmRestore() {
        if (selectedIds.isEmpty()) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("恢复 ${selectedIds.size} 笔账单？")
            .setMessage("恢复时会一并恢复仍在回收站中的关联账单和退款原单，并同步调整有关联账户的余额。确定继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ -> runRestore() }
            .create()
        styleConfirm(dialog, false)
        dialog.show()
    }

    private fun runRestore() {
        val targets = ArrayList<String>()
        for (bill in trashedBills) {
            if (selectedIds.contains(bill.id)) targets.add(bill.id)
        }
        var restored = 0
        var firstError: String? = null
        var failed = 0
        for (id in targets) {
            try {
                restored += BillRecycleBin.restore(this, id)
            } catch (e: Exception) {
                failed++
                if (firstError == null) firstError = e.message
            }
        }
        selectedIds.clear()
        loadData()
        updateSelectionSummary()
        val message = if (failed == 0) {
            "已恢复 $restored 笔账单。"
        } else {
            "已恢复 $restored 笔；$failed 笔失败：$firstError"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun confirmDelete() {
        if (selectedIds.isEmpty()) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("永久删除 ${selectedIds.size} 笔账单？")
            .setMessage("永久删除后无法从回收站恢复，确定删除？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ -> runDelete() }
            .create()
        styleConfirm(dialog, true)
        dialog.show()
    }

    private fun runDelete() {
        val targets = ArrayList<String>()
        for (bill in trashedBills) {
            if (selectedIds.contains(bill.id)) targets.add(bill.id)
        }
        var deleted = 0
        var firstError: String? = null
        var failed = 0
        for (id in targets) {
            try {
                BillRecycleBin.permanentDelete(this, id)
                deleted++
            } catch (e: Exception) {
                failed++
                if (firstError == null) firstError = e.message
            }
        }
        selectedIds.clear()
        loadData()
        updateSelectionSummary()
        val message = if (failed == 0) {
            "已永久删除 $deleted 笔账单。"
        } else {
            "已删除 $deleted 笔；$failed 笔失败：$firstError"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun styleConfirm(dialog: AlertDialog, destructive: Boolean) {
        val settingsUi = ui ?: return
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(
                if (destructive) BudgetUiKit.errorColor(settingsUi) else settingsUi.accent
            )
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(settingsUi.muted)
        }
    }

    private fun rowBackground(selected: Boolean): RippleDrawable {
        val settingsUi = ui!!
        val base = if (selected) {
            BudgetUiKit.outlinedBg(settingsUi.accentSoft, settingsUi.accent, settingsUi.dp(1.5f), settingsUi.dp(14f))
        } else {
            settingsUi.shape(settingsUi.surface, 14f)
        }
        val mask = settingsUi.shape(Color.WHITE, 14f)
        return RippleDrawable(
            ColorStateList.valueOf(BudgetUiKit.softTint(settingsUi.accent, settingsUi.dark)),
            base,
            mask
        )
    }

    private inner class TrashHolder(
        val row: LinearLayout,
        val checkBox: MaterialCheckBox,
        val iconCircle: ImageView,
        val titleView: TextView,
        val subtitleView: TextView,
        val amountView: TextView,
        val categoryBadge: TextView,
        val rightCol: LinearLayout
    ) : RecyclerView.ViewHolder(row)

    private inner class TrashAdapter : RecyclerView.Adapter<TrashHolder>() {
        private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrashHolder {
            val settingsUi = ui!!
            val row = settingsUi.row().apply {
                minimumHeight = settingsUi.dp(66f)
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                    bottomMargin = settingsUi.dp(6f)
                }
            }
            settingsUi.pad(row, 8, 10, 14, 10)

            val cb = MaterialCheckBox(this@BillRecycleBinActivity).apply {
                buttonTintList = BudgetUiKit.checkTintList(settingsUi)
                isClickable = false
                isFocusable = false
            }
            row.addView(cb, LinearLayout.LayoutParams(-2, -2))

            val p = settingsUi.dp(6f)
            val iconCircle = ImageView(this@BillRecycleBinActivity).apply {
                setPadding(p, p, p, p)
            }
            val iconLp = LinearLayout.LayoutParams(settingsUi.dp(32f), settingsUi.dp(32f)).apply {
                leftMargin = settingsUi.dp(2f)
                rightMargin = settingsUi.dp(10f)
            }
            row.addView(iconCircle, iconLp)

            val info = settingsUi.col()
            val titleTv = settingsUi.label("", 15, settingsUi.text, true).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            info.addView(titleTv)

            val subTv = settingsUi.label("", 12, settingsUi.muted, false).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            settingsUi.pad(subTv, 0, 3, 0, 0)
            info.addView(subTv)
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val rightCol = settingsUi.col().apply { gravity = Gravity.END }
            val amtTv = settingsUi.label("", 15, settingsUi.text, true).apply {
                gravity = Gravity.END
                isSingleLine = true
            }
            rightCol.addView(amtTv)

            val catBadge = settingsUi.label("", 11, settingsUi.muted, false).apply {
                gravity = Gravity.CENTER
            }
            settingsUi.pad(catBadge, 7, 2, 7, 2)
            val badgeLp = LinearLayout.LayoutParams(-2, -2).apply { topMargin = settingsUi.dp(4f) }
            rightCol.addView(catBadge, badgeLp)

            val rightLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = settingsUi.dp(8f) }
            row.addView(rightCol, rightLp)

            return TrashHolder(row, cb, iconCircle, titleTv, subTv, amtTv, catBadge, rightCol)
        }

        override fun onBindViewHolder(holder: TrashHolder, position: Int) {
            val settingsUi = ui!!
            val bill = trashedBills[position]
            val selected = selectedIds.contains(bill.id)

            holder.row.background = rowBackground(selected)
            holder.row.isSelected = selected
            holder.checkBox.isChecked = selected

            val income = bill.isIncome()
            val iconRes = CategoryStore.iconResource(categoryLookup, bill.categoryId, income)
            val iconSeed = Math.abs((bill.categoryName + bill.transactionType).hashCode())
            val iconTint = if (selected) settingsUi.accent else BudgetUiKit.resolveIconColor(iconSeed)
            holder.iconCircle.setImageResource(iconRes)
            holder.iconCircle.imageTintList = ColorStateList.valueOf(iconTint)
            holder.iconCircle.background = BudgetUiKit.pillBg(
                if (selected) settingsUi.surface else BudgetUiKit.softTint(iconTint, settingsUi.dark),
                settingsUi.dp(32f)
            )

            holder.titleView.text = bill.displayTitle()
            holder.titleView.setTextColor(if (selected) settingsUi.accent else settingsUi.text)

            val sub = StringBuilder(timeFmt.format(Date(bill.transactionTime)))
            if (!bill.accountLabel.isNullOrEmpty()) sub.append(" · ").append(bill.accountLabel)
            sub.append("\n删除于 ").append(timeFmt.format(Date(bill.deletedAt)))
            holder.subtitleView.text = sub.toString()

            val prefix = if (income) "+" else "−"
            val amtColor = if (income) BudgetUiKit.okColor(settingsUi) else BudgetUiKit.errorColor(settingsUi)
            val amountText = "$prefix¥${bill.amount}"
            holder.amountView.text = amountText
            holder.amountView.setTextColor(amtColor)

            holder.categoryBadge.text = bill.categoryName
            holder.categoryBadge.setTextColor(if (selected) settingsUi.accent else settingsUi.muted)
            holder.categoryBadge.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            holder.categoryBadge.background = settingsUi.shape(
                if (selected) settingsUi.surface else BudgetUiKit.surfaceHighColor(settingsUi),
                8f
            )

            // Binds run inside RecyclerView layout, where wrap-content re-measure is dropped;
            // pin the column width so long amounts are never clipped.
            val amountWidth = Math.ceil(holder.amountView.paint.measureText(amountText).toDouble()).toInt()
            val badgeWidth = Math.ceil(holder.categoryBadge.paint.measureText(bill.categoryName).toDouble()).toInt() +
                holder.categoryBadge.paddingLeft +
                holder.categoryBadge.paddingRight
            holder.rightCol.layoutParams.width = Math.max(amountWidth, badgeWidth)

            holder.row.contentDescription = "${bill.displayTitle()} $prefix¥${bill.amount}" +
                if (selected) " 已选中" else " 未选中"
            holder.row.setOnClickListener {
                @Suppress("DEPRECATION")
                val adapterPos = holder.adapterPosition
                if (adapterPos == RecyclerView.NO_POSITION) return@setOnClickListener
                val current = trashedBills[adapterPos]
                if (selectedIds.contains(current.id)) {
                    selectedIds.remove(current.id)
                } else {
                    selectedIds.add(current.id)
                }
                notifyItemChanged(adapterPos)
                updateSelectionSummary()
            }
        }

        override fun getItemCount(): Int = trashedBills.size
    }
}
