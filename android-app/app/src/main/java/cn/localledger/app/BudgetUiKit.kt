package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal
import java.text.DecimalFormat
import kotlin.math.abs
import kotlin.math.max

/** Shared palette, formatting, icon presets, and Material 3 helpers for budget screens. */
object BudgetUiKit {
    class IconOption internal constructor(
        @JvmField val key: String,
        @JvmField val label: String,
        @JvmField val resId: Int
    )

    @JvmField
    val ICON_OPTIONS = arrayOf(
        IconOption("", "默认预算", R.drawable.reference_ic_default_budget),
        IconOption("meals", "餐饮", R.drawable.category_ref_ic_food_wucan),
        IconOption("shopping", "购物", R.drawable.category_ref_ic_type_shopping),
        IconOption("transportation", "交通", R.drawable.category_ref_ic_type_car),
        IconOption("housing", "居家", R.drawable.category_ref_ic_type_home),
        IconOption("entertainment", "娱乐", R.drawable.category_ref_ic_type_play),
        IconOption("medical", "医疗", R.drawable.category_ref_ic_type_medical),
        IconOption("childrearing", "育儿", R.drawable.category_ref_ic_type_baby),
        IconOption("salary", "收入", R.drawable.category_ref_ic_income_gzsl),
        IconOption("class", "分类", R.drawable.budget_ic_class)
    )

    @JvmField
    val COLOR_OPTIONS = intArrayOf(
        0xFFBA1A1A.toInt(), // Xiaoxing Expense Red
        0xFF35618E.toInt(), // Xiaoxing Primary Blue
        0xFF0D7A5F.toInt(), // Xiaoxing Income Green
        0xFF6A5778.toInt(), // Xiaoxing Tertiary
        0xFFC25E00.toInt(), // Amber / Orange
        0xFF006782.toInt(), // Cyan-Teal
        0xFF9C4146.toInt(), // Rose
        0xFF535F70.toInt()  // Xiaoxing Secondary Slate
    )

    @JvmStatic
    fun money(amount: BigDecimal?): String {
        if (amount == null) return "0.00"
        val fmt = DecimalFormat("#,##0.00")
        return fmt.format(amount)
    }

    @JvmStatic
    fun signedYuan(amount: BigDecimal?): String {
        if (amount == null) return "¥0.00"
        return if (amount.signum() < 0) "-¥" + money(amount.abs()) else "¥" + money(amount)
    }

    @JvmStatic
    fun signedDeltaYuan(amount: BigDecimal?): String {
        if (amount == null || amount.signum() == 0) return "¥0.00"
        return if (amount.signum() > 0) "+¥" + money(amount) else "-¥" + money(amount.abs())
    }

    @JvmStatic
    fun resolveIconRes(b: BudgetStore.Budget): Int {
        return resolveIconRes(null, b.iconKey, b.category, b.kind)
    }

    @JvmStatic
    fun resolveIconRes(
        categoryLookup: Map<String, CategoryStore.Category>?,
        b: BudgetStore.Budget
    ): Int {
        return resolveIconRes(categoryLookup, b.iconKey, b.category, b.kind)
    }

    @JvmStatic
    fun resolveIconRes(iconKey: String?, categoryCsv: String?, kind: String?): Int {
        return resolveIconRes(null, iconKey, categoryCsv, kind)
    }

    @JvmStatic
    fun resolveIconRes(
        categoryLookup: Map<String, CategoryStore.Category>?,
        iconKey: String?,
        categoryCsv: String?,
        kind: String?
    ): Int {
        if (!iconKey.isNullOrEmpty()) {
            for (opt in ICON_OPTIONS) {
                if (opt.key == iconKey) return opt.resId
            }
            return ReferenceCategoryIcon.resource(iconKey, iconKey, BudgetStore.KIND_INCOME == kind)
        }
        if (!categoryCsv.isNullOrEmpty()) {
            val cats = BudgetStore.splitTokens(categoryCsv)
            if (cats.size == 1) {
                val cat = cats[0]
                return CategoryStore.iconResource(
                    categoryLookup, cat, BudgetStore.KIND_INCOME == kind
                )
            }
            return R.drawable.budget_ic_class
        }
        return if (BudgetStore.KIND_INCOME == kind) {
            R.drawable.category_ref_ic_income_gzsl
        } else {
            R.drawable.reference_ic_default_budget
        }
    }

    @JvmStatic
    fun resolveIconColor(b: BudgetStore.Budget, ui: SettingsUi): Int {
        return resolveIconColor(b.iconColor, b.kind, ui)
    }

    @JvmStatic
    fun resolveIconColor(customColor: Int, kind: String?, ui: SettingsUi): Int {
        if (customColor != 0) return customColor
        if (BudgetStore.KIND_EXPENSES == kind) return errorColor(ui)
        if (BudgetStore.KIND_INCOME == kind) return okColor(ui)
        return ui.accent
    }

    @JvmStatic
    fun resolveIconColor(index: Int): Int {
        return COLOR_OPTIONS[abs(index) % COLOR_OPTIONS.size]
    }

    @JvmStatic
    fun softTint(color: Int, dark: Boolean): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return Color.argb(if (dark) 48 else 34, r, g, b)
    }

    @JvmStatic
    fun cardSurface(ui: SettingsUi): Int = ui.surface

    @JvmStatic
    fun surfaceVariant(ui: SettingsUi): Int = if (ui.dark) 0xFF272A2F.toInt() else 0xFFE6E8EE.toInt()

    @JvmStatic
    fun surfaceHighColor(ui: SettingsUi): Int = if (ui.dark) 0xFF272A2F.toInt() else 0xFFE6E8EE.toInt()

    @JvmStatic
    fun surfaceHighestColor(ui: SettingsUi): Int = if (ui.dark) 0xFF32353A.toInt() else 0xFFE1E2E8.toInt()

    @JvmStatic
    fun errorColor(ui: SettingsUi): Int = if (ui.dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()

    @JvmStatic
    fun okColor(ui: SettingsUi): Int = if (ui.dark) 0xFF5DD4B1.toInt() else 0xFF0D7A5F.toInt()

    @JvmStatic
    fun trackColor(ui: SettingsUi): Int = if (ui.dark) 0xFF32353A.toInt() else 0xFFE1E2E8.toInt()

    @JvmStatic
    fun fabContainerColor(ui: SettingsUi): Int = if (ui.dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()

    @JvmStatic
    fun fabContentColor(ui: SettingsUi): Int = if (ui.dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()

    @JvmStatic
    fun onPrimaryColor(ui: SettingsUi): Int = if (ui.dark) 0xFF003258.toInt() else 0xFFFFFFFF.toInt()

    @JvmStatic
    fun outlineColor(ui: SettingsUi): Int = if (ui.dark) 0xFF8D9199.toInt() else 0xFF73777F.toInt()

    @JvmStatic
    fun outlineVariantColor(ui: SettingsUi): Int = if (ui.dark) 0xFF42474E.toInt() else 0xFFC3C7CF.toInt()

    @JvmStatic
    fun checkTintList(ui: SettingsUi): ColorStateList {
        return ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            ),
            intArrayOf(ui.accent, outlineColor(ui))
        )
    }

    @JvmStatic
    fun styleSwitch(sw: MaterialSwitch, ui: SettingsUi) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        sw.trackTintList = ColorStateList(states, intArrayOf(ui.accent, surfaceHighestColor(ui)))
        sw.thumbTintList = ColorStateList(states, intArrayOf(onPrimaryColor(ui), outlineColor(ui)))
        sw.trackDecorationTintList = ColorStateList(states, intArrayOf(ui.accent, outlineColor(ui)))
    }

    @JvmStatic
    fun styleTextInput(til: TextInputLayout, ui: SettingsUi) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf()
        )
        val stroke = ColorStateList(states, intArrayOf(ui.accent, outlineColor(ui)))
        til.setBoxStrokeColorStateList(stroke)
        til.hintTextColor = ColorStateList(states, intArrayOf(ui.accent, ui.muted))
        til.defaultHintTextColor = ColorStateList.valueOf(ui.muted)
        til.setPrefixTextColor(ColorStateList.valueOf(ui.muted))
        til.setHelperTextColor(ColorStateList.valueOf(ui.muted))
    }

    @JvmStatic
    fun styleEditText(et: EditText, ui: SettingsUi) {
        et.setTextColor(ui.text)
        et.setHintTextColor(ui.muted)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf()
        )
        et.backgroundTintList = ColorStateList(states, intArrayOf(ui.accent, outlineColor(ui)))
    }

    @JvmStatic
    fun styleOutlinedButton(
        btn: MaterialButton,
        ui: SettingsUi,
        textColor: Int,
        strokeColor: Int
    ) {
        btn.setTextColor(textColor)
        btn.iconTint = ColorStateList.valueOf(textColor)
        btn.strokeColor = ColorStateList.valueOf(strokeColor)
        btn.strokeWidth = ui.dp(1f)
        btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        btn.rippleColor = ColorStateList.valueOf(softTint(ui.accent, ui.dark))
    }

    @JvmStatic
    fun styleToggleButton(btn: MaterialButton, ui: SettingsUi) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        btn.backgroundTintList = ColorStateList(states, intArrayOf(ui.accentSoft, cardSurface(ui)))
        btn.setTextColor(ColorStateList(states, intArrayOf(ui.accent, ui.text)))
        btn.iconTint = ColorStateList(states, intArrayOf(ui.accent, ui.muted))
        btn.strokeColor = ColorStateList(states, intArrayOf(ui.accent, outlineVariantColor(ui)))
        btn.strokeWidth = ui.dp(1f)
        btn.rippleColor = ColorStateList.valueOf(softTint(ui.accent, ui.dark))
    }

    @JvmStatic
    fun pillBg(color: Int, radiusPx: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = radiusPx.toFloat()
        return d
    }

    @JvmStatic
    fun outlinedBg(fill: Int, strokeColor: Int, strokePx: Int, radiusPx: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(fill)
        d.setStroke(strokePx, strokeColor)
        d.cornerRadius = radiusPx.toFloat()
        return d
    }

    @JvmStatic
    fun makeCircleIcon(ctx: Context, resId: Int, tintColor: Int, ui: SettingsUi): ImageView {
        return makeCircleIcon(ctx, ui, resId, tintColor, 28, 5)
    }

    @JvmStatic
    fun makeCircleIcon(
        ctx: Context,
        ui: SettingsUi,
        resId: Int,
        tintColor: Int,
        sizeDp: Int,
        padDp: Int
    ): ImageView {
        val iv = ImageView(ctx)
        iv.setImageResource(resId)
        iv.imageTintList = ColorStateList.valueOf(tintColor)
        iv.background = pillBg(softTint(tintColor, ui.dark), ui.dp(sizeDp.toFloat()))
        val p = ui.dp(padDp.toFloat())
        iv.setPadding(p, p, p, p)
        return iv
    }

    @JvmStatic
    fun weightedRowParam(widthDp: Int, weight: Float): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(widthDp, -2, weight)
    }

    @JvmStatic
    fun divider(ctx: Context, ui: SettingsUi): View {
        val v = View(ctx)
        v.setBackgroundColor(outlineVariantColor(ui))
        val lp = LinearLayout.LayoutParams(-1, max(1, ui.dp(0.8f)))
        lp.leftMargin = ui.dp(16f)
        lp.rightMargin = ui.dp(16f)
        v.layoutParams = lp
        return v
    }

    @JvmStatic
    fun infoRow(
        ctx: Context,
        ui: SettingsUi,
        iconRes: Int,
        title: String,
        valueText: String?,
        bgMode: Int,
        onClick: Runnable?
    ): LinearLayout {
        val row = ui.row()
        row.minimumHeight = ui.dp(56f)
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = ui.segmentedShape(cardSurface(ui), bgMode)
        ui.pad(row, 16, 12, 14, 12)

        if (iconRes != 0) {
            val icon = ImageView(ctx)
            icon.setImageResource(iconRes)
            icon.imageTintList = ColorStateList.valueOf(ui.muted)
            val ilp = LinearLayout.LayoutParams(ui.dp(20f), ui.dp(20f))
            ilp.rightMargin = ui.dp(12f)
            row.addView(icon, ilp)
        }

        val tvTitle = ui.label(title, 15, ui.text, false)
        row.addView(tvTitle, LinearLayout.LayoutParams(0, -2, 1f))

        val tvValue = ui.label(valueText ?: "", 13, ui.muted, false)
        tvValue.gravity = Gravity.END
        val vlp = LinearLayout.LayoutParams(-2, -2)
        vlp.leftMargin = ui.dp(8f)
        row.addView(tvValue, vlp)

        if (onClick != null) {
            val chevron = ImageView(ctx)
            chevron.setImageResource(R.drawable.refund_ic_arrow_right_small)
            chevron.imageTintList = ColorStateList.valueOf(ui.muted)
            val clp = LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f))
            clp.leftMargin = ui.dp(6f)
            row.addView(chevron, clp)
            row.setOnClickListener { onClick.run() }
        }
        return row
    }

    @JvmStatic
    fun loadCategoryMap(ctx: Context): Map<String, CategoryStore.Category> {
        val ledger = Ledger(ctx)
        return try {
            CategoryStore.byId(ledger.readableDatabase)
        } catch (_: Exception) {
            emptyMap()
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun loadCategories(ctx: Context): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val ledger = Ledger(ctx)
        try {
            for (cat in CategoryStore.list(ledger.readableDatabase, "all")) {
                map[cat.id] = cat.name
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }
        if (map.isEmpty()) {
            for (cat in CategoryStore.list(null, "all")) {
                map[cat.id] = cat.name
            }
        }
        return map
    }

    @JvmStatic
    fun loadAccounts(ctx: Context): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val ledger = Ledger(ctx)
        try {
            map.putAll(BudgetStore.accountNames(ledger.readableDatabase))
            // Exclude recycled accounts from new/edit active pickers: re-query active only.
            map.clear()
            ledger.readableDatabase.rawQuery(
                "SELECT id,name,account_group FROM asset_accounts ORDER BY sort_order, rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    val group = c.getString(2)
                    map[c.getString(0)] =
                        if (group.isNullOrEmpty()) name else "$name · $group"
                }
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }
        return map
    }

    @JvmStatic
    fun showHelpDialog(activity: Activity) {
        MaterialAlertDialogBuilder(activity)
            .setTitle("预算与目标说明")
            .setMessage(
                "1. 方向与计算\n" +
                    "• 支出预算：统计选定周期与范围内的支出（关联退款会按原账单范围冲减支出）。\n" +
                    "• 收入目标：统计选定周期与范围内的收入。\n" +
                    "• 结余目标：结余 = 收入 - 支出，目标金额允许设为负数。\n" +
                    "• 汇率口径：预算统计与可用额度仅计入人民币账单。\n\n" +
                    "2. 周期与进位\n" +
                    "• 支持每月、每年、每周及自定义起止日期；进度条上的竖线标记表示当前时间进度。\n" +
                    "• 开启「自动结转」后，复制到下个周期时会自动带入本期剩余/超支结转额度。\n\n" +
                    "3. 额度转移与首页展示\n" +
                    "• 仅可在同一周期、同方向且分类或账户范围不重叠的预算间转移，且仅对本期生效。\n" +
                    "• 可在设置中开关「在应用首页显示」或「隐藏」，隐藏项可通过列表右上角开关查看。"
            )
            .setPositiveButton("知道了", null)
            .show()
    }
}
