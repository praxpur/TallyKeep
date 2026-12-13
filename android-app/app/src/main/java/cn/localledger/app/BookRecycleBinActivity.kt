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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen book recycle bin, third tab of the shared 明细 / 账本 / 账户 recycle bin. */
class BookRecycleBinActivity : Activity() {
    companion object {
        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, BookRecycleBinActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    /** One trashed book with the live bill count that belongs to it. */
    class TrashedBook(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val templateLabel: String,
        @JvmField val currency: String,
        @JvmField val coverColor: Int,
        @JvmField val deletedAt: Long,
        @JvmField val billCount: Int
    )

    private var ui: SettingsUi? = null
    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var clearSelectionBtn: TextView
    private lateinit var summaryCountLabel: TextView
    private lateinit var summarySelectedLabel: TextView
    private lateinit var bookRecycler: RecyclerView
    private lateinit var emptyView: LinearLayout
    private lateinit var trashAdapter: TrashAdapter
    private lateinit var selectAllCheck: MaterialCheckBox
    private lateinit var bottomSelectedCount: TextView
    private lateinit var bottomHint: TextView
    private lateinit var restoreBtn: MaterialButton
    private lateinit var deleteBtn: MaterialButton

    private var updatingSelectAll = false
    private var pausedSinceCreate = false

    private val selectedIds = LinkedHashSet<String>()
    private val trashedBooks = ArrayList<TrashedBook>()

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
            RecycleBinTabs.build(this, settingsUi, RecycleBinTabs.TAB_BOOKS),
            LinearLayout.LayoutParams(-1, -2)
        )

        val summaryRow = settingsUi.row()
        settingsUi.pad(summaryRow, 16, 4, 16, 6)
        summaryCountLabel = settingsUi.label("共 0 个已删除账本", 12, settingsUi.muted, false)
        summaryRow.addView(summaryCountLabel, LinearLayout.LayoutParams(0, -2, 1f))
        summarySelectedLabel = settingsUi.label("已选 0 个", 12, settingsUi.muted, false).apply {
            gravity = Gravity.END
        }
        summaryRow.addView(summarySelectedLabel)
        root.addView(summaryRow, LinearLayout.LayoutParams(-1, -2))

        val listHost = FrameLayout(this)
        trashAdapter = TrashAdapter()
        bookRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BookRecycleBinActivity)
            clipToPadding = false
            setPadding(settingsUi.dp(12f), settingsUi.dp(4f), settingsUi.dp(12f), settingsUi.dp(12f))
            adapter = trashAdapter
        }
        listHost.addView(bookRecycler, FrameLayout.LayoutParams(-1, -1))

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
        val title = settingsUi.label("回收站暂无账本", 15, settingsUi.text, true).apply { gravity = Gravity.CENTER }
        box.addView(title)
        settingsUi.gap(box, 4)
        val sub = settingsUi.label("删除的账本会保留在这里，可恢复或永久删除", 13, settingsUi.muted, false).apply {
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
                    for (book in trashedBooks) selectedIds.add(book.id)
                } else {
                    for (book in trashedBooks) selectedIds.remove(book.id)
                }
                trashAdapter.notifyDataSetChanged()
                updateSelectionSummary()
            }
        }
        bar.addView(selectAllCheck, LinearLayout.LayoutParams(-2, -2))

        val summaryCol = settingsUi.col().apply { gravity = Gravity.END }
        bottomSelectedCount = settingsUi.label("已选 0 个", 14, settingsUi.text, true).apply {
            gravity = Gravity.END
        }
        summaryCol.addView(bottomSelectedCount)
        bottomHint = settingsUi.label("点击账本行勾选", 12, settingsUi.muted, false).apply {
            gravity = Gravity.END
            isSingleLine = true
        }
        summaryCol.addView(bottomHint)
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
        trashedBooks.clear()
        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            val billCounts = BookStore.countBillsByBook(db)
            for (book in BookStore.list(db, true)) {
                if (!book.isDeleted) continue
                trashedBooks.add(
                    TrashedBook(
                        book.id,
                        book.name,
                        BookStore.templateLabel(book.templateType),
                        book.currencyCode,
                        book.coverColor,
                        book.deletedAt,
                        billCounts[book.id] ?: 0
                    )
                )
            }
        } catch (e: Exception) {
            Toast.makeText(this, "读取回收站失败：${e.message}", Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }
        val validIds = LinkedHashSet<String>()
        for (book in trashedBooks) validIds.add(book.id)
        selectedIds.retainAll(validIds)
        trashAdapter.notifyDataSetChanged()
        val empty = trashedBooks.isEmpty()
        bookRecycler.visibility = if (empty) View.GONE else View.VISIBLE
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
    }

    private fun updateSelectionSummary() {
        val settingsUi = ui ?: return
        summaryCountLabel.text = "共 ${trashedBooks.size} 个已删除账本"
        val selectedCount = selectedIds.size
        summarySelectedLabel.text = "已选 $selectedCount 个"
        summarySelectedLabel.setTextColor(if (selectedCount > 0) settingsUi.accent else settingsUi.muted)
        summarySelectedLabel.setTypeface(null, if (selectedCount > 0) Typeface.BOLD else Typeface.NORMAL)
        clearSelectionBtn.visibility = if (selectedCount > 0) View.VISIBLE else View.GONE

        updatingSelectAll = true
        selectAllCheck.isEnabled = trashedBooks.isNotEmpty()
        selectAllCheck.isChecked = trashedBooks.isNotEmpty() && selectedCount == trashedBooks.size
        updatingSelectAll = false

        bottomSelectedCount.text = "已选 $selectedCount 个"
        bottomHint.text = if (selectedCount == 0) "点击账本行勾选" else "恢复后账本内账单一并回来"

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
            .setTitle("恢复 ${selectedIds.size} 个账本？")
            .setMessage("恢复后账本会重新出现在账本列表，账本内账单不受影响。确定继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ -> runRestore() }
            .create()
        styleConfirm(dialog, false)
        dialog.show()
    }

    private fun runRestore() {
        val targets = ArrayList<String>()
        for (book in trashedBooks) {
            if (selectedIds.contains(book.id)) targets.add(book.id)
        }
        var restored = 0
        var firstError: String? = null
        var failed = 0
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            for (id in targets) {
                try {
                    if (!BookStore.restore(db, id)) throw IllegalStateException("账本不存在")
                    restored++
                } catch (e: Exception) {
                    failed++
                    if (firstError == null) firstError = e.message
                }
            }
        } finally {
            ledger.close()
        }
        selectedIds.clear()
        if (restored > 0) LedgerWidgets.refreshAllAsync(this)
        loadData()
        updateSelectionSummary()
        val message = if (failed == 0) {
            "已恢复 $restored 个账本。"
        } else {
            "已恢复 $restored 个；$failed 个失败：$firstError"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun confirmDelete() {
        if (selectedIds.isEmpty()) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("永久删除 ${selectedIds.size} 个账本？")
            .setMessage("永久删除后账本无法恢复；账本内的账单和应收应付记录将自动归入默认账本「日常账本」。确定删除？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ -> runDelete() }
            .create()
        styleConfirm(dialog, true)
        dialog.show()
    }

    private fun runDelete() {
        val targets = ArrayList<String>()
        for (book in trashedBooks) {
            if (selectedIds.contains(book.id)) targets.add(book.id)
        }
        var deleted = 0
        var firstError: String? = null
        var failed = 0
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            for (id in targets) {
                try {
                    if (!BookStore.deletePermanently(db, id)) throw IllegalStateException("账本不存在")
                    deleted++
                } catch (e: Exception) {
                    failed++
                    if (firstError == null) firstError = e.message
                }
            }
        } finally {
            ledger.close()
        }
        selectedIds.clear()
        if (deleted > 0) LedgerWidgets.refreshAllAsync(this)
        loadData()
        updateSelectionSummary()
        val message = if (failed == 0) {
            "已永久删除 $deleted 个账本。"
        } else {
            "已删除 $deleted 个；$failed 个失败：$firstError"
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
        val coverIcon: ImageView,
        val titleView: TextView,
        val subtitleView: TextView,
        val countView: TextView,
        val templateBadge: TextView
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

            val cb = MaterialCheckBox(this@BookRecycleBinActivity).apply {
                buttonTintList = BudgetUiKit.checkTintList(settingsUi)
                isClickable = false
                isFocusable = false
            }
            row.addView(cb, LinearLayout.LayoutParams(-2, -2))

            val p = settingsUi.dp(6f)
            val cover = ImageView(this@BookRecycleBinActivity).apply {
                setImageResource(R.drawable.reference_ic_book_outline)
                imageTintList = ColorStateList.valueOf(Color.WHITE)
                setPadding(p, p, p, p)
            }
            val coverLp = LinearLayout.LayoutParams(settingsUi.dp(32f), settingsUi.dp(32f)).apply {
                leftMargin = settingsUi.dp(2f)
                rightMargin = settingsUi.dp(10f)
            }
            row.addView(cover, coverLp)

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
            val countTv = settingsUi.label("", 15, settingsUi.text, true).apply {
                gravity = Gravity.END
                isSingleLine = true
            }
            rightCol.addView(countTv)

            val templateTv = settingsUi.label("", 11, settingsUi.muted, false).apply {
                gravity = Gravity.CENTER
            }
            settingsUi.pad(templateTv, 7, 2, 7, 2)
            val badgeLp = LinearLayout.LayoutParams(-2, -2).apply { topMargin = settingsUi.dp(4f) }
            rightCol.addView(templateTv, badgeLp)

            val rightLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = settingsUi.dp(8f) }
            row.addView(rightCol, rightLp)

            return TrashHolder(row, cb, cover, titleTv, subTv, countTv, templateTv)
        }

        override fun onBindViewHolder(holder: TrashHolder, position: Int) {
            val settingsUi = ui!!
            val book = trashedBooks[position]
            val selected = selectedIds.contains(book.id)

            holder.row.background = rowBackground(selected)
            holder.row.isSelected = selected
            holder.checkBox.isChecked = selected

            holder.coverIcon.background = settingsUi.shape(if (selected) settingsUi.accent else book.coverColor, 10f)

            holder.titleView.text = book.name
            holder.titleView.setTextColor(if (selected) settingsUi.accent else settingsUi.text)

            val sub = StringBuilder(book.templateLabel).append(" · ").append(book.currency)
            sub.append("\n删除于 ").append(timeFmt.format(Date(book.deletedAt)))
            holder.subtitleView.text = sub.toString()

            val countText = "${book.billCount} 笔账单"
            holder.countView.text = countText
            holder.countView.setTextColor(if (selected) settingsUi.accent else settingsUi.text)

            holder.templateBadge.text = book.currency
            holder.templateBadge.setTextColor(if (selected) settingsUi.accent else settingsUi.muted)
            holder.templateBadge.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            holder.templateBadge.background = settingsUi.shape(
                if (selected) settingsUi.surface else BudgetUiKit.surfaceHighColor(settingsUi),
                8f
            )

            holder.row.contentDescription = "${book.name} $countText" + if (selected) " 已选中" else " 未选中"
            holder.row.setOnClickListener {
                @Suppress("DEPRECATION")
                val adapterPos = holder.adapterPosition
                if (adapterPos == RecyclerView.NO_POSITION) return@setOnClickListener
                val current = trashedBooks[adapterPos]
                if (selectedIds.contains(current.id)) {
                    selectedIds.remove(current.id)
                } else {
                    selectedIds.add(current.id)
                }
                notifyItemChanged(adapterPos)
                updateSelectionSummary()
            }
        }

        override fun getItemCount(): Int = trashedBooks.size
    }
}
