package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Multi-book (多账本) management screen: switch active book, create from templates, edit, and recycle bin. */
class BooksActivity : Activity() {

    private class TemplatePreset(val type: String, val label: String, val defaultColor: Int)

    private var ui: SettingsUi? = null
    private var listContainer: LinearLayout? = null
    private var trashHeaderBtn: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        val sUi = SettingsUi.create(this)
        ui = sUi
        val root = sUi.applyWindow()

        val bar = sUi.toolbar("多账本管理") { finish() }
        val trashBtn = sUi.label("回收站", 14, sUi.accent, true)
        trashHeaderBtn = trashBtn
        sUi.pad(trashBtn, 12, 10, 16, 10)
        trashBtn.setOnClickListener { showTrashDialog() }
        bar.addView(trashBtn, LinearLayout.LayoutParams(-2, -2))
        root.addView(bar)

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        val container = sUi.col()
        listContainer = container
        sUi.pad(container, 12, 8, 12, 88)
        scroll.addView(container)
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val primaryContainer = Color.parseColor(if (sUi.dark) "#184974" else "#D1E4FF")
        val onPrimaryContainer = Color.parseColor(if (sUi.dark) "#D1E4FF" else "#184974")
        val fab = ExtendedFloatingActionButton(this)
        fab.text = "新建账本"
        fab.setIconResource(R.drawable.reference_ic_action_add)
        fab.iconTint = ColorStateList.valueOf(onPrimaryContainer)
        fab.setTextColor(onPrimaryContainer)
        fab.backgroundTintList = ColorStateList.valueOf(primaryContainer)
        fab.rippleColor = ColorStateList.valueOf((sUi.accent and 0x00FFFFFF) or (30 shl 24))
        fab.setOnClickListener { showCreateDialog() }
        val fabLp = FrameLayout.LayoutParams(-2, -2)
        fabLp.gravity = Gravity.BOTTOM or Gravity.END
        fabLp.setMargins(sUi.dp(16f), sUi.dp(16f), sUi.dp(16f), sUi.dp(16f))
        stage.addView(fab, fabLp)

        setContentView(root)
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        reload()
    }

    private fun reload() {
        val sUi = ui ?: return
        val container = listContainer ?: return
        container.removeAllViews()

        val activeBooks = ArrayList<BookStore.Book>()
        val trashedBooks = ArrayList<BookStore.Book>()
        val billCounts: Map<String, Int>
        val activeBookId: String

        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            BookStore.ensure(db)
            activeBookId = BookStore.getActiveBook(this, db).id
            for (b in BookStore.list(db, true)) {
                if (b.isDeleted) trashedBooks.add(b)
                else activeBooks.add(b)
            }
            billCounts = BookStore.countBillsByBook(db)
        } finally {
            ledger.close()
        }

        trashHeaderBtn?.text = if (trashedBooks.isEmpty()) "回收站" else "回收站 (${trashedBooks.size})"

        if (activeBooks.isEmpty()) {
            val empty = sUi.col()
            empty.gravity = Gravity.CENTER_HORIZONTAL
            sUi.pad(empty, 24, 64, 24, 48)
            val lottie = LottieAnimationView(this)
            lottie.setAnimation("reference_puzzle.json")
            lottie.repeatCount = LottieDrawable.INFINITE
            lottie.playAnimation()
            empty.addView(lottie, LinearLayout.LayoutParams(sUi.dp(180f), sUi.dp(180f)))
            sUi.gap(empty, 12)
            val emptyTv = sUi.label("暂无账本", 13, sUi.muted, false)
            emptyTv.gravity = Gravity.CENTER
            empty.addView(emptyTv)
            container.addView(empty, LinearLayout.LayoutParams(-1, -2))
            return
        }

        val count = activeBooks.size
        for (i in 0 until count) {
            val book = activeBooks[i]
            val bills = billCounts[book.id] ?: 0
            val isActive = book.id == activeBookId
            container.addView(
                buildBookCard(book, bills, isActive, count > 1),
                LinearLayout.LayoutParams(-1, -2)
            )
            if (i < count - 1) sUi.gap(container, 12)
        }
    }

    private fun buildBookCard(
        book: BookStore.Book,
        billCount: Int,
        isActive: Boolean,
        canTrash: Boolean
    ): View {
        val sUi = ui!!
        val outlineColor = Color.parseColor(if (sUi.dark) "#42474E" else "#C3C7CF")
        val card = MaterialCardView(this)
        card.radius = sUi.dp(12f).toFloat()
        card.cardElevation = 0f
        card.setCardBackgroundColor(sUi.surface)
        card.strokeWidth = sUi.dp(1f)
        card.strokeColor = outlineColor

        val layout = sUi.col()

        val coverCard = MaterialCardView(this)
        coverCard.radius = sUi.dp(12f).toFloat()
        coverCard.cardElevation = 0f
        coverCard.strokeWidth = 0

        val coverBox = FrameLayout(this)
        val coverBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(book.coverColor, darkenColor(book.coverColor, 0.72f))
        )
        coverBg.cornerRadius = sUi.dp(12f).toFloat()
        coverBox.background = coverBg

        val mask = View(this)
        mask.setBackgroundColor(Color.parseColor(if (sUi.dark) "#55000000" else "#26000000"))
        coverBox.addView(mask, FrameLayout.LayoutParams(-1, -1))

        if (isActive) {
            val badge = sUi.row()
            badge.background = sUi.shape(Color.parseColor("#4D000000"), 8f)
            sUi.pad(badge, 6, 2, 6, 2)

            val dot = View(this)
            val dotBg = GradientDrawable()
            dotBg.shape = GradientDrawable.OVAL
            dotBg.setColor(Color.parseColor("#CCFFFFFF"))
            dot.background = dotBg
            val dotLp = LinearLayout.LayoutParams(sUi.dp(6f), sUi.dp(6f))
            dotLp.rightMargin = sUi.dp(4f)
            badge.addView(dot, dotLp)

            val tvUse = sUi.label("当前使用", 12, Color.parseColor("#E5FFFFFF"), false)
            badge.addView(tvUse)

            val badgeLp = FrameLayout.LayoutParams(-2, -2)
            badgeLp.gravity = Gravity.TOP or Gravity.START
            badgeLp.setMargins(sUi.dp(8f), sUi.dp(8f), sUi.dp(8f), sUi.dp(8f))
            coverBox.addView(badge, badgeLp)
        } else if (book.isDefault) {
            val defaultBadge = sUi.label("默认账本", 11, Color.parseColor("#E5FFFFFF"), false)
            defaultBadge.background = sUi.shape(Color.parseColor("#4D000000"), 8f)
            sUi.pad(defaultBadge, 6, 2, 6, 2)
            val badgeLp = FrameLayout.LayoutParams(-2, -2)
            badgeLp.gravity = Gravity.TOP or Gravity.START
            badgeLp.setMargins(sUi.dp(8f), sUi.dp(8f), sUi.dp(8f), sUi.dp(8f))
            coverBox.addView(defaultBadge, badgeLp)
        }

        coverCard.addView(coverBox, FrameLayout.LayoutParams(-1, sUi.dp(150f)))
        layout.addView(coverCard, LinearLayout.LayoutParams(-1, sUi.dp(150f)))

        val bottomRow = sUi.row()
        val infoRowLp = LinearLayout.LayoutParams(-1, -2)
        infoRowLp.leftMargin = sUi.dp(12f)
        infoRowLp.rightMargin = sUi.dp(4f)

        val info = sUi.col()
        val nameTv = sUi.label(book.name, 15, sUi.text, false)
        nameTv.isSingleLine = true
        nameTv.ellipsize = TextUtils.TruncateAt.END
        info.addView(nameTv)

        val sub = StringBuilder()
        sub.append(BookStore.templateLabel(book.templateType))
            .append(" · ")
            .append(book.currencyCode)
            .append(" · ")
            .append(billCount)
            .append(" 笔账单")
        if (book.note.isNotEmpty()) {
            sub.append(" · ").append(book.note)
        }
        val subTv = sUi.label(sub.toString(), 11, sUi.muted, false)
        subTv.isSingleLine = true
        subTv.ellipsize = TextUtils.TruncateAt.END
        sUi.pad(subTv, 0, 2, 0, 0)
        info.addView(subTv)

        val infoLp = LinearLayout.LayoutParams(0, -2, 1f)
        infoLp.topMargin = sUi.dp(8f)
        infoLp.bottomMargin = sUi.dp(8f)
        bottomRow.addView(info, infoLp)

        val editBtn = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle)
        editBtn.text = "编辑"
        editBtn.textSize = 13f
        editBtn.setTextColor(sUi.accent)
        editBtn.setBackgroundColor(Color.TRANSPARENT)
        editBtn.rippleColor = ColorStateList.valueOf((sUi.accent and 0x00FFFFFF) or (30 shl 24))
        editBtn.minWidth = 0
        editBtn.minimumWidth = 0
        editBtn.setPadding(sUi.dp(12f), 0, sUi.dp(12f), 0)
        editBtn.setOnClickListener { showEditDialog(book, canTrash) }
        bottomRow.addView(editBtn, LinearLayout.LayoutParams(-2, -2))

        layout.addView(bottomRow, infoRowLp)
        card.addView(layout, FrameLayout.LayoutParams(-1, -2))

        card.setOnClickListener {
            if (!isActive) {
                BookStore.setActiveBookId(this, book.id)
                LedgerWidgets.refreshAllAsync(this)
                Toast.makeText(this, "已切换到「${book.name}」", Toast.LENGTH_SHORT).show()
                reload()
            } else {
                Toast.makeText(this, "当前已在使用「${book.name}」", Toast.LENGTH_SHORT).show()
            }
        }
        card.setOnLongClickListener {
            showBookActions(book, isActive, canTrash)
            true
        }

        return card
    }

    private fun showBookActions(book: BookStore.Book, isActive: Boolean, canTrash: Boolean) {
        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()

        if (!isActive) {
            labels.add("设为当前账本")
            actions.add(Runnable {
                BookStore.setActiveBookId(this, book.id)
                LedgerWidgets.refreshAllAsync(this)
                Toast.makeText(this, "已切换到「${book.name}」", Toast.LENGTH_SHORT).show()
                reload()
            })
        }

        labels.add("编辑账本")
        actions.add(Runnable { showEditDialog(book) })

        if (!book.isDefault && canTrash) {
            labels.add("移入回收站")
            actions.add(Runnable { confirmMoveToTrash(book) })
        }

        labels.add("打开账本回收站")
        actions.add(Runnable { showTrashDialog() })

        MaterialAlertDialogBuilder(this)
            .setTitle(book.name)
            .setItems(labels.toTypedArray()) { _, which -> actions[which].run() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmMoveToTrash(book: BookStore.Book) {
        val sUi = ui!!
        MaterialAlertDialogBuilder(this)
            .setTitle("移入回收站")
            .setMessage("确定将账本「${book.name}」移入回收站吗？账单数据不会被删除，可随时恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("移入回收站") { _, _ ->
                val ok: Boolean
                val ledger = Ledger(this)
                try {
                    val db = ledger.writableDatabase
                    ok = BookStore.moveToTrash(db, book.id)
                } finally {
                    ledger.close()
                }
                if (ok) {
                    if (book.id == BookStore.getActiveBookId(this)) {
                        BookStore.setActiveBookId(this, BookStore.DEFAULT_BOOK_ID)
                    }
                    LedgerWidgets.refreshAllAsync(this)
                    Toast.makeText(this, "已移入回收站", Toast.LENGTH_SHORT).show()
                    reload()
                } else {
                    sUi.notice("无法移入回收站（默认账本或最后一个账本不可删除）。")
                }
            }
            .show()
    }

    private fun showCreateDialog() {
        showBookFormDialog(null, false)
    }

    private fun showEditDialog(editing: BookStore.Book) {
        showBookFormDialog(editing, false)
    }

    private fun showEditDialog(editing: BookStore.Book, canTrash: Boolean) {
        showBookFormDialog(editing, canTrash)
    }

    private fun showBookFormDialog(editing: BookStore.Book?, canTrash: Boolean) {
        val sUi = ui!!
        val isCreate = editing == null
        val form = sUi.col()
        sUi.pad(form, 20, 8, 20, 4)

        var selectedTemplate = if (isCreate) PRESETS[0].type else editing!!.templateType
        var selectedColor = if (isCreate) PRESETS[0].defaultColor else editing!!.coverColor

        val nameInput = EditText(this)
        nameInput.hint = "账本名称（最多 16 字）"
        nameInput.filters = arrayOf(InputFilter.LengthFilter(16))
        nameInput.isSingleLine = true
        nameInput.setText(if (isCreate) PRESETS[0].label else editing!!.name)
        nameInput.text?.let { nameInput.setSelection(it.length) }

        var userEditedName = !isCreate

        val colorSwatchContainer = sUi.row()
        var refreshColors: Runnable? = null

        if (isCreate) {
            form.addView(sUi.label("选择模板", 13, sUi.accent, true))
            sUi.gap(form, 6)

            val presetGrid = sUi.col()
            val presetChips = ArrayList<TextView>()
            var refreshPresets: Runnable? = null

            for (rowIdx in 0 until 2) {
                val chipRow = sUi.row()
                for (colIdx in 0 until 3) {
                    val idx = rowIdx * 3 + colIdx
                    val preset = PRESETS[idx]
                    val chip = sUi.label(preset.label, 12, sUi.text, false)
                    chip.gravity = Gravity.CENTER
                    sUi.pad(chip, 8, 8, 8, 8)
                    chip.setOnClickListener {
                        selectedTemplate = preset.type
                        selectedColor = preset.defaultColor
                        val current = nameInput.text?.toString()?.trim() ?: ""
                        if (!userEditedName || isPresetDefaultName(current)) {
                            nameInput.setText(preset.label)
                            nameInput.setSelection(preset.label.length)
                            userEditedName = false
                        }
                        refreshPresets?.run()
                        refreshColors?.run()
                    }
                    presetChips.add(chip)
                    val lp = LinearLayout.LayoutParams(0, -2, 1f)
                    if (colIdx < 2) lp.rightMargin = sUi.dp(6f)
                    chipRow.addView(chip, lp)
                }
                presetGrid.addView(chipRow)
                if (rowIdx == 0) sUi.gap(presetGrid, 6)
            }

            refreshPresets = Runnable {
                for (i in PRESETS.indices) {
                    val active = PRESETS[i].type == selectedTemplate
                    val chip = presetChips[i]
                    chip.background = sUi.shape(if (active) sUi.accentSoft else sUi.surface, 10f)
                    chip.setTextColor(if (active) sUi.accent else sUi.text)
                    chip.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
                }
            }
            refreshPresets.run()
            form.addView(presetGrid)
            sUi.gap(form, 12)
        }

        form.addView(sUi.label("账本名称", 13, sUi.accent, true))
        form.addView(nameInput)
        sUi.gap(form, 10)

        form.addView(sUi.label("封面颜色", 13, sUi.accent, true))
        sUi.gap(form, 6)
        val colorDots = ArrayList<TextView>()
        for (i in COVER_COLORS.indices) {
            val color = COVER_COLORS[i]
            val dot = TextView(this)
            dot.gravity = Gravity.CENTER
            dot.setTextColor(Color.WHITE)
            dot.textSize = 14f
            dot.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            dot.setOnClickListener {
                selectedColor = color
                refreshColors?.run()
            }
            colorDots.add(dot)
            val lp = LinearLayout.LayoutParams(sUi.dp(30f), sUi.dp(30f))
            if (i < COVER_COLORS.size - 1) lp.rightMargin = sUi.dp(8f)
            colorSwatchContainer.addView(dot, lp)
        }
        refreshColors = Runnable {
            for (i in COVER_COLORS.indices) {
                val c = COVER_COLORS[i]
                val selected = c == selectedColor
                val dot = colorDots[i]
                val bg = sUi.shape(c, 15f)
                if (selected) {
                    bg.setStroke(sUi.dp(2f), sUi.text)
                }
                dot.background = bg
                dot.text = if (selected) "✓" else ""
            }
        }
        refreshColors.run()
        form.addView(colorSwatchContainer)
        sUi.gap(form, 12)

        form.addView(sUi.label("默认币种", 13, sUi.accent, true))
        val currencySpinner = Spinner(this)
        currencySpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, CURRENCIES)
        if (!isCreate) {
            for (i in CURRENCIES.indices) {
                if (CURRENCIES[i].equals(editing!!.currencyCode, ignoreCase = true)) {
                    currencySpinner.setSelection(i)
                    break
                }
            }
        }
        form.addView(currencySpinner)
        sUi.gap(form, 8)

        form.addView(sUi.label("备注（选填）", 13, sUi.accent, true))
        val noteInput = EditText(this)
        noteInput.hint = "例如：2026 年日本自由行"
        noteInput.isSingleLine = true
        if (!isCreate) noteInput.setText(editing!!.note)
        form.addView(noteInput)

        val dialogScroll = ScrollView(this)
        dialogScroll.addView(form)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (isCreate) "新建账本" else "编辑账本")
            .setView(dialogScroll)
            .setNegativeButton("取消", null)
            .setPositiveButton(if (isCreate) "创建" else "保存", null)
        if (!isCreate && !editing!!.isDefault && canTrash) {
            builder.setNeutralButton("移入回收站") { _, _ -> confirmMoveToTrash(editing) }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text?.toString()?.trim() ?: ""
                if (name.isEmpty()) {
                    sUi.notice("请输入账本名称。")
                    return@setOnClickListener
                }
                val currency = CURRENCIES[currencySpinner.selectedItemPosition]
                val note = noteInput.text?.toString()?.trim() ?: ""
                val ledger = Ledger(this)
                try {
                    val db = ledger.writableDatabase
                    if (isCreate) {
                        val created = BookStore.create(
                            db, name, selectedTemplate, selectedColor, currency, note
                        )
                        Toast.makeText(this, "已创建账本「${created.name}」", Toast.LENGTH_SHORT).show()
                    } else {
                        BookStore.update(db, editing!!.id, name, selectedColor, currency, note)
                        Toast.makeText(this, "已保存账本设置", Toast.LENGTH_SHORT).show()
                    }
                    dialog.dismiss()
                    LedgerWidgets.refreshAllAsync(this)
                    reload()
                } catch (e: Exception) {
                    sUi.notice("操作失败：${e.message}")
                } finally {
                    ledger.close()
                }
            }
        }
        dialog.show()
    }

    private fun showTrashDialog() {
        val sUi = ui!!
        val trashed = ArrayList<BookStore.Book>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            for (b in BookStore.list(db, true)) {
                if (b.isDeleted) trashed.add(b)
            }
        } finally {
            ledger.close()
        }

        if (trashed.isEmpty()) {
            val emptyBox = sUi.col()
            emptyBox.gravity = Gravity.CENTER_HORIZONTAL
            sUi.pad(emptyBox, 24, 24, 24, 16)
            val lottie = LottieAnimationView(this)
            lottie.setAnimation("reference_puzzle.json")
            lottie.repeatCount = LottieDrawable.INFINITE
            lottie.playAnimation()
            emptyBox.addView(lottie, LinearLayout.LayoutParams(sUi.dp(150f), sUi.dp(150f)))
            sUi.gap(emptyBox, 10)
            val emptyMsg = sUi.label("当前没有隐藏或删除的账本", 13, sUi.muted, false)
            emptyMsg.gravity = Gravity.CENTER
            emptyBox.addView(emptyMsg)
            MaterialAlertDialogBuilder(this)
                .setTitle("账本回收站")
                .setView(emptyBox)
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        val items = Array(trashed.size) { i ->
            val b = trashed[i]
            val timeStr = if (b.deletedAt > 0) fmt.format(Date(b.deletedAt)) else "未知时间"
            "${b.name} · ${BookStore.templateLabel(b.templateType)}\n删除于 $timeStr"
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("账本回收站")
            .setItems(items) { _, index ->
                val chosen = trashed[index]
                MaterialAlertDialogBuilder(this)
                    .setTitle(chosen.name)
                    .setMessage(items[index])
                    .setPositiveButton("恢复") { _, _ ->
                        val l = Ledger(this)
                        try {
                            BookStore.restore(l.writableDatabase, chosen.id)
                        } finally {
                            l.close()
                        }
                        Toast.makeText(this, "已恢复「${chosen.name}」", Toast.LENGTH_SHORT).show()
                        LedgerWidgets.refreshAllAsync(this)
                        reload()
                    }
                    .setNeutralButton("永久删除") { _, _ ->
                        MaterialAlertDialogBuilder(this)
                            .setTitle("永久删除")
                            .setMessage("永久删除后无法恢复该账本记录，确定删除吗？")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("删除") { _, _ ->
                                val ok: Boolean
                                val l = Ledger(this)
                                try {
                                    ok = BookStore.deletePermanently(l.writableDatabase, chosen.id)
                                } finally {
                                    l.close()
                                }
                                if (ok) {
                                    LedgerWidgets.refreshAllAsync(this)
                                    Toast.makeText(this, "已永久删除", Toast.LENGTH_SHORT).show()
                                    reload()
                                } else {
                                    sUi.notice("无法永久删除该账本。")
                                }
                            }
                            .show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    companion object {
        private val PRESETS = arrayOf(
            TemplatePreset(BookStore.TEMPLATE_DAILY, "日常账本", 0xFF35618E.toInt()),
            TemplatePreset(BookStore.TEMPLATE_TRAVEL, "旅行账本", 0xFF00897B.toInt()),
            TemplatePreset(BookStore.TEMPLATE_RENOVATION, "装修账本", 0xFFE65100.toInt()),
            TemplatePreset(BookStore.TEMPLATE_BUSINESS, "生意账本", 0xFF5E35B1.toInt()),
            TemplatePreset(BookStore.TEMPLATE_BABY, "宝宝账本", 0xFFD81B60.toInt()),
            TemplatePreset(BookStore.TEMPLATE_CUSTOM, "自定义", 0xFF546E7A.toInt())
        )

        private val COVER_COLORS = intArrayOf(
            0xFF35618E.toInt(),
            0xFF00897B.toInt(),
            0xFFE65100.toInt(),
            0xFF5E35B1.toInt(),
            0xFFD81B60.toInt(),
            0xFF2E7D32.toInt(),
            0xFFC62828.toInt(),
            0xFF546E7A.toInt()
        )

        private val CURRENCIES = arrayOf("CNY", "USD", "HKD", "EUR", "JPY", "GBP")

        @JvmStatic
        fun start(context: Context?) {
            if (context == null) return
            val intent = Intent(context, BooksActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun darkenColor(color: Int, factor: Float): Int {
            val a = Color.alpha(color)
            val r = (Color.red(color) * factor).roundToInt().coerceAtLeast(0)
            val g = (Color.green(color) * factor).roundToInt().coerceAtLeast(0)
            val b = (Color.blue(color) * factor).roundToInt().coerceAtLeast(0)
            return Color.argb(a, r, g, b)
        }

        private fun isPresetDefaultName(name: String): Boolean {
            for (preset in PRESETS) {
                if (preset.label == name) return true
            }
            return false
        }
    }
}
