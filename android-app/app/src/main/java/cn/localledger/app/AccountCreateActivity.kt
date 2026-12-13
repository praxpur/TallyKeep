@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/** Full-screen account creation and editing activity aligned with 小星记账's account_create_activity. */
class AccountCreateActivity : Activity() {
    companion object {
        const val EXTRA_TYPE_NAME = "type_name"
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_SAVED_ACCOUNT_ID = "saved_account_id"

        private const val REQ_PICK_TYPE = 2001
        private const val REQ_NOTIFY_PERMISSION = 4554
    }

    private lateinit var ui: SettingsUi
    private var editMode = false
    private var accountId: String? = null
    private var currentGroupName: String? = null
    private var currentSpec: AccountTypes.Spec? = null
    private var creditAccount = false
    private var profileLoaded = true

    private var selectedIconKey: String? = "@account:cash"
    private var selectedCurrency = "CNY"
    private var initialBalanceValue: BigDecimal = BigDecimal.ZERO
    private var existingBalanceValue: BigDecimal = BigDecimal.ZERO

    private var creditLimitValue = ""
    private var billingDayValue = 0
    private var sameDayNextValue = true
    private var repayModeValue = "fixed"
    private var repayValue = 0
    private var reminderChoiceValue = 0 // 0: 无需提醒, 1: 当天提醒, 2: 提前3天+当天提醒, 3: 提前7天+当天提醒
    private var expiryMonthValue = ""
    private var creditRankingValue = true

    private var includeInNetValue = true
    private var hiddenValue = false
    private var autoHideZeroValue = false

    private var toolbarTitleView: TextView? = null
    private var nameInput: EditText? = null
    private var typeRow: LinearLayout? = null
    private var typeValueView: TextView? = null
    private lateinit var iconPreviewImage: ImageView
    private lateinit var iconPreviewText: TextView
    private lateinit var currencyValueView: TextView
    private lateinit var balanceTitleView: TextView
    private lateinit var balanceSubTitleView: TextView
    private lateinit var balanceValueView: TextView

    private lateinit var creditSectionContainer: LinearLayout
    private lateinit var creditLimitValueView: TextView
    private lateinit var billingDayValueView: TextView
    private lateinit var sameDayNextSwitch: Switch
    private lateinit var repayModeValueView: TextView
    private lateinit var repayDayRow: LinearLayout
    private lateinit var repayDayValueView: TextView
    private lateinit var repayIntervalRow: LinearLayout
    private lateinit var repayIntervalValueView: TextView
    private lateinit var reminderValueView: TextView
    private lateinit var expiryMonthValueView: TextView
    private lateinit var creditRankingSwitch: Switch

    private lateinit var includeInNetSwitch: Switch
    private lateinit var hiddenSwitch: Switch
    private lateinit var autoHideZeroCheck: CheckBox

    private lateinit var remarkInput: EditText
    private var cardNumberContainer: LinearLayout? = null
    private var cardNumberInput: EditText? = null
    private lateinit var bankInput: AutoCompleteTextView

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        ui = SettingsUi.create(this)

        val incomingId = intent?.getStringExtra(EXTRA_ACCOUNT_ID)
        editMode = !incomingId.isNullOrBlank()

        var existingName = ""
        var existingBank = ""
        var existingRemark = ""
        var existingCardNumber = ""

        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            AccountOverviewController.initTables(db)
            AccountTypes.ensure(db)
            AccountProfiles.ensure(db)
            AccountCreditSettings.ensure(db)
            CreditDueReminders.ensure(db)

            if (editMode) {
                val targetId = incomingId!!.trim()
                accountId = targetId
                db.rawQuery(
                    "SELECT name,account_group,bank,icon,balance FROM asset_accounts WHERE id=?",
                    arrayOf(targetId)
                ).use { c ->
                    if (!c.moveToFirst()) {
                        Toast.makeText(this, "账户不存在", Toast.LENGTH_SHORT).show()
                        finish()
                        return
                    }
                    existingName = c.getString(0)
                    currentGroupName = c.getString(1)
                    existingBank = c.getString(2)
                    selectedIconKey = c.getString(3)
                    existingBalanceValue = try {
                        MoneyValues.parse(c.getString(4), true)
                    } catch (_: Exception) {
                        BigDecimal.ZERO
                    }
                }
                val spec = AccountTypes.resolveByName(db, currentGroupName)
                currentSpec = spec
                if (selectedIconKey.isNullOrEmpty()) {
                    selectedIconKey = spec.iconKey
                }
                try {
                    val profile = AccountProfiles.read(db, targetId)
                    val credit = AccountCreditSettings.read(db, targetId)
                    val legacyCredit = spec.credit || credit.length() > 0
                    creditAccount = "credit" == profile.optString(
                        "account_type",
                        if (legacyCredit) "credit" else "normal"
                    )
                    selectedCurrency = profile.optString("currency", "")
                    includeInNetValue = profile.optBoolean("include_in_net", true)
                    hiddenValue = profile.optBoolean("hidden", false)
                    autoHideZeroValue = profile.optBoolean("auto_hide_zero", false)
                    existingRemark = profile.optString("remark", "")
                    existingCardNumber = profile.optString("card_number", "")

                    creditLimitValue = credit.optString("credit_limit", "")
                    billingDayValue = credit.optInt("billing_day", 0)
                    repayModeValue = if ("offset" == credit.optString("repay_mode")) "offset" else "fixed"
                    repayValue = credit.optInt("repay_value", 0)
                    expiryMonthValue = credit.optString("expiry_month", "")
                    sameDayNextValue = credit.optBoolean("same_day_next", true)
                    creditRankingValue = credit.optBoolean("credit_ranking", true)

                    db.rawQuery(
                        "SELECT enabled,lead_days FROM credit_due_reminders WHERE account_id=?",
                        arrayOf(targetId)
                    ).use { rem ->
                        if (rem.moveToFirst() && rem.getInt(0) == 1) {
                            val lead = rem.getInt(1)
                            reminderChoiceValue = when (lead) {
                                3 -> 2
                                7 -> 3
                                else -> 1
                            }
                        }
                    }
                } catch (_: Exception) {
                    profileLoaded = false
                    Toast.makeText(this, "账户资料读取失败，暂不能保存", Toast.LENGTH_LONG).show()
                }
            } else {
                var requestedType = intent?.getStringExtra(EXTRA_TYPE_NAME)
                if (requestedType.isNullOrBlank()) {
                    requestedType = "现金"
                }
                val spec = AccountTypes.resolveByName(db, requestedType)
                currentSpec = spec
                currentGroupName = spec.name
                creditAccount = spec.credit
                selectedIconKey = spec.iconKey
                selectedCurrency = "CNY"
            }
        } finally {
            ledger.close()
        }

        val root = ui.applyWindow()

        val bar = ui.row()
        val back = ImageButton(this)
        back.setImageResource(R.drawable.account_ref_back)
        back.imageTintList = ColorStateList.valueOf(ui.text)
        back.setBackgroundColor(Color.TRANSPARENT)
        back.contentDescription = "返回"
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(ui.dp(56f), ui.dp(56f)))

        val titleView = ui.label(if (editMode) "编辑账户" else "添加$currentGroupName", 18, ui.text, false)
        titleView.gravity = Gravity.CENTER_VERTICAL
        toolbarTitleView = titleView
        bar.addView(titleView, LinearLayout.LayoutParams(0, ui.dp(56f), 1f))

        val saveBtn = ImageButton(this)
        saveBtn.setImageResource(R.drawable.account_ref_save)
        saveBtn.imageTintList = ColorStateList.valueOf(ui.text)
        saveBtn.setBackgroundColor(Color.TRANSPARENT)
        saveBtn.contentDescription = "保存"
        saveBtn.setOnClickListener { saveAccount() }
        bar.addView(saveBtn, LinearLayout.LayoutParams(ui.dp(56f), ui.dp(56f)))
        root.addView(bar, LinearLayout.LayoutParams(-1, ui.dp(56f)))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.clipToPadding = false
        val page = ui.col()
        ui.pad(page, 8, 4, 8, 24)

        page.addView(ui.sectionTitle("基本信息"))

        val nameBox = ui.col()
        ui.pad(nameBox, 16, 10, 16, 10)
        nameBox.background = ui.segmentedShape(ui.surface, 0)
        val nameEt = EditText(this)
        nameEt.setSingleLine(true)
        nameEt.textSize = 14f
        nameEt.hint = if (currentSpec?.borrowAccount == true) "名称" else "账户名称"
        nameEt.setText(existingName)
        nameEt.setTextColor(ui.text)
        nameEt.setHintTextColor(ui.muted)
        nameEt.backgroundTintList = ColorStateList.valueOf(ui.accent)
        nameEt.filters = arrayOf(InputFilter.LengthFilter(30))
        nameInput = nameEt
        nameBox.addView(nameEt, LinearLayout.LayoutParams(-1, -2))
        page.addView(nameBox)

        val typeValue = ui.label(currentGroupName ?: "", 14, ui.muted, false)
        typeValueView = typeValue
        val tRow = buildSettingRow("账户类型", null, typeValue, true) { openTypePicker() }
        tRow.background = ui.segmentedShape(ui.surface, 1)
        tRow.visibility = if (editMode) View.VISIBLE else View.GONE
        typeRow = tRow
        if (editMode) {
            ui.gap(page, 2)
            page.addView(tRow)
        }

        ui.gap(page, 2)
        val iconRow = ui.row()
        iconRow.minimumHeight = ui.dp(56f)
        ui.pad(iconRow, 16, 12, 16, 12)
        iconRow.background = ui.segmentedShape(ui.surface, 1)
        iconRow.addView(ui.label("账户图标", 15, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        iconPreviewImage = ImageView(this)
        iconRow.addView(iconPreviewImage, LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)))
        iconPreviewText = ui.label("", 14, ui.accent, true)
        iconPreviewText.gravity = Gravity.CENTER
        iconRow.addView(iconPreviewText, LinearLayout.LayoutParams(-2, ui.dp(24f)))
        val iconChevron = chevronView()
        val icLp = LinearLayout.LayoutParams(ui.dp(20f), ui.dp(20f))
        icLp.leftMargin = ui.dp(6f)
        iconRow.addView(iconChevron, icLp)
        iconRow.setOnClickListener { showIconPickerDialog() }
        page.addView(iconRow)

        ui.gap(page, 2)
        currencyValueView = ui.label("", 14, ui.muted, false)
        val currencyRow = buildSettingRow("账户币种", null, currencyValueView, true) { showCurrencyDialog() }
        currencyRow.background = ui.segmentedShape(ui.surface, 1)
        page.addView(currencyRow)

        ui.gap(page, 2)
        val balanceRow = ui.row()
        balanceRow.minimumHeight = ui.dp(56f)
        ui.pad(balanceRow, 16, 12, 16, 12)
        balanceRow.background = ui.segmentedShape(ui.surface, 2)
        val balanceLabels = ui.col()
        balanceTitleView = ui.label("账户余额", 15, ui.text, false)
        balanceLabels.addView(balanceTitleView)
        balanceSubTitleView = ui.label("", 12, ui.muted, false)
        ui.pad(balanceSubTitleView, 0, 2, 0, 0)
        balanceLabels.addView(balanceSubTitleView)
        balanceRow.addView(balanceLabels, LinearLayout.LayoutParams(0, -2, 1f))
        balanceValueView = ui.label("0.00", 14, ui.muted, false)
        balanceRow.addView(balanceValueView)
        val balChevron = chevronView()
        val bcLp = LinearLayout.LayoutParams(ui.dp(20f), ui.dp(20f))
        bcLp.leftMargin = ui.dp(6f)
        balanceRow.addView(balChevron, bcLp)
        balanceRow.setOnClickListener { onBalanceRowClicked() }
        page.addView(balanceRow)

        creditSectionContainer = ui.col()
        creditSectionContainer.addView(ui.sectionTitle("信用卡信息"))

        creditLimitValueView = ui.label("", 14, ui.muted, false)
        val creditLimitRow = buildSettingRow("信用额度", null, creditLimitValueView, true) { showCreditLimitDialog() }
        creditLimitRow.background = ui.segmentedShape(ui.surface, 0)
        creditSectionContainer.addView(creditLimitRow)

        ui.gap(creditSectionContainer, 2)
        billingDayValueView = ui.label("", 14, ui.muted, false)
        val billingDayRow = buildSettingRow("账单日", null, billingDayValueView, true) { showBillingDayDialog() }
        billingDayRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(billingDayRow)

        ui.gap(creditSectionContainer, 2)
        sameDayNextSwitch = Switch(this)
        sameDayNextSwitch.isChecked = sameDayNextValue
        sameDayNextSwitch.setOnCheckedChangeListener { _, checked -> sameDayNextValue = checked }
        val sameDayNextRow = buildSwitchRow("账单日当天的消费计入下一期", sameDayNextSwitch)
        sameDayNextRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(sameDayNextRow)

        ui.gap(creditSectionContainer, 2)
        repayModeValueView = ui.label("", 14, ui.muted, false)
        val repayModeRow = buildSettingRow("还款日类型", null, repayModeValueView, true) { showRepayModeDialog() }
        repayModeRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(repayModeRow)

        ui.gap(creditSectionContainer, 2)
        repayDayValueView = ui.label("", 14, ui.muted, false)
        repayDayRow = buildSettingRow("还款日", null, repayDayValueView, true) { showRepayDayDialog() }
        repayDayRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(repayDayRow)

        repayIntervalValueView = ui.label("", 14, ui.muted, false)
        repayIntervalRow = buildSettingRow("还款间隔", null, repayIntervalValueView, true) { showRepayIntervalDialog() }
        repayIntervalRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(repayIntervalRow)

        ui.gap(creditSectionContainer, 2)
        reminderValueView = ui.label("", 14, ui.muted, false)
        val reminderRow = buildSettingRow("还款提醒", null, reminderValueView, true) { showReminderDialog() }
        reminderRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(reminderRow)

        ui.gap(creditSectionContainer, 2)
        expiryMonthValueView = ui.label("", 14, ui.muted, false)
        val expiryMonthRow = buildSettingRow("到期月份", null, expiryMonthValueView, true) { showExpiryMonthDialog() }
        expiryMonthRow.background = ui.segmentedShape(ui.surface, 1)
        creditSectionContainer.addView(expiryMonthRow)

        ui.gap(creditSectionContainer, 2)
        val rankingRow = ui.row()
        rankingRow.minimumHeight = ui.dp(56f)
        ui.pad(rankingRow, 16, 10, 16, 10)
        rankingRow.background = ui.segmentedShape(ui.surface, 2)
        val rankingLabel = ui.label("参与「今日支付推荐」", 15, ui.text, false)
        rankingRow.addView(rankingLabel)
        val rankingHelp = ui.label("  ⓘ", 14, ui.muted, false)
        rankingHelp.setOnClickListener {
            ui.notice("开启后，该信用账户将根据账单日和还款日参与免息期测算与今日支付推荐排序。")
        }
        rankingRow.addView(rankingHelp, LinearLayout.LayoutParams(0, -2, 1f))
        creditRankingSwitch = Switch(this)
        creditRankingSwitch.isChecked = creditRankingValue
        creditRankingSwitch.setOnCheckedChangeListener { _, checked -> creditRankingValue = checked }
        rankingRow.addView(creditRankingSwitch)
        rankingRow.setOnClickListener { creditRankingSwitch.toggle() }
        creditSectionContainer.addView(rankingRow)

        page.addView(creditSectionContainer)

        page.addView(ui.sectionTitle("账户设置"))

        includeInNetSwitch = Switch(this)
        includeInNetSwitch.isChecked = includeInNetValue
        includeInNetSwitch.setOnCheckedChangeListener { _, checked -> includeInNetValue = checked }
        val includeRow = buildSwitchRow("计入净资产", includeInNetSwitch)
        includeRow.background = ui.segmentedShape(ui.surface, 0)
        page.addView(includeRow)

        ui.gap(page, 2)
        hiddenSwitch = Switch(this)
        hiddenSwitch.isChecked = hiddenValue
        hiddenSwitch.setOnCheckedChangeListener { _, checked -> hiddenValue = checked }
        val hiddenRow = buildSwitchRow("隐藏账户", hiddenSwitch)
        hiddenRow.background = ui.segmentedShape(ui.surface, 1)
        page.addView(hiddenRow)

        ui.gap(page, 2)
        val autoHideRow = ui.row()
        autoHideRow.minimumHeight = ui.dp(52f)
        ui.pad(autoHideRow, 12, 6, 16, 6)
        autoHideRow.background = ui.segmentedShape(ui.surface, 2)
        autoHideZeroCheck = CheckBox(this)
        autoHideZeroCheck.text = "余额为0时自动隐藏，非0时自动显示"
        autoHideZeroCheck.textSize = 13f
        autoHideZeroCheck.setTextColor(ui.muted)
        autoHideZeroCheck.buttonTintList = ColorStateList.valueOf(ui.accent)
        autoHideZeroCheck.isChecked = autoHideZeroValue
        autoHideZeroCheck.setOnCheckedChangeListener { _, checked -> autoHideZeroValue = checked }
        autoHideRow.addView(autoHideZeroCheck, LinearLayout.LayoutParams(-1, -2))
        page.addView(autoHideRow)

        page.addView(ui.sectionTitle("扩展信息（选填）"))

        val remarkBox = ui.col()
        ui.pad(remarkBox, 16, 10, 16, 12)
        remarkBox.background = ui.segmentedShape(ui.surface, 0)
        remarkBox.addView(ui.label("备注", 12, ui.muted, false))
        remarkInput = EditText(this)
        remarkInput.textSize = 14f
        remarkInput.hint = "备注"
        remarkInput.setText(existingRemark)
        remarkInput.setTextColor(ui.text)
        remarkInput.setHintTextColor(ui.muted)
        remarkInput.backgroundTintList = ColorStateList.valueOf(ui.accent)
        remarkInput.filters = arrayOf(InputFilter.LengthFilter(300))
        remarkBox.addView(remarkInput, LinearLayout.LayoutParams(-1, -2))
        page.addView(remarkBox)

        val cardContainer = ui.col()
        cardNumberContainer = cardContainer
        ui.gap(cardContainer, 2)
        val cardNumberCard = ui.col()
        ui.pad(cardNumberCard, 16, 10, 16, 12)
        cardNumberCard.background = ui.segmentedShape(ui.surface, 1)
        cardNumberCard.addView(ui.label("卡号", 12, ui.muted, false))
        val cnEt = EditText(this)
        cnEt.setSingleLine(true)
        cnEt.textSize = 14f
        cnEt.inputType = InputType.TYPE_CLASS_NUMBER
        cnEt.hint = "卡号"
        cnEt.setText(existingCardNumber)
        cnEt.setTextColor(ui.text)
        cnEt.setHintTextColor(ui.muted)
        cnEt.backgroundTintList = ColorStateList.valueOf(ui.accent)
        cnEt.filters = arrayOf(InputFilter.LengthFilter(30))
        cardNumberInput = cnEt
        cardNumberCard.addView(cnEt, LinearLayout.LayoutParams(-1, -2))
        cardContainer.addView(cardNumberCard)
        page.addView(cardContainer)

        ui.gap(page, 2)
        val bankBox = ui.col()
        ui.pad(bankBox, 16, 10, 16, 12)
        bankBox.background = ui.segmentedShape(ui.surface, 2)
        bankBox.addView(ui.label("其他信息（银行或机构）", 12, ui.muted, false))
        val banks = LinkedHashSet<String>()
        banks.addAll(listOf("中国工商银行", "中国农业银行", "中国银行", "中国建设银行", "交通银行", "招商银行", "邮储银行"))
        val bankLedger = Ledger(this)
        try {
            bankLedger.readableDatabase.rawQuery(
                "SELECT DISTINCT bank FROM asset_accounts WHERE bank<>'' ORDER BY bank",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { banks.add(it) }
                }
            }
        } finally {
            bankLedger.close()
        }
        bankInput = AutoCompleteTextView(this)
        bankInput.textSize = 14f
        bankInput.hint = "其他信息"
        bankInput.setText(existingBank, false)
        bankInput.setTextColor(ui.text)
        bankInput.setHintTextColor(ui.muted)
        bankInput.backgroundTintList = ColorStateList.valueOf(ui.accent)
        bankInput.filters = arrayOf(InputFilter.LengthFilter(300))
        bankInput.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, ArrayList(banks)))
        bankInput.threshold = 0
        bankBox.addView(bankInput, LinearLayout.LayoutParams(-1, -2))
        page.addView(bankBox)

        scroll.addView(page, LinearLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        refreshDynamicUi()
    }

    override fun onResume() {
        super.onResume()
        AppearanceSettings.refreshIfChanged(this)
    }

    private fun chevronView(): ImageView =
        ImageView(this).apply {
            setImageResource(R.drawable.account_ref_arrow_right)
            imageTintList = ColorStateList.valueOf(ui.muted)
        }

    private fun buildSettingRow(
        title: String,
        subtitle: String?,
        rightValueView: TextView?,
        showChevron: Boolean,
        onClick: (() -> Unit)?
    ): LinearLayout {
        val row = ui.row()
        row.minimumHeight = ui.dp(56f)
        ui.pad(row, 16, 12, 16, 12)

        val left = ui.col()
        left.addView(ui.label(title, 15, ui.text, false))
        if (!subtitle.isNullOrEmpty()) {
            val sub = ui.label(subtitle, 12, ui.muted, false)
            ui.pad(sub, 0, 2, 0, 0)
            left.addView(sub)
        }
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        if (rightValueView != null) {
            row.addView(rightValueView)
        }
        if (showChevron) {
            val chevron = chevronView()
            val lp = LinearLayout.LayoutParams(ui.dp(20f), ui.dp(20f))
            lp.leftMargin = ui.dp(6f)
            row.addView(chevron, lp)
        }
        if (onClick != null) {
            row.setOnClickListener { onClick() }
        }
        return row
    }

    private fun buildSwitchRow(title: String, sw: Switch): LinearLayout {
        val row = ui.row()
        row.minimumHeight = ui.dp(56f)
        ui.pad(row, 16, 10, 16, 10)
        row.addView(ui.label(title, 15, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun refreshDynamicUi() {
        if (!editMode) {
            toolbarTitleView?.text = "添加$currentGroupName"
        }
        nameInput?.hint = if (currentSpec?.borrowAccount == true) "名称" else "账户名称"
        typeValueView?.text = currentGroupName

        val iconRes = AccountOverviewController.accountIconResource(selectedIconKey)
        if (selectedIconKey.isNullOrEmpty() || iconRes != 0) {
            iconPreviewImage.visibility = View.VISIBLE
            iconPreviewImage.setImageResource(
                if (iconRes == 0) R.drawable.account_choice_ic_account_cash else iconRes
            )
            iconPreviewText.visibility = View.GONE
        } else {
            iconPreviewImage.visibility = View.GONE
            iconPreviewText.visibility = View.VISIBLE
            iconPreviewText.text = selectedIconKey
        }

        currencyValueView.text = if ("CNY" == selectedCurrency) "人民币（CNY）" else "未设置"

        if (editMode) {
            if (creditAccount) {
                balanceTitleView.text = "当前欠款"
                balanceSubTitleView.visibility = View.VISIBLE
                balanceSubTitleView.text = "已有账户余额请在账户详情中核对"
                var displayDebt = existingBalanceValue.negate().setScale(2, RoundingMode.HALF_UP)
                if (displayDebt.signum() == 0) displayDebt = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                balanceValueView.text = displayDebt.toPlainString()
            } else {
                balanceTitleView.text = "账户余额"
                balanceSubTitleView.visibility = View.VISIBLE
                balanceSubTitleView.text = "已有账户余额请在账户详情中核对"
                balanceValueView.text = existingBalanceValue.setScale(2, RoundingMode.HALF_UP).toPlainString()
            }
        } else {
            when {
                creditAccount -> {
                    balanceTitleView.text = "当前欠款"
                    balanceSubTitleView.visibility = View.VISIBLE
                    balanceSubTitleView.text = "正数表示欠款，负数表示还款溢出"
                }
                currentSpec?.borrowAccount == true -> {
                    balanceTitleView.text = "账户余额"
                    balanceSubTitleView.visibility = View.VISIBLE
                    balanceSubTitleView.text = "正数表示借出，负数表示借入"
                }
                else -> {
                    balanceTitleView.text = "账户余额"
                    balanceSubTitleView.visibility = View.GONE
                }
            }
            balanceValueView.text = initialBalanceValue.setScale(2, RoundingMode.HALF_UP).toPlainString()
        }

        creditSectionContainer.visibility = if (creditAccount) View.VISIBLE else View.GONE
        if (creditAccount) {
            creditLimitValueView.text = if (creditLimitValue.isEmpty()) "未设置" else creditLimitValue
            billingDayValueView.text = if (billingDayValue > 0) "每月${billingDayValue}号" else "未设置"
            val offset = "offset" == repayModeValue
            repayModeValueView.text = if (offset) "账单日后间隔若干天" else "固定日期"
            repayDayRow.visibility = if (offset) View.GONE else View.VISIBLE
            repayIntervalRow.visibility = if (offset) View.VISIBLE else View.GONE
            repayDayValueView.text = if (!offset && repayValue > 0) "每月${repayValue}号" else "未设置"
            repayIntervalValueView.text = if (offset && repayValue > 0) "${repayValue}天" else "未设置"
            val reminderLabels = arrayOf("无需提醒", "当天提醒", "提前3天+当天提醒", "提前7天+当天提醒")
            reminderValueView.text = reminderLabels[max(0, min(3, reminderChoiceValue))]
            expiryMonthValueView.text = if (expiryMonthValue.isEmpty()) "未设置" else expiryMonthValue
        }

        val showCardField = currentSpec?.cardAccount == true ||
            creditAccount ||
            (cardNumberInput?.text?.toString()?.trim()?.isNotEmpty() == true)
        cardNumberContainer?.visibility = if (showCardField) View.VISIBLE else View.GONE
    }

    private fun openTypePicker() {
        val intent = Intent(this, AccountTypeSelectActivity::class.java)
            .putExtra(AccountTypeSelectActivity.EXTRA_PICK_ONLY, true)
        startActivityForResult(intent, REQ_PICK_TYPE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_TYPE && resultCode == RESULT_OK && data != null) {
            val picked = data.getStringExtra(AccountTypeSelectActivity.EXTRA_TYPE_NAME)
            if (!picked.isNullOrBlank()) {
                val ledger = Ledger(this)
                val spec = try {
                    AccountTypes.resolveByName(ledger.readableDatabase, picked.trim())
                } finally {
                    ledger.close()
                }
                currentSpec = spec
                currentGroupName = spec.name
                creditAccount = spec.credit
                if (selectedIconKey == null || selectedIconKey!!.startsWith("@account:")) {
                    selectedIconKey = spec.iconKey
                }
                refreshDynamicUi()
            }
        }
    }

    private fun showIconPickerDialog() {
        val labels = arrayOf("现金", "银行卡", "信用卡", "借贷", "网络账户", "车辆", "卡片样式二", "卡片样式三", "充值账户", "云账户", "加油账户", "自定义文字")
        val values = arrayOf("@account:cash", "@account:card", "@account:credit", "@account:borrow", "@account:online", "@account:car", "@account:card3", "@account:card4", "@account:prepaid", "@account:cloud", "@account:fuel", "")
        val icons = intArrayOf(
            R.drawable.account_choice_ic_account_cash,
            R.drawable.account_choice_ic_account_card,
            R.drawable.account_choice_ic_account_card2,
            R.drawable.account_choice_ic_account_borrow,
            R.drawable.account_choice_ic_account_net,
            R.drawable.account_choice_ic_account_car,
            R.drawable.account_choice_ic_account_card3,
            R.drawable.account_choice_ic_account_card4,
            R.drawable.account_choice_ic_account_chongdian,
            R.drawable.account_choice_ic_account_cloud,
            R.drawable.account_choice_ic_account_jiayou,
            R.drawable.account_choice_ic_account_custom
        )
        val p8 = ui.dp(8f)
        val p24 = ui.dp(24f)
        val p72 = ui.dp(72f)
        val grid = ui.col()
        grid.setPadding(p8, 0, p8, p8)
        val scroll = ScrollView(this)
        scroll.addView(grid)
        val picker = MaterialAlertDialogBuilder(this)
            .setTitle("选择图标").setView(scroll).setNegativeButton("取消", null).create()

        for (row in 0 until (labels.size + 3) / 4) {
            val line = LinearLayout(this)
            for (column in 0 until 4) {
                val index = row * 4 + column
                if (index >= labels.size) {
                    line.addView(View(this), LinearLayout.LayoutParams(0, p72, 1f))
                    continue
                }
                val cell = ui.col()
                cell.gravity = Gravity.CENTER
                cell.setPadding(0, p8, 0, p8)
                val image = ImageView(this)
                image.setImageResource(icons[index])
                val imageParams = LinearLayout.LayoutParams(p24, p24)
                imageParams.setMargins(p8, p8, p8, p8)
                cell.addView(image, imageParams)
                val lbl = ui.label(labels[index], 12, ui.muted, false)
                lbl.gravity = Gravity.CENTER
                cell.addView(lbl)
                cell.contentDescription = labels[index]
                cell.setOnClickListener {
                    picker.dismiss()
                    if (index == labels.size - 1) {
                        val custom = EditText(this)
                        custom.setSingleLine(true)
                        custom.hint = "图标文字"
                        val curIcon = selectedIconKey
                        if (curIcon != null && !curIcon.startsWith("@account:")) {
                            custom.setText(curIcon)
                        }
                        MaterialAlertDialogBuilder(this)
                            .setTitle("自定义图标文字")
                            .setView(custom)
                            .setNegativeButton("取消", null)
                            .setPositiveButton("确定") { _, _ ->
                                val txt = custom.text.toString().trim()
                                selectedIconKey = if (txt.isEmpty()) currentSpec?.iconKey else txt
                                refreshDynamicUi()
                            }
                            .show()
                    } else {
                        selectedIconKey = values[index]
                        refreshDynamicUi()
                    }
                }
                line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            grid.addView(line)
        }
        picker.show()
    }

    private fun showCurrencyDialog() {
        val items = arrayOf("人民币（CNY）", "未设置")
        val checked = if ("CNY" == selectedCurrency) 0 else 1
        MaterialAlertDialogBuilder(this)
            .setTitle("账户币种")
            .setSingleChoiceItems(items, checked) { dialog, which ->
                selectedCurrency = if (which == 0) "CNY" else ""
                refreshDynamicUi()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun onBalanceRowClicked() {
        if (editMode) {
            Toast.makeText(this, "已有账户余额请在账户详情中点击「核对余额」修改", Toast.LENGTH_SHORT).show()
            return
        }
        val wrap = ui.col()
        ui.pad(wrap, 20, 8, 20, 0)
        if (creditAccount) {
            wrap.addView(ui.label("正数表示欠款，负数表示还款溢出", 12, ui.muted, false))
        } else if (currentSpec?.borrowAccount == true) {
            wrap.addView(ui.label("正数表示借出，负数表示借入", 12, ui.muted, false))
        }
        val input = EditText(this)
        input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val currentText = if (initialBalanceValue.signum() == 0) "" else initialBalanceValue.toPlainString()
        input.hint = "0.00"
        input.setText(currentText)
        input.selectAll()
        wrap.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle(if (creditAccount) "当前欠款" else "账户余额")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) {
                    initialBalanceValue = BigDecimal.ZERO
                    refreshDynamicUi()
                    return@setPositiveButton
                }
                try {
                    val value = MoneyValues.parse(raw, false)
                    if (value.scale() > 2) throw IllegalArgumentException("金额最多两位小数")
                    initialBalanceValue = value
                    refreshDynamicUi()
                } catch (_: Exception) {
                    Toast.makeText(this, "请输入有效金额（最多两位小数）", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showCreditLimitDialog() {
        val wrap = ui.col()
        ui.pad(wrap, 20, 8, 20, 0)
        val input = EditText(this)
        input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        input.hint = "信用额度（可留空）"
        input.setText(creditLimitValue)
        input.selectAll()
        wrap.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle("信用额度")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setNeutralButton("清除") { _, _ ->
                creditLimitValue = ""
                refreshDynamicUi()
            }
            .setPositiveButton("确定") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) {
                    creditLimitValue = ""
                    refreshDynamicUi()
                    return@setPositiveButton
                }
                try {
                    val value = MoneyValues.parse(raw, false)
                    if (value.signum() < 0 || value.scale() > 2) throw IllegalArgumentException()
                    creditLimitValue = value.toPlainString()
                    refreshDynamicUi()
                } catch (_: Exception) {
                    Toast.makeText(this, "信用额度须为非负数，最多两位小数", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showBillingDayDialog() {
        val options = Array(32) { i -> if (i == 0) "未设置" else "每月${i}号" }
        val checked = if (billingDayValue in 1..31) billingDayValue else 0
        MaterialAlertDialogBuilder(this)
            .setTitle("账单日")
            .setSingleChoiceItems(options, checked) { dialog, which ->
                billingDayValue = which
                refreshDynamicUi()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showRepayModeDialog() {
        val options = arrayOf("固定日期", "账单日后间隔若干天")
        val checked = if ("offset" == repayModeValue) 1 else 0
        MaterialAlertDialogBuilder(this)
            .setTitle("还款日类型")
            .setSingleChoiceItems(options, checked) { dialog, which ->
                val nextMode = if (which == 1) "offset" else "fixed"
                if (nextMode != repayModeValue) {
                    repayModeValue = nextMode
                    if ("fixed" == repayModeValue && repayValue > 31) {
                        repayValue = 0
                    }
                }
                refreshDynamicUi()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showRepayDayDialog() {
        val options = Array(32) { i -> if (i == 0) "未设置" else "每月${i}号" }
        val checked = if (repayValue in 1..31) repayValue else 0
        MaterialAlertDialogBuilder(this)
            .setTitle("还款日")
            .setSingleChoiceItems(options, checked) { dialog, which ->
                repayValue = which
                refreshDynamicUi()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showRepayIntervalDialog() {
        val wrap = ui.col()
        ui.pad(wrap, 20, 8, 20, 0)
        val input = EditText(this)
        input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.hint = "间隔天数 1–60（可留空）"
        input.setText(if (repayValue > 0) repayValue.toString() else "")
        input.selectAll()
        wrap.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle("还款间隔（天）")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setNeutralButton("清除") { _, _ ->
                repayValue = 0
                refreshDynamicUi()
            }
            .setPositiveButton("确定") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) {
                    repayValue = 0
                    refreshDynamicUi()
                    return@setPositiveButton
                }
                try {
                    val value = raw.toInt()
                    if (value < 1 || value > 60) throw NumberFormatException()
                    repayValue = value
                    refreshDynamicUi()
                } catch (_: NumberFormatException) {
                    Toast.makeText(this, "还款间隔须为 1–60 天", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showReminderDialog() {
        val options = arrayOf("无需提醒", "当天提醒", "提前3天+当天提醒", "提前7天+当天提醒")
        MaterialAlertDialogBuilder(this)
            .setTitle("还款提醒")
            .setSingleChoiceItems(options, reminderChoiceValue) { dialog, which ->
                reminderChoiceValue = which
                refreshDynamicUi()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showExpiryMonthDialog() {
        val wrap = ui.col()
        ui.pad(wrap, 20, 8, 20, 0)
        val input = EditText(this)
        input.setSingleLine(true)
        input.hint = "格式 yyyy-MM（如 2028-12，可留空）"
        input.setText(expiryMonthValue)
        input.selectAll()
        wrap.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle("到期月份")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setNeutralButton("清除") { _, _ ->
                expiryMonthValue = ""
                refreshDynamicUi()
            }
            .setPositiveButton("确定") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotEmpty()) {
                    try {
                        YearMonth.parse(raw)
                    } catch (_: Exception) {
                        Toast.makeText(this, "到期月份格式应为 yyyy-MM", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                }
                expiryMonthValue = raw
                refreshDynamicUi()
            }
            .show()
    }

    private fun saveAccount() {
        val trimmedName = nameInput?.text?.toString()?.trim() ?: ""
        if (trimmedName.isEmpty()) {
            Toast.makeText(this, "请输入账户名称", Toast.LENGTH_SHORT).show()
            return
        }
        val groupName = currentGroupName?.trim() ?: ""
        if (groupName.isEmpty()) {
            Toast.makeText(this, "请选择账户类型", Toast.LENGTH_SHORT).show()
            return
        }
        if (!profileLoaded) {
            Toast.makeText(this, "账户资料读取失败，请重试", Toast.LENGTH_LONG).show()
            return
        }

        val targetId = if (editMode) accountId!! else UUID.randomUUID().toString()
        val remark = remarkInput.text.toString().trim()
        val cardNumber = cardNumberInput?.text?.toString()?.trim() ?: ""
        val bank = bankInput.text.toString().trim()

        try {
            val ledger = Ledger(this)
            try {
                val db = ledger.writableDatabase
                AccountOverviewController.initTables(db)
                AccountTypes.ensure(db)
                AccountProfiles.ensure(db)
                AccountCreditSettings.ensure(db)
                CreditDueReminders.ensure(db)

                val accountCv = ContentValues().apply {
                    put("name", trimmedName)
                    put("account_group", groupName)
                    put("bank", bank)
                    put("icon", selectedIconKey ?: "")
                }

                val profileCv = AccountProfiles.values(
                    targetId,
                    if (creditAccount) "credit" else "normal",
                    remark,
                    selectedCurrency,
                    includeInNetValue,
                    hiddenValue,
                    autoHideZeroValue,
                    cardNumber
                )

                val creditCv: ContentValues? = if (creditAccount) {
                    AccountCreditSettings.values(
                        targetId,
                        creditLimitValue,
                        billingDayValue,
                        repayModeValue,
                        repayValue,
                        expiryMonthValue,
                        sameDayNextValue,
                        creditRankingValue
                    )
                } else {
                    null
                }

                db.beginTransaction()
                try {
                    if (!editMode) {
                        val storedBalance = if (creditAccount && initialBalanceValue.signum() != 0) {
                            initialBalanceValue.negate()
                        } else {
                            initialBalanceValue
                        }
                        if (storedBalance.scale() > 2) throw IllegalArgumentException("余额最多两位小数")
                        accountCv.put("id", targetId)
                        accountCv.put("balance", storedBalance.toPlainString())
                        db.rawQuery("SELECT COALESCE(MAX(sort_order),-1)+1 FROM asset_accounts", null).use { order ->
                            if (order.moveToFirst()) accountCv.put("sort_order", order.getInt(0))
                        }
                        db.insertOrThrow("asset_accounts", null, accountCv)
                    } else {
                        if (db.update("asset_accounts", accountCv, "id=?", arrayOf(targetId)) != 1) {
                            throw IllegalStateException("账户不存在")
                        }
                    }

                    AccountProfiles.save(db, profileCv)
                    if (creditCv != null) {
                        AccountCreditSettings.save(db, creditCv)
                        if ("CNY" == selectedCurrency) {
                            val remCv = ContentValues().apply {
                                put("account_id", targetId)
                                put("enabled", if (reminderChoiceValue == 0) 0 else 1)
                                put("lead_days", if (reminderChoiceValue == 2) 3 else if (reminderChoiceValue == 3) 7 else 0)
                            }
                            db.insertWithOnConflict("credit_due_reminders", null, remCv, SQLiteDatabase.CONFLICT_REPLACE)
                        } else if (reminderChoiceValue > 0) {
                            throw IllegalArgumentException("还款提醒仅支持人民币（CNY）信用账户")
                        }
                    } else {
                        CreditDueReminders.deleteForAccount(db, targetId)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                ledger.close()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
            return
        }

        if (creditAccount && reminderChoiceValue > 0) {
            CreditDueReminders.requestCheck(this)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY_PERMISSION)
            }
        }
        LedgerWidgets.refreshAllAsync(this)

        val result = Intent().putExtra(EXTRA_SAVED_ACCOUNT_ID, targetId)
        setResult(RESULT_OK, result)
        finish()
    }
}
