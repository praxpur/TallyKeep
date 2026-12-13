@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Recurring definitions, explicit execution and opt-in automatic catch-up. */
class RecurringActivity : Activity() {
    companion object {
        private val DATE_TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.CHINA)
                .withResolverStyle(ResolverStyle.STRICT)
        private val DATE: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.CHINA)
                .withResolverStyle(ResolverStyle.STRICT)
    }

    private lateinit var ui: SettingsUi
    private var body: LinearLayout? = null
    private var fab: ExtendedFloatingActionButton? = null
    private var detailId: String? = null
    private var endedTab = false
    private var background = 0
    private var surface = 0
    private var surfaceContainer = 0
    private var ink = 0
    private var muted = 0
    private var accent = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0

    private fun dp(value: Int): Int = Math.round(value * resources.displayMetrics.density)

    private fun column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Int, color: Int): TextView = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun onCreate(state: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(state)
        if (state != null) {
            detailId = state.getString("recurringDetail")
            endedTab = state.getBoolean("recurringEnded")
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        render()
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putString("recurringDetail", detailId)
        state.putBoolean("recurringEnded", endedTab)
        super.onSaveInstanceState(state)
    }

    override fun onBackPressed() {
        if (detailId != null) {
            detailId = null
            showList()
        } else {
            super.onBackPressed()
        }
    }

    private fun render() {
        val currentDetail = detailId
        if (currentDetail == null) showList()
        else showDetail(currentDetail)
    }

    private fun screen(title: String, showFab: Boolean) {
        ui = SettingsUi.create(this)
        background = ui.background
        surface = ui.surface
        surfaceContainer = Color.parseColor(if (ui.dark) "#1D2024" else "#ECEEF4")
        ink = ui.text
        muted = ui.muted
        accent = ui.accent
        primaryContainer = Color.parseColor(if (ui.dark) "#184974" else "#D1E4FF")
        onPrimaryContainer = Color.parseColor(if (ui.dark) "#D1E4FF" else "#184974")
        amountGreen = Color.parseColor(if (ui.dark) "#5DD4B1" else "#0D7A5F")
        amountRed = Color.parseColor(if (ui.dark) "#FFB4AB" else "#BA1A1A")

        val root = ui.applyWindow()
        setContentView(root)
        root.addView(ui.toolbar(title) { onBackPressed() })

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val bodyCol = column()
        bodyCol.setPadding(dp(12), dp(8), dp(12), dp(if (showFab) 88 else 24))
        body = bodyCol
        scroll.addView(bodyCol)
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        if (showFab) {
            val actionFab = ExtendedFloatingActionButton(this).apply {
                text = "创建任务"
                setIconResource(R.drawable.reference_ic_action_add)
                iconTint = ColorStateList.valueOf(onPrimaryContainer)
                setTextColor(onPrimaryContainer)
                backgroundTintList = ColorStateList.valueOf(primaryContainer)
                rippleColor = ColorStateList.valueOf(withAlpha(accent, 30))
                setOnClickListener { createForm() }
            }
            val fabLp = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            fab = actionFab
            stage.addView(actionFab, fabLp)
        } else {
            fab = null
        }
    }

    private fun segmentedCard(title: String, subtitle: String?, mode: Int, bottomGapDp: Int, click: (() -> Unit)?) {
        val box = column()
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        box.background = ui.segmentedShape(surface, mode)
        val row = ui.row()
        val col = column()
        col.addView(ui.label(title, 15, ink, true))
        if (!subtitle.isNullOrEmpty()) {
            val note = ui.label(subtitle, 12, muted, false)
            note.setPadding(0, dp(4), 0, 0)
            col.addView(note)
        }
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (click != null) {
            row.addView(ui.label("›", 22, muted, false))
            box.isClickable = true
            box.isFocusable = true
            box.setOnClickListener { click() }
        }
        box.addView(row)
        val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottomGapDp) }
        body?.addView(box, params)
    }

    private fun error(error: Exception) {
        Toast.makeText(this, error.message ?: "操作未完成，请重试", Toast.LENGTH_LONG).show()
    }

    private fun date(millis: Long, zone: String): String =
        DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone)))

    private fun direction(task: RecurringStore.Task): String =
        if ("income" == task.direction) "收入" else "支出"

    private fun state(task: RecurringStore.Task): String = when {
        task.ended -> "已结束"
        task.paused -> "已暂停"
        task.automatic -> "自动执行"
        else -> "手动执行"
    }

    private fun dueDescription(task: RecurringStore.Task): String {
        if (task.ended) return "任务已结束"
        return try {
            "下一期 ${date(RecurringStore.due(task), task.zone)}"
        } catch (_: Exception) {
            "下一期日期无法计算，请核对任务"
        }
    }

    private fun taskCard(
        task: RecurringStore.Task,
        visibleTasks: List<RecurringStore.Task>,
        categoryMap: Map<String, CategoryStore.Category>,
        index: Int,
        mode: Int
    ) {
        val box = column()
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        box.background = ui.segmentedShape(surface, mode)

        val incoming = "income" == task.direction
        val amtColor = if (incoming) amountGreen else amountRed

        val topRow = ui.row()
        val icon = ImageView(this).apply {
            setImageResource(CategoryStore.iconResource(categoryMap, task.category, incoming))
            val iconTint = Color.parseColor(
                if (incoming) (if (ui.dark) "#4DDAC8" else "#006A60")
                else (if (ui.dark) "#F2B8B5" else "#B3261E")
            )
            val iconBg = Color.parseColor(
                if (incoming) (if (ui.dark) "#005049" else "#D6EEEB")
                else (if (ui.dark) "#8C1D18" else "#F9DEDC")
            )
            imageTintList = ColorStateList.valueOf(iconTint)
            background = ui.shape(iconBg, 14f)
        }
        ui.pad(icon, 5, 5, 5, 5)
        val iconLp = LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(12) }
        topRow.addView(icon, iconLp)

        val info = column()
        val titleLine = ui.row()
        val nameTv = ui.label(task.name, 15, ink, true).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        titleLine.addView(nameTv, LinearLayout.LayoutParams(-2, -2))

        val stateBadge = ui.label(
            state(task),
            10,
            if (task.paused || task.ended) muted else onPrimaryContainer,
            true
        ).apply {
            background = ui.shape(if (task.paused || task.ended) surfaceContainer else primaryContainer, 8f)
        }
        ui.pad(stateBadge, 6, 2, 6, 2)
        val sbLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }
        titleLine.addView(stateBadge, sbLp)

        titleLine.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val amtTv = ui.label((if (incoming) "+" else "−") + "¥${task.amount}", 15, amtColor, true).apply {
            isSingleLine = true
        }
        titleLine.addView(amtTv)
        info.addView(titleLine)

        val subtitle = "${direction(task)} · ${RecurringStore.frequency(task)}" +
            (if (task.ended) "" else " · ${dueDescription(task)}") +
            (if (task.lastError.isEmpty()) "" else "\n上次未完成：${task.lastError}")
        val note = ui.label(subtitle, 12, muted, false)
        note.setPadding(0, dp(4), 0, 0)
        info.addView(note)

        topRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        topRow.isClickable = true
        topRow.isFocusable = true
        topRow.setOnClickListener { showDetail(task.id) }
        box.addView(topRow)

        if (visibleTasks.size > 1) {
            val orderRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(40), dp(8), 0, 0)
            }
            if (index > 0) {
                val up = ui.label("上移", 12, accent, true).apply {
                    setPadding(0, dp(2), dp(16), dp(2))
                    setOnClickListener {
                        if (RecurringEnhancements.moveTaskOrder(this@RecurringActivity, visibleTasks, task.id, -1)) {
                            showList()
                        }
                    }
                }
                orderRow.addView(up)
            }
            if (index < visibleTasks.size - 1) {
                val down = ui.label("下移", 12, accent, true).apply {
                    setPadding(0, dp(2), dp(16), dp(2))
                    setOnClickListener {
                        if (RecurringEnhancements.moveTaskOrder(this@RecurringActivity, visibleTasks, task.id, 1)) {
                            showList()
                        }
                    }
                }
                orderRow.addView(down)
            }
            if (orderRow.childCount > 0) box.addView(orderRow)
        }

        val params = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(if (index + 1 < visibleTasks.size) 2 else 12)
        }
        body?.addView(box, params)
    }

    private fun confirmMoveToTrash(task: RecurringStore.Task) {
        MaterialAlertDialogBuilder(this)
            .setTitle("移入回收站？")
            .setMessage("「${task.name}」将移入任务回收站并暂停后续执行，可随时在回收站中恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("移入回收站") { _, _ ->
                try {
                    RecurringEnhancements.moveToTrash(this, task.id)
                    Toast.makeText(this, "已移入回收站", Toast.LENGTH_SHORT).show()
                    detailId = null
                    showList()
                } catch (e: Exception) {
                    error(e)
                }
            }
            .show()
    }

    private fun showList() {
        detailId = null
        screen("周期记账", true)
        val bodyCol = body ?: return

        val chips = ui.row()
        val names = arrayOf("进行中", "已结束")
        for (i in 0 until 2) {
            val ended = i == 1
            val active = endedTab == ended
            val chip = ui.label(names[i], 13, if (active) onPrimaryContainer else muted, active).apply {
                gravity = Gravity.CENTER
                background = ui.shape(if (active) primaryContainer else surfaceContainer, 16f)
                setOnClickListener {
                    if (endedTab != ended) {
                        endedTab = ended
                        showList()
                    }
                }
            }
            ui.pad(chip, 16, 0, 16, 0)
            val lp = LinearLayout.LayoutParams(0, dp(32), 1f)
            if (i == 0) lp.rightMargin = dp(8)
            chips.addView(chip, lp)
        }
        val chipsLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        bodyCol.addView(chips, chipsLp)

        val visibleTasks = ArrayList<RecurringStore.Task>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            RecurringStore.ensure(db)
            RecurringEnhancements.ensure(db)
            val sorted = RecurringEnhancements.sortTasks(this, RecurringStore.list(db))
            for (task in sorted) {
                if (task.ended == endedTab) visibleTasks.add(task)
            }
            val categoryMap = CategoryStore.byId(db)
            val count = visibleTasks.size
            for (i in 0 until count) {
                val mode = if (count == 1) 3 else if (i == 0) 0 else if (i == count - 1) 2 else 1
                taskCard(visibleTasks[i], visibleTasks, categoryMap, i, mode)
            }
        } catch (e: Exception) {
            error(e)
            segmentedCard("读取任务未完成", "请返回后重试", 3, 12, null)
        } finally {
            ledger.close()
        }

        if (visibleTasks.isEmpty()) {
            val empty = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
            ui.pad(empty, 24, 28, 24, 28)
            val lottie = LottieAnimationView(this).apply {
                setAnimation("reference_puzzle.json")
                repeatCount = LottieDrawable.INFINITE
                playAnimation()
            }
            empty.addView(lottie, LinearLayout.LayoutParams(dp(180), dp(180)))
            ui.gap(empty, 12)
            val emptyTitle = ui.label(if (endedTab) "暂无已结束任务" else "暂无进行中任务", 14, muted, false).apply {
                gravity = Gravity.CENTER
            }
            empty.addView(emptyTitle)
            ui.gap(empty, 4)
            val emptySub = ui.label("点击右下角「创建任务」添加周期记账", 12, muted, false).apply {
                gravity = Gravity.CENTER
            }
            empty.addView(emptySub)
            bodyCol.addView(empty)
        }

        bodyCol.addView(ui.sectionTitle("周期工具"))
        segmentedCard("信用卡分期", "消费分期、账单分期与未入账占额。", 0, 2) {
            CreditInstallmentsActivity.openChooser(this)
        }
        segmentedCard("任务回收站", "查看、恢复或彻底删除已移入回收站的周期任务。", 1, 2) {
            RecurringEnhancements.showTrashDialog(this) { showList() }
        }
        segmentedCard(
            "执行说明",
            "自动执行仅在你开启后生效；应用启动或后台检查时补记已到期明细，系统限制可能延迟检查。提前执行将立即生成下一期明细，使用当前时间，不会再重复生成同一期。",
            2,
            12,
            null
        )
    }

    private fun showDetail(id: String) {
        detailId = id
        screen("周期任务详情", false)
        val bodyCol = body ?: return
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            RecurringEnhancements.ensure(db)
            val task = RecurringStore.read(db, id)
            segmentedCard(
                "${task.name}  ¥${task.amount}",
                "${direction(task)} · ${RecurringStore.frequency(task)}\n${state(task)} · 时区 ${task.zone}",
                3,
                10,
                null
            )
            segmentedCard(
                "执行计划",
                "首次 ${date(task.anchor, task.zone)}\n${dueDescription(task)}\n已处理期数 ${task.nextIndex}" +
                    (if (task.maxCount > 0) " / ${task.maxCount}" else "") +
                    (if (task.endAt > 0) "\n截止 ${date(task.endAt, task.zone)}" else ""),
                0,
                2,
                null
            )
            segmentedCard(
                "账单资料",
                "分类 ${categoryName(db, task.category)}\n账户 ${accountName(db, task.account)}" +
                    (if (task.remarks.isEmpty()) "" else "\n备注 ${task.remarks}"),
                2,
                10,
                null
            )
            if (task.lastError.isNotEmpty()) segmentedCard("上次执行未完成", task.lastError, 3, 10, null)
            if (!task.ended) {
                bodyCol.addView(ui.sectionTitle("任务操作"))
                segmentedCard("编辑后续账单", "修改名称、金额和备注，从尚未执行的下一期起生效。", 0, 2) { editForm(task) }
                segmentedCard(
                    if (task.paused) "恢复任务" else "暂停任务",
                    if (task.paused) "恢复后仍按原计划继续；自动任务会补记已到期明细。" else "暂停期间不生成明细。",
                    1,
                    2
                ) { changeFlags(task, !task.paused, task.automatic, false) }
                segmentedCard(
                    if (task.automatic) "关闭自动执行" else "开启自动执行",
                    if (task.automatic) "保留任务，后续由你手动执行。" else "确认后允许自动生成已到期账单，并更新所选账户余额。",
                    1,
                    2
                ) { changeFlags(task, task.paused, !task.automatic, false) }
                if (!task.paused) {
                    segmentedCard("执行下一期", "到期时按计划时间入账；尚未到期时可选择提前执行。", 1, 2) { execute(task) }
                }
                segmentedCard("终止任务", "停止后续执行，保留已生成的账单和执行记录。", 1, 2) {
                    changeFlags(task, task.paused, false, true)
                }
                segmentedCard("移入回收站", "暂不使用的周期任务可移入回收站，随时可恢复或彻底删除。", 2, 10) {
                    confirmMoveToTrash(task)
                }
            } else {
                segmentedCard("移入回收站", "暂不使用的周期任务可移入回收站，随时可恢复或彻底删除。", 3, 10) {
                    confirmMoveToTrash(task)
                }
            }
            val history = RecurringStore.history(db, id)
            val records = StringBuilder()
            for (line in history) {
                if (records.isNotEmpty()) records.append('\n')
                records.append(line)
            }
            segmentedCard("执行记录", if (records.isEmpty()) "尚无执行记录" else records.toString(), 3, 0, null)
        } catch (e: Exception) {
            error(e)
            segmentedCard("任务读取未完成", "任务可能已变化，请返回列表后重试。", 3, 0, null)
        } finally {
            ledger.close()
        }
    }

    private fun categoryName(db: SQLiteDatabase, id: String): String =
        CategoryStore.displayName(CategoryStore.byId(db), id)

    private fun accountName(db: SQLiteDatabase, id: String?): String {
        if (id.isNullOrEmpty()) return "不关联账户"
        db.rawQuery("SELECT name FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else "原账户不存在或已回收"
        }
    }

    private fun editForm(task: RecurringStore.Task) {
        val form = form()
        val name = field(form, "名称", task.name, false)
        val amount = field(form, "后续每期金额（人民币）", task.amount, true)
        val remarks = field(form, "备注（选填）", task.remarks, false)
        val note = text("仅修改尚未执行的后续账单。频率、首期日期、类别和账户保持不变，已经生成的账单不会修改。", 12, muted)
        note.setPadding(0, dp(12), 0, dp(8))
        form.addView(note)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("编辑后续账单")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("下一步", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val nextName = name.text.toString().trim()
                val nextAmountRaw = amount.text.toString().trim()
                val nextRemarks = remarks.text.toString().trim()
                if (nextName.isEmpty()) {
                    name.error = "请输入名称"
                    return@setOnClickListener
                }
                val savedAmount = try {
                    val money = BigDecimal(nextAmountRaw)
                    if (money.signum() <= 0 || money.scale() > 2 || money.precision() > 18 ||
                        money > BigDecimal("9999999999999999.99")
                    ) {
                        throw IllegalArgumentException("金额须大于零且最多两位小数")
                    }
                    money.toPlainString()
                } catch (_: Exception) {
                    amount.error = "请输入大于零且最多两位小数的有效金额"
                    return@setOnClickListener
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle("确认修改后续账单？")
                    .setMessage(
                        "${task.name} → $nextName\n每期 ¥${task.amount} → ¥$savedAmount\n" +
                            (if (task.account.isEmpty()) "后续生成账单时不关联账户。" else "后续生成账单时，所选账户将按新金额更新余额。") +
                            "\n已经生成的账单和历史记录保持不变。"
                    )
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认修改") { _, _ ->
                        try {
                            RecurringStore.edit(this, task, nextName, savedAmount, nextRemarks)
                        } catch (e: Exception) {
                            error(e)
                            return@setPositiveButton
                        }
                        dialog.dismiss()
                        showDetail(task.id)
                    }
                    .show()
            }
        }
        dialog.show()
    }

    private fun changeFlags(task: RecurringStore.Task, paused: Boolean, automatic: Boolean, ended: Boolean) {
        val title = when {
            ended -> "终止任务？"
            paused != task.paused -> if (paused) "暂停任务？" else "恢复任务？"
            automatic -> "开启自动执行？"
            else -> "关闭自动执行？"
        }
        val message = when {
            ended -> "后续不再生成，已生成的账单和执行记录会保留。"
            automatic && !paused -> "将按原计划补记已到期明细；每期都会生成正式账单" +
                (if (task.account.isEmpty()) "。" else "并更新所选账户余额。") +
                "\n请先核对金额、起始日期和账户。"
            else -> "任务状态将按选择更新，已有账单不变。"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认") { _, _ ->
                try {
                    RecurringStore.setFlags(this, task, paused, automatic, ended)
                } catch (e: Exception) {
                    error(e)
                    return@setPositiveButton
                }
                showDetail(task.id)
            }
            .show()
    }

    private fun execute(task: RecurringStore.Task) {
        val due = try {
            RecurringStore.due(task)
        } catch (e: Exception) {
            error(e)
            return
        }
        val early = due > System.currentTimeMillis()
        MaterialAlertDialogBuilder(this)
            .setTitle(if (early) "提前执行下一期？" else "生成下一期账单？")
            .setMessage(
                "第 ${task.nextIndex + 1} 期 · ${direction(task)} ¥${task.amount}\n计划 ${date(due, task.zone)}\n" +
                    (if (early) "立即按当前时间生成，并将这一期标记已执行。" else "按计划日期和时间生成这一期明细。") +
                    (if (task.account.isEmpty()) "" else "\n所选账户余额也会更新。")
            )
            .setNegativeButton("取消", null)
            .setPositiveButton(if (early) "提前执行" else "确认生成") { _, _ ->
                try {
                    RecurringStore.execute(this, task, early)
                } catch (e: Exception) {
                    error(e)
                    return@setPositiveButton
                }
                showDetail(task.id)
            }
            .show()
    }

    private fun form(): LinearLayout = column().apply { setPadding(dp(20), 0, dp(20), 0) }

    private fun field(form: LinearLayout, hint: String, value: String, number: Boolean): EditText =
        EditText(this).apply {
            isSingleLine = true
            this.hint = hint
            setText(value)
            if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            form.addView(this)
        }

    private fun choices(form: LinearLayout, title: String, labels: List<String>): Spinner {
        val label = text(title, 13, muted)
        label.setPadding(0, dp(10), 0, dp(2))
        form.addView(label)
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@RecurringActivity, android.R.layout.simple_spinner_dropdown_item, labels)
        }
        form.addView(spinner)
        return spinner
    }

    private fun scroll(form: LinearLayout): ScrollView = ScrollView(this).apply { addView(form) }

    private fun createForm() {
        val form = form()
        val name = field(form, "名称", "", false)
        val amount = field(form, "金额（人民币）", "", true)
        val direction = choices(form, "收支类型", listOf("支出", "收入"))
        val unit = choices(form, "周期", listOf("每天", "每周", "每月", "每季度", "每年"))
        val interval = field(form, "间隔数量", "1", true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val zone = ZoneId.systemDefault()
        val chosen = arrayOf(LocalDateTime.now(zone).withSecond(0).withNano(0))
        val start = text("首次 ${DATE_TIME.format(chosen[0])}  ›", 14, accent).apply {
            setPadding(0, dp(12), 0, dp(12))
            setOnClickListener {
                DatePickerDialog(
                    this@RecurringActivity,
                    { _, y, m, d ->
                        chosen[0] = LocalDateTime.of(LocalDate.of(y, m + 1, d), chosen[0].toLocalTime())
                        this.text = "首次 ${DATE_TIME.format(chosen[0])}  ›"
                        TimePickerDialog(
                            this@RecurringActivity,
                            { _, h, minute ->
                                chosen[0] = chosen[0].withHour(h).withMinute(minute)
                                this.text = "首次 ${DATE_TIME.format(chosen[0])}  ›"
                            },
                            chosen[0].hour,
                            chosen[0].minute,
                            true
                        ).show()
                    },
                    chosen[0].year,
                    chosen[0].monthValue - 1,
                    chosen[0].dayOfMonth
                ).show()
            }
        }
        form.addView(start)

        val categoryIds = ArrayList<String>().apply { add("other") }
        val categoryNames = ArrayList<String>().apply { add("其他") }
        val categoryKinds = ArrayList<String>().apply { add("all") }
        val accountIds = ArrayList<String>().apply { add("") }
        val accountNames = ArrayList<String>().apply { add("不关联账户") }
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            AccountProfiles.ensure(db)
            for (cat in CategoryStore.list(db, "all")) {
                if (!categoryIds.contains(cat.id)) {
                    categoryIds.add(cat.id)
                    categoryNames.add(cat.name)
                    categoryKinds.add(cat.direction)
                }
            }
            db.rawQuery(
                "SELECT a.id,a.name FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE p.account_type='normal' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    accountIds.add(c.getString(0))
                    accountNames.add(c.getString(1))
                }
            }
        } catch (e: Exception) {
            error(e)
            return
        } finally {
            ledger.close()
        }

        val visibleIds = ArrayList<String>()
        val visibleNames = ArrayList<String>()
        val category = choices(form, "分类", listOf("其他"))
        val account = choices(form, "普通人民币账户", accountNames)
        val refresh = Runnable {
            val expected = if (direction.selectedItemPosition == 1) "income" else "expenses"
            visibleIds.clear()
            visibleNames.clear()
            for (i in categoryIds.indices) {
                val kind = categoryKinds[i]
                if (kind.isEmpty() || "all" == kind || expected == kind) {
                    visibleIds.add(categoryIds[i])
                    visibleNames.add(categoryNames[i])
                }
            }
            category.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, visibleNames)
        }
        direction.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                refresh.run()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        refresh.run()

        val remarks = field(form, "备注（选填）", "", false)
        val maxCount = field(form, "最多期数（0 表示不限）", "0", true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val end = field(form, "截止日期（可空，yyyy-MM-dd，含当天）", "", false)
        val explanation = text("默认手动执行。保存后可在任务详情中开启自动执行。任务固定使用时区 ${zone.id}；未关联账户时只生成账单。", 12, muted)
        explanation.setPadding(0, dp(12), 0, dp(8))
        form.addView(explanation)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("创建周期任务")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val created = try {
                    if (zone.rules.getValidOffsets(chosen[0]).size != 1) {
                        throw IllegalArgumentException("所选时刻处于夏令时切换，请选择明确存在且唯一的时间")
                    }
                    val every = interval.text.toString().trim().toInt()
                    val count = maxCount.text.toString().trim().toInt()
                    val endText = end.text.toString().trim()
                    val cutoff = if (endText.isEmpty()) 0L else {
                        LocalDate.parse(endText, DATE).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
                    }
                    val units = arrayOf("day", "week", "month", "quarter", "year")
                    RecurringStore.create(
                        this,
                        name.text.toString(),
                        amount.text.toString(),
                        if (direction.selectedItemPosition == 1) "income" else "expenses",
                        visibleIds[category.selectedItemPosition],
                        accountIds[account.selectedItemPosition],
                        remarks.text.toString(),
                        units[unit.selectedItemPosition],
                        every,
                        chosen[0].atZone(zone).toInstant().toEpochMilli(),
                        zone.id,
                        count,
                        cutoff
                    )
                } catch (e: Exception) {
                    error(e)
                    return@setOnClickListener
                }
                dialog.dismiss()
                showDetail(created)
            }
        }
        dialog.show()
    }
}
