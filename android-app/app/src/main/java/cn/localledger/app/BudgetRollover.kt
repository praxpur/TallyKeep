package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.util.UUID

/**
 * Automatic monthly budget rollover settings, idempotent rollover execution,
 * and backup JSON import/export.
 */
object BudgetRollover {
    const val PREFS_NAME = "budget_rollover_prefs"
    const val KEY_AUTO_ROLLOVER = "autoRolloverEnabled"
    const val KEY_CARRY_UNUSED = "carryUnusedBalance"
    const val KEY_LAST_ROLLED_MONTH = "lastRolledMonth"

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun isAutoRolloverEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_ROLLOVER, false)
    }

    @JvmStatic
    fun setAutoRolloverEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_ROLLOVER, enabled).apply()
    }

    @JvmStatic
    fun isCarryUnusedBalance(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_CARRY_UNUSED, false)
    }

    @JvmStatic
    fun setCarryUnusedBalance(context: Context, carry: Boolean) {
        prefs(context).edit().putBoolean(KEY_CARRY_UNUSED, carry).apply()
    }

    @JvmStatic
    fun getLastRolledMonth(context: Context): String {
        return prefs(context).getString(KEY_LAST_ROLLED_MONTH, "") ?: ""
    }

    @JvmStatic
    fun setLastRolledMonth(context: Context, month: String?) {
        val clean = if (month == null || month.trim().isEmpty()) "" else BudgetStore.month(month.trim())
        prefs(context).edit().putString(KEY_LAST_ROLLED_MONTH, clean).apply()
    }

    /**
     * Idempotently copies previous month's non-transfer monthly budgets into [targetMonth]
     * when auto-rollover is enabled. Returns the number of newly created budgets.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun applyIfNeeded(context: Context?, db: SQLiteDatabase?, targetMonth: String): Int {
        return applyIfNeeded(context, db, targetMonth, YearMonth.now().toString())
    }

    @JvmStatic
    @Throws(Exception::class)
    fun applyIfNeeded(
        context: Context?,
        db: SQLiteDatabase?,
        targetMonth: String,
        currentMonth: String?
    ): Int {
        if (context == null || db == null) return 0
        val cleanTarget = BudgetStore.month(targetMonth)
        val cleanCurrent = if (currentMonth == null || currentMonth.trim().isEmpty()) {
            YearMonth.now().toString()
        } else {
            BudgetStore.month(currentMonth)
        }
        if (cleanTarget != cleanCurrent) return 0
        if (!isAutoRolloverEnabled(context)) return 0

        val lastRolled = getLastRolledMonth(context)
        if (cleanTarget == lastRolled) return 0

        val carryUnused = isCarryUnusedBalance(context)
        BudgetStore.ensure(db)

        var sourceMonth = YearMonth.parse(cleanTarget).minusMonths(1).toString()
        var prevBudgets = filterActiveMonthly(BudgetStore.list(db, sourceMonth), sourceMonth)
        if (prevBudgets.isEmpty()) {
            val fallbackMonth = findLatestPriorMonthlyBudgetMonth(db, cleanTarget)
            if (fallbackMonth != null) {
                sourceMonth = fallbackMonth
                prevBudgets = filterActiveMonthly(BudgetStore.list(db, sourceMonth), sourceMonth)
            }
        }

        val existingTarget = BudgetStore.list(db, cleanTarget)
        val existingKeys = HashSet<String>()
        for (b in existingTarget) {
            if (BudgetStore.PERIOD_MONTH == b.periodType && cleanTarget == b.month) {
                existingKeys.add(dedupKey(b))
            }
        }

        var created = 0
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            for (b in prevBudgets) {
                if (existingKeys.contains(dedupKey(b))) continue

                val spec = b.toSpec()
                spec.month = cleanTarget
                spec.startDate = ""
                spec.endDate = ""
                if (carryUnused || b.carryOver) {
                    val unused = b.remaining().max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
                    spec.carriedAmount = unused.toPlainString()
                } else {
                    spec.carriedAmount = "0.00"
                }

                val cv = BudgetStore.definitionValues(UUID.randomUUID().toString(), spec, 0)
                db.insertOrThrow("budget_definitions", null, cv)
                existingKeys.add(dedupKey(b))
                created++
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }

        setLastRolledMonth(context, cleanTarget)
        return created
    }

    private fun filterActiveMonthly(all: List<BudgetStore.Budget>, month: String): List<BudgetStore.Budget> {
        val out = ArrayList<BudgetStore.Budget>()
        for (b in all) {
            if (BudgetStore.PERIOD_MONTH == b.periodType && month == b.month && !b.hidden) {
                out.add(b)
            }
        }
        return out
    }

    private fun findLatestPriorMonthlyBudgetMonth(db: SQLiteDatabase, targetMonth: String): String? {
        try {
            db.rawQuery(
                "SELECT DISTINCT month FROM budget_definitions WHERE period_type=? AND hidden=0 AND month<? ORDER BY month DESC LIMIT 1",
                arrayOf(BudgetStore.PERIOD_MONTH, targetMonth)
            ).use { c ->
                if (c.moveToFirst()) {
                    val candidate = c.getString(0)
                    if (candidate != null && candidate.trim().isNotEmpty()) {
                        return BudgetStore.month(candidate)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun dedupKey(b: BudgetStore.Budget): String {
        return "${b.name}|${b.kind}|${b.category}|${b.account}"
    }

    @JvmStatic
    fun showSettings(a: Activity?, onChanged: Runnable?) {
        if (a == null || a.isFinishing) return
        val ui = SettingsUi.create(a)
        val root = ui.col()
        ui.pad(root, 20, 8, 20, 8)

        val autoEnabled = isAutoRolloverEnabled(a)
        val carryEnabled = isCarryUnusedBalance(a)
        val lastRolled = getLastRolledMonth(a)

        @Suppress("UseSwitchCompatOrMaterialCode")
        val autoSwitch = Switch(a)
        autoSwitch.isChecked = autoEnabled

        @Suppress("UseSwitchCompatOrMaterialCode")
        val carrySwitch = Switch(a)
        carrySwitch.isChecked = carryEnabled
        carrySwitch.isEnabled = autoEnabled

        autoSwitch.setOnCheckedChangeListener { _, checked -> carrySwitch.isEnabled = checked }

        root.addView(switchRow(ui, "开启每月自动结转", "进入新月份时自动复制上月月度预算", autoSwitch))
        ui.gap(root, 10)
        root.addView(switchRow(ui, "结转上月剩余额度", "将上月未使用的正数余额计入本月结转金额", carrySwitch))
        ui.gap(root, 12)

        val status = ui.label(
            "最近自动结转月份：" + if (lastRolled.isEmpty()) "尚未执行" else lastRolled,
            12,
            ui.muted,
            false
        )
        ui.pad(status, 4, 2, 4, 2)
        root.addView(status)

        MaterialAlertDialogBuilder(a)
            .setTitle("预算自动结转")
            .setView(root)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                setAutoRolloverEnabled(a, autoSwitch.isChecked)
                setCarryUnusedBalance(a, carrySwitch.isChecked)
                Toast.makeText(a, "预算结转设置已保存", Toast.LENGTH_SHORT).show()
                onChanged?.run()
            }
            .show()
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun switchRow(ui: SettingsUi, title: String, subtitle: String, toggle: Switch): LinearLayout {
        val card = ui.row()
        ui.pad(card, 14, 12, 14, 12)
        card.background = ui.shape(ui.surface, 14f)

        val textCol = ui.col()
        textCol.addView(ui.label(title, 15, ui.text, true))
        val sub = ui.label(subtitle, 12, ui.muted, false)
        ui.pad(sub, 0, 2, 0, 0)
        textCol.addView(sub)

        card.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(toggle)
        card.setOnClickListener {
            if (toggle.isEnabled) toggle.toggle()
        }
        return card
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(context: Context): JSONObject {
        val obj = JSONObject()
        obj.put(KEY_AUTO_ROLLOVER, isAutoRolloverEnabled(context))
        obj.put(KEY_CARRY_UNUSED, isCarryUnusedBalance(context))
        obj.put(KEY_LAST_ROLLED_MONTH, getLastRolledMonth(context))
        return obj
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(context: Context?, root: JSONObject?) {
        if (context == null || root == null) return
        val autoEnabled = root.optBoolean(KEY_AUTO_ROLLOVER, false)
        val carryUnused = root.optBoolean(KEY_CARRY_UNUSED, false)
        val lastRolled = root.optString(KEY_LAST_ROLLED_MONTH, "").trim()
        if (lastRolled.isNotEmpty()) {
            BudgetStore.month(lastRolled)
        }
        prefs(context).edit()
            .putBoolean(KEY_AUTO_ROLLOVER, autoEnabled)
            .putBoolean(KEY_CARRY_UNUSED, carryUnused)
            .putString(KEY_LAST_ROLLED_MONTH, lastRolled)
            .apply()
    }
}
