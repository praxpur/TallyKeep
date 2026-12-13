package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Multi-currency and exchange rate management screen.
 */
class CurrenciesActivity : Activity() {
    companion object {
        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, CurrenciesActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun parsePositiveRate(text: String?): BigDecimal {
            if (text == null || text.trim().isEmpty()) {
                throw IllegalArgumentException("请输入有效汇率")
            }
            try {
                val value = BigDecimal(text.trim())
                if (value.signum() <= 0 || value > BigDecimal("999999999")) {
                    throw IllegalArgumentException("汇率须大于 0")
                }
                return value
            } catch (_: NumberFormatException) {
                throw IllegalArgumentException("汇率格式无效")
            }
        }

        private fun formatDisplayRate(rate: BigDecimal?): String {
            if (rate == null) return "1.0000"
            return rate.setScale(4, RoundingMode.HALF_UP).toPlainString()
        }
    }

    private var ui: SettingsUi? = null
    private var ledger: Ledger? = null
    private var contentContainer: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        ledger = Ledger(this)
        val settingsUi = SettingsUi.create(this)
        ui = settingsUi
        val root = settingsUi.applyWindow()
        val bar = settingsUi.toolbar("多币种与汇率") { finish() }
        val addBtn = settingsUi.label("+ 添加", 13, onPrimaryContainer(), true).apply {
            background = settingsUi.shape(primaryContainer(), 18f)
            setOnClickListener { showAddCurrencyDialog() }
        }
        settingsUi.pad(addBtn, 14, 7, 14, 7)
        val addLp = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = settingsUi.dp(16f) }
        bar.addView(addBtn, addLp)
        root.addView(bar)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val container = settingsUi.col()
        settingsUi.pad(container, 12, 8, 12, 16)
        contentContainer = container
        scroll.addView(container)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (ui != null) render()
    }

    override fun onDestroy() {
        super.onDestroy()
        ledger?.close()
        ledger = null
    }

    private fun render() {
        val container = contentContainer ?: return
        val currentLedger = ledger ?: return
        val settingsUi = ui ?: return
        container.removeAllViews()

        val db = currentLedger.writableDatabase
        CurrencyStore.ensure(db)
        val baseCode = CurrencyStore.getBaseCurrency(this)
        val all = CurrencyStore.list(db, false)

        var baseCurrency: CurrencyStore.Currency? = null
        val enabledList = ArrayList<CurrencyStore.Currency>()
        val disabledList = ArrayList<CurrencyStore.Currency>()
        for (c in all) {
            if (baseCode == c.code) baseCurrency = c
            if (c.enabled) enabledList.add(c) else disabledList.add(c)
        }

        container.addView(buildBaseCurrencyCard(baseCode, baseCurrency, all))

        if (enabledList.isNotEmpty()) {
            container.addView(settingsUi.sectionTitle("已启用币种（${enabledList.size}）"))
            appendCurrencySection(enabledList, baseCode)
        }

        if (disabledList.isNotEmpty()) {
            container.addView(settingsUi.sectionTitle("未启用币种（${disabledList.size}）"))
            appendCurrencySection(disabledList, baseCode)
        }
    }

    private fun buildBaseCurrencyCard(
        baseCode: String,
        baseCurrency: CurrencyStore.Currency?,
        all: List<CurrencyStore.Currency>
    ): View {
        val settingsUi = ui!!
        val card = settingsUi.row()
        settingsUi.pad(card, 16, 16, 16, 16)
        card.background = settingsUi.segmentedShape(primaryContainer(), 3)

        val onPrimary = onPrimaryContainer()
        val left = settingsUi.col()
        val baseName = baseCurrency?.name ?: baseCode
        left.addView(settingsUi.label("本位币：$baseName $baseCode", 16, onPrimary, true))
        val sub = settingsUi.label("统计与图表默认按当前本位币折算", 12, settingsUi.muted, false)
        settingsUi.pad(sub, 0, 4, 0, 0)
        left.addView(sub)
        card.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val action = settingsUi.label("切换 ›", 14, onPrimary, true)
        settingsUi.pad(action, 12, 6, 4, 6)
        card.addView(action)

        card.setOnClickListener { showBaseCurrencyPicker(baseCode, all) }
        return card
    }

    private fun appendCurrencySection(items: List<CurrencyStore.Currency>, baseCode: String) {
        val container = contentContainer ?: return
        val settingsUi = ui ?: return
        for (i in items.indices) {
            val mode = when {
                items.size == 1 -> 3
                i == 0 -> 0
                i == items.size - 1 -> 2
                else -> 1
            }
            container.addView(buildCurrencyRow(items[i], baseCode, mode))
            if (i < items.size - 1) {
                settingsUi.gap(container, 2)
            }
        }
    }

    private fun buildCurrencyRow(c: CurrencyStore.Currency, baseCode: String, mode: Int): View {
        val settingsUi = ui!!
        val row = settingsUi.row()
        settingsUi.pad(row, 16, 12, 16, 12)
        row.background = settingsUi.segmentedShape(settingsUi.surface, mode)

        val badge = settingsUi.label(c.symbol, 14, onPrimaryContainer(), true).apply {
            gravity = Gravity.CENTER
            background = settingsUi.shape(primaryContainer(), 12f)
        }
        settingsUi.pad(badge, 8, 6, 8, 6)
        val bp = LinearLayout.LayoutParams(settingsUi.dp(48f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = settingsUi.dp(12f)
        }
        row.addView(badge, bp)

        val info = settingsUi.col()
        val isBase = baseCode == c.code
        val title = "${c.code} · ${c.name}${if (isBase) "（本位币）" else ""}"
        info.addView(settingsUi.label(title, 16, if (c.enabled) settingsUi.text else settingsUi.muted, true))

        val rateText = if (isBase) {
            "基准汇率 1.0000"
        } else {
            String.format(Locale.US, "1 %s = %s %s", c.code, formatDisplayRate(c.rateToBase), baseCode)
        }
        val sub = settingsUi.label(rateText, 12, settingsUi.muted, false)
        settingsUi.pad(sub, 0, 4, 0, 0)
        info.addView(sub)

        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val sw = MaterialSwitch(this).apply {
            styleSwitch(this)
            isChecked = c.enabled || isBase
            isEnabled = !isBase
            if (!isBase) {
                setOnCheckedChangeListener { _, isChecked ->
                    val currentLedger = ledger ?: return@setOnCheckedChangeListener
                    CurrencyStore.saveCurrency(
                        currentLedger.writableDatabase,
                        c.code,
                        c.name,
                        c.symbol,
                        c.rateToBase,
                        isChecked
                    )
                    LedgerWidgets.refreshAllAsync(this@CurrenciesActivity)
                    render()
                }
            }
        }
        val swLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = settingsUi.dp(12f)
        }
        row.addView(sw, swLp)

        row.setOnClickListener { showEditCurrencyDialog(c, baseCode) }
        return row
    }

    private fun showBaseCurrencyPicker(currentBase: String, all: List<CurrencyStore.Currency>) {
        if (all.isEmpty()) return
        val currentLedger = ledger ?: return
        val settingsUi = ui ?: return
        val labels = Array(all.size) { i ->
            val c = all[i]
            "${c.symbol}  ${c.name} (${c.code})"
        }
        var checked = 0
        for (i in all.indices) {
            if (currentBase == all[i].code) checked = i
        }

        val selected = intArrayOf(checked)
        MaterialAlertDialogBuilder(this)
            .setTitle("选择本位币")
            .setSingleChoiceItems(labels, checked) { _, which -> selected[0] = which }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val target = all[selected[0]]
                if (currentBase == target.code) return@setPositiveButton
                try {
                    CurrencyStore.switchBaseCurrency(this, currentLedger.writableDatabase, target.code)
                    LedgerWidgets.refreshAllAsync(this)
                    Toast.makeText(this, "已切换本位币为 ${target.name} ${target.code}", Toast.LENGTH_SHORT).show()
                    render()
                } catch (e: IllegalArgumentException) {
                    settingsUi.notice(e.message)
                }
            }
            .show()
    }

    private fun showEditCurrencyDialog(currency: CurrencyStore.Currency, baseCode: String) {
        val settingsUi = ui ?: return
        val currentLedger = ledger ?: return
        val isBase = baseCode == currency.code

        val form = settingsUi.col()
        settingsUi.pad(form, 20, 8, 20, 0)

        form.addView(settingsUi.label("币种名称", 12, settingsUi.muted, false))
        val nameInput = EditText(this).apply {
            setText(currency.name)
            filters = arrayOf(InputFilter.LengthFilter(16))
        }
        form.addView(nameInput)

        settingsUi.gap(form, 8)
        form.addView(settingsUi.label("货币符号", 12, settingsUi.muted, false))
        val symbolInput = EditText(this).apply {
            setText(currency.symbol)
            filters = arrayOf(InputFilter.LengthFilter(8))
        }
        form.addView(symbolInput)

        settingsUi.gap(form, 8)
        form.addView(settingsUi.label("汇率（1 ${currency.code} = ? $baseCode）", 12, settingsUi.muted, false))
        val rateInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(if (isBase) "1.0000" else formatDisplayRate(currency.rateToBase))
            isEnabled = !isBase
        }
        form.addView(rateInput)

        settingsUi.gap(form, 12)
        val switchRow = settingsUi.row()
        switchRow.addView(
            settingsUi.label("启用该币种", 15, settingsUi.text, false),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val enableSwitch = MaterialSwitch(this).apply {
            styleSwitch(this)
            isChecked = currency.enabled || isBase
            isEnabled = !isBase
        }
        switchRow.addView(enableSwitch)
        form.addView(switchRow)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("编辑币种 · ${currency.code}")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)

        if (!isBase) {
            builder.setNeutralButton("删除") { _, _ ->
                CurrencyStore.deleteCurrency(this, currentLedger.writableDatabase, currency.code)
                LedgerWidgets.refreshAllAsync(this)
                render()
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val symbol = symbolInput.text.toString().trim()
                val rateStr = rateInput.text.toString().trim()
                try {
                    val rate = if (isBase) BigDecimal.ONE else parsePositiveRate(rateStr)
                    val enabled = isBase || enableSwitch.isChecked
                    CurrencyStore.saveCurrency(
                        currentLedger.writableDatabase, currency.code, name, symbol, rate, enabled
                    )
                    LedgerWidgets.refreshAllAsync(this)
                    dialog.dismiss()
                    render()
                } catch (e: IllegalArgumentException) {
                    settingsUi.notice(e.message)
                }
            }
        }
        dialog.show()
    }

    private fun showAddCurrencyDialog() {
        val settingsUi = ui ?: return
        val currentLedger = ledger ?: return
        val baseCode = CurrencyStore.getBaseCurrency(this)

        val form = settingsUi.col()
        settingsUi.pad(form, 20, 8, 20, 0)

        form.addView(settingsUi.label("币种代码（如 CAD、CHF）", 12, settingsUi.muted, false))
        val codeInput = EditText(this).apply {
            hint = "3 位字母代码"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(6))
        }
        form.addView(codeInput)

        settingsUi.gap(form, 8)
        form.addView(settingsUi.label("币种名称", 12, settingsUi.muted, false))
        val nameInput = EditText(this).apply {
            hint = "如 加元"
            filters = arrayOf(InputFilter.LengthFilter(16))
        }
        form.addView(nameInput)

        settingsUi.gap(form, 8)
        form.addView(settingsUi.label("货币符号", 12, settingsUi.muted, false))
        val symbolInput = EditText(this).apply {
            hint = "如 C$（留空则使用代码）"
            filters = arrayOf(InputFilter.LengthFilter(8))
        }
        form.addView(symbolInput)

        settingsUi.gap(form, 8)
        form.addView(settingsUi.label("汇率（1 外币 = ? $baseCode）", 12, settingsUi.muted, false))
        val rateInput = EditText(this).apply {
            hint = "如 5.20"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        form.addView(rateInput)

        settingsUi.gap(form, 12)
        val switchRow = settingsUi.row()
        switchRow.addView(
            settingsUi.label("立即启用", 15, settingsUi.text, false),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val enableSwitch = MaterialSwitch(this).apply {
            styleSwitch(this)
            isChecked = true
        }
        switchRow.addView(enableSwitch)
        form.addView(switchRow)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("添加币种")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val code = CurrencyStore.normalizeCode(codeInput.text.toString())
                val name = nameInput.text.toString().trim()
                val symbol = symbolInput.text.toString().trim()
                val rateStr = rateInput.text.toString().trim()
                if (!code.matches(Regex("[A-Z]{2,6}"))) {
                    settingsUi.notice("币种代码须为 2~6 位英文字母")
                    return@setOnClickListener
                }
                try {
                    val rate = parsePositiveRate(rateStr)
                    CurrencyStore.saveCurrency(
                        currentLedger.writableDatabase, code, name, symbol, rate, enableSwitch.isChecked
                    )
                    LedgerWidgets.refreshAllAsync(this)
                    dialog.dismiss()
                    render()
                } catch (e: IllegalArgumentException) {
                    settingsUi.notice(e.message)
                }
            }
        }
        dialog.show()
    }

    private fun primaryContainer(): Int = Color.parseColor(if (ui?.dark == true) "#184974" else "#D1E4FF")

    private fun onPrimaryContainer(): Int = Color.parseColor(if (ui?.dark == true) "#D1E4FF" else "#184974")

    private fun styleSwitch(sw: MaterialSwitch) {
        val settingsUi = ui ?: return
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val trackOn = settingsUi.accent
        val trackOff = Color.parseColor(if (settingsUi.dark) "#32353A" else "#E6E8EE")
        val thumbOn = Color.parseColor(if (settingsUi.dark) "#003258" else "#FFFFFF")
        val thumbOff = Color.parseColor(if (settingsUi.dark) "#8D9199" else "#73777F")
        sw.trackTintList = ColorStateList(states, intArrayOf(trackOn, trackOff))
        sw.thumbTintList = ColorStateList(states, intArrayOf(thumbOn, thumbOff))
        sw.trackDecorationTintList = ColorStateList(states, intArrayOf(trackOn, thumbOff))
    }
}
