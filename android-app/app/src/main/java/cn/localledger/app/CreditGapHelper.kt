package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.ContentValues
import android.content.DialogInterface
import android.database.sqlite.SQLiteDatabase
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max

/** Phase 4D helpers for credit installment adjustments, effective-dated policy versions, and transfer-out checks. */
object CreditGapHelper {
    private val MAX_MONEY = BigDecimal("9999999999999.99")
    private const val POLICY_VERSIONS_SQL =
        "CREATE TABLE IF NOT EXISTS credit_cycle_policy_versions(" +
            "account_id TEXT NOT NULL," +
            "policy_version INTEGER NOT NULL," +
            "effective_at INTEGER NOT NULL," +
            "created_at INTEGER NOT NULL," +
            "anchor_at INTEGER NOT NULL," +
            "billing_day INTEGER NOT NULL," +
            "same_day INTEGER NOT NULL," +
            "repay_mode TEXT NOT NULL," +
            "repay_value INTEGER NOT NULL," +
            "zone TEXT NOT NULL," +
            "allocation TEXT NOT NULL," +
            "reason TEXT NOT NULL DEFAULT ''," +
            "PRIMARY KEY(account_id,policy_version))"

    private fun alive(a: Activity?): Boolean {
        return a != null && !a.isFinishing && !a.isDestroyed
    }

    private fun splitCents(total: BigDecimal, count: Int): List<BigDecimal> {
        val parts = ArrayList<BigDecimal>(count)
        if (count <= 0) return parts
        val cents = total.setScale(2, RoundingMode.HALF_UP).movePointRight(2).toBigIntegerExact()
        val qr = cents.divideAndRemainder(BigInteger.valueOf(count.toLong()))
        val rem = qr[1].toInt()
        for (i in 0 until count) {
            val share = qr[0].add(if (i < rem) BigInteger.ONE else BigInteger.ZERO)
            parts.add(BigDecimal(share, 2))
        }
        return parts
    }

    /**
     * Recalculates unposted future installment principal/fee rows in credit_installment_periods
     * (or marks them cancelled if fully refunded) in a single database transaction.
     */
    @JvmStatic
    fun recalculateFutureInstallmentsAfterRefund(
        db: SQLiteDatabase?,
        groupId: String?,
        refundPrincipal: BigDecimal?,
        refundTime: Long
    ) {
        if (db == null) throw IllegalArgumentException("数据库实例不能为空")
        if (groupId == null || groupId.trim().isEmpty()) {
            throw IllegalArgumentException("分期计划标识无效")
        }
        if (refundPrincipal == null || refundPrincipal.signum() <= 0 || refundPrincipal.scale() > 2) {
            throw IllegalArgumentException("退款本金须大于零且最多两位小数")
        }

        CreditInstallmentStore.ensure(db)
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            val revision: Long
            db.rawQuery("SELECT revision FROM credit_installment_plans WHERE id=?", arrayOf(groupId)).use { planCursor ->
                if (!planCursor.moveToFirst()) {
                    throw IllegalStateException("分期计划不存在")
                }
                revision = planCursor.getLong(0)
            }

            val indexes = ArrayList<Int>()
            var totalPendingPrincipal = BigDecimal.ZERO
            var totalPendingFee = BigDecimal.ZERO
            db.rawQuery(
                "SELECT period_index, principal, fee FROM credit_installment_periods " +
                    "WHERE plan_id=? AND status='pending' AND due_at>=? ORDER BY period_index ASC",
                arrayOf(groupId, refundTime.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    indexes.add(c.getInt(0))
                    totalPendingPrincipal = totalPendingPrincipal.add(MoneyValues.parse(c.getString(1), false))
                    totalPendingFee = totalPendingFee.add(MoneyValues.parse(c.getString(2), false))
                }
            }

            if (indexes.isEmpty()) {
                if (ownTx) db.setTransactionSuccessful()
                return
            }

            if (refundPrincipal >= totalPendingPrincipal) {
                for (idx in indexes) {
                    val cv = ContentValues()
                    cv.put("principal", "0.00")
                    cv.put("fee", "0.00")
                    cv.put("status", "cancelled")
                    db.update(
                        "credit_installment_periods",
                        cv,
                        "plan_id=? AND period_index=? AND status='pending'",
                        arrayOf(groupId, idx.toString())
                    )
                }
            } else {
                val remainingPrincipal = totalPendingPrincipal.subtract(refundPrincipal).setScale(2, RoundingMode.HALF_UP)
                val remainingFee = if (totalPendingPrincipal.signum() > 0 && totalPendingFee.signum() > 0) {
                    totalPendingFee.multiply(remainingPrincipal).divide(totalPendingPrincipal, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal("0.00")
                }
                val principalShares = splitCents(remainingPrincipal, indexes.size)
                val feeShares = splitCents(remainingFee, indexes.size)
                for (i in indexes.indices) {
                    val cv = ContentValues()
                    cv.put("principal", principalShares[i].toPlainString())
                    cv.put("fee", feeShares[i].toPlainString())
                    db.update(
                        "credit_installment_periods",
                        cv,
                        "plan_id=? AND period_index=? AND status='pending'",
                        arrayOf(groupId, indexes[i].toString())
                    )
                }
            }

            val hasPending: Boolean
            db.rawQuery(
                "SELECT 1 FROM credit_installment_periods WHERE plan_id=? AND status='pending' LIMIT 1",
                arrayOf(groupId)
            ).use { pending ->
                hasPending = pending.moveToFirst()
            }

            val planUpdate = ContentValues()
            planUpdate.put("revision", revision + 1)
            planUpdate.put("last_error", "")
            if (!hasPending) {
                planUpdate.put("ended", 1)
                planUpdate.put("automatic", 0)
            }
            db.update(
                "credit_installment_plans",
                planUpdate,
                "id=? AND revision=?",
                arrayOf(groupId, revision.toString())
            )

            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /** Shows a dialog to edit a future installment plan's note, remaining fee, and auto-execute flag. */
    @JvmStatic
    fun showEditInstallmentPlanDialog(a: Activity?, groupId: String?, onSaved: Runnable?) {
        if (!alive(a) || groupId == null || groupId.trim().isEmpty()) return
        val activity = a!!

        val planName: String
        val currentRemarks: String
        val currentAutomatic: Boolean
        val ended: Boolean
        val pendingFeeTotal: BigDecimal
        val pendingCount: Int
        val ledger = Ledger(activity)
        try {
            val db = ledger.readableDatabase
            CreditInstallmentStore.ensure(db)
            db.rawQuery(
                "SELECT definition, automatic, ended FROM credit_installment_plans WHERE id=?",
                arrayOf(groupId)
            ).use { c ->
                if (!c.moveToFirst()) {
                    Toast.makeText(activity, "分期计划不存在", Toast.LENGTH_LONG).show()
                    return
                }
                val def = JSONObject(c.getString(0))
                planName = def.optString("name", "分期计划")
                currentRemarks = def.optString("remarks", "")
                currentAutomatic = c.getInt(1) == 1
                ended = c.getInt(2) == 1
            }
            var feeSum = BigDecimal.ZERO
            var count = 0
            db.rawQuery(
                "SELECT fee FROM credit_installment_periods WHERE plan_id=? AND status='pending'",
                arrayOf(groupId)
            ).use { c ->
                while (c.moveToNext()) {
                    feeSum = feeSum.add(MoneyValues.parse(c.getString(0), false))
                    count++
                }
            }
            pendingFeeTotal = feeSum.setScale(2, RoundingMode.HALF_UP)
            pendingCount = count
        } catch (e: Exception) {
            Toast.makeText(activity, "读取分期失败：${e.message}", Toast.LENGTH_LONG).show()
            return
        } finally {
            ledger.close()
        }

        val ui = SettingsUi.create(activity)
        if (ended || pendingCount == 0) {
            val notice = MaterialAlertDialogBuilder(activity)
                .setTitle(planName)
                .setMessage("该分期计划已结束或无待执行期次，无法修改后续计划。")
                .setPositiveButton("知道了", null)
                .create()
            notice.setOnShowListener { tintDialogButtons(notice, ui) }
            notice.show()
            return
        }

        val form = ui.col()
        ui.pad(form, 20, 8, 20, 4)

        form.addView(ui.label("计划名称", 13, ui.muted, false))
        val nameInput = EditText(activity)
        nameInput.isSingleLine = true
        nameInput.setText(planName)
        nameInput.hint = "1–120 字"
        BudgetUiKit.styleEditText(nameInput, ui)
        form.addView(nameInput)

        ui.gap(form, 10)
        form.addView(ui.label("备注说明", 13, ui.muted, false))
        val noteInput = EditText(activity)
        noteInput.setText(currentRemarks)
        noteInput.hint = "最多 500 字"
        noteInput.maxLines = 3
        BudgetUiKit.styleEditText(noteInput, ui)
        form.addView(noteInput)

        ui.gap(form, 10)
        form.addView(ui.label("剩余 $pendingCount 期总手续费（将均摊至待执行期次）", 13, ui.muted, false))
        val feeInput = EditText(activity)
        feeInput.isSingleLine = true
        feeInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        feeInput.setText(pendingFeeTotal.toPlainString())
        BudgetUiKit.styleEditText(feeInput, ui)
        form.addView(feeInput)

        ui.gap(form, 10)
        val autoCheck = CheckBox(activity)
        autoCheck.text = "到期自动执行入账"
        autoCheck.setTextColor(ui.text)
        autoCheck.buttonTintList = BudgetUiKit.checkTintList(ui)
        autoCheck.isChecked = currentAutomatic
        form.addView(autoCheck)

        val scroll = ScrollView(activity)
        scroll.addView(form)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("编辑分期计划 · $planName")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()

        dialog.setOnShowListener {
            tintDialogButtons(dialog, ui)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val newName = nameInput.text.toString().trim()
                    if (newName.isEmpty() || newName.length > 120) {
                        throw IllegalArgumentException("计划名称须为 1–120 字")
                    }
                    val note = noteInput.text.toString().trim()
                    if (note.length > 500) {
                        throw IllegalArgumentException("备注不能超过 500 字")
                    }
                    val newFeeTotal = MoneyValues.parse(feeInput.text.toString().trim(), false)
                    if (newFeeTotal > MAX_MONEY) {
                        throw IllegalArgumentException("手续费金额超出支持范围")
                    }
                    val auto = autoCheck.isChecked

                    val saveLedger = Ledger(activity)
                    try {
                        val db = saveLedger.writableDatabase
                        CreditInstallmentStore.ensure(db)
                        db.beginTransaction()
                        try {
                            db.rawQuery(
                                "SELECT 1 FROM credit_installment_archives WHERE plan_id=? AND restored_at=0 LIMIT 1",
                                arrayOf(groupId)
                            ).use { arch ->
                                if (arch.moveToFirst()) {
                                    throw IllegalStateException("已归档分期计划不能修改")
                                }
                            }
                            val def: JSONObject
                            val revision: Long
                            val isEnded: Int
                            db.rawQuery(
                                "SELECT definition, revision, ended FROM credit_installment_plans WHERE id=?",
                                arrayOf(groupId)
                            ).use { c ->
                                if (!c.moveToFirst()) throw IllegalStateException("分期计划不存在")
                                def = JSONObject(c.getString(0))
                                revision = c.getLong(1)
                                isEnded = c.getInt(2)
                            }
                            if (isEnded == 1) throw IllegalStateException("分期计划已结束")

                            val pendingIndexes = ArrayList<Int>()
                            db.rawQuery(
                                "SELECT period_index FROM credit_installment_periods " +
                                    "WHERE plan_id=? AND status='pending' ORDER BY period_index ASC",
                                arrayOf(groupId)
                            ).use { c ->
                                while (c.moveToNext()) pendingIndexes.add(c.getInt(0))
                            }
                            if (pendingIndexes.isEmpty()) {
                                throw IllegalStateException("没有可调整的待执行期次")
                            }

                            val feeShares = splitCents(newFeeTotal, pendingIndexes.size)
                            for (i in pendingIndexes.indices) {
                                val pv = ContentValues()
                                pv.put("fee", feeShares[i].toPlainString())
                                db.update(
                                    "credit_installment_periods",
                                    pv,
                                    "plan_id=? AND period_index=? AND status='pending'",
                                    arrayOf(groupId, pendingIndexes[i].toString())
                                )
                            }

                            var totalPlanFee = BigDecimal.ZERO
                            db.rawQuery("SELECT fee FROM credit_installment_periods WHERE plan_id=?", arrayOf(groupId)).use { fc ->
                                while (fc.moveToNext()) {
                                    totalPlanFee = totalPlanFee.add(MoneyValues.parse(fc.getString(0), false))
                                }
                            }
                            totalPlanFee = totalPlanFee.setScale(2, RoundingMode.HALF_UP)
                            if (totalPlanFee > MAX_MONEY) {
                                throw IllegalArgumentException("手续费金额超出支持范围")
                            }

                            def.put("name", newName)
                            def.put("remarks", note)
                            def.put("fee", totalPlanFee.toPlainString())

                            val planTotal = MoneyValues.parse(def.getString("total"), false)
                            val baseSchedule = CreditInstallmentMath.preview(
                                planTotal,
                                totalPlanFee,
                                def.getInt("count"),
                                def.getInt("already"),
                                def.getLong("firstTime"),
                                def.getString("zone"),
                                def.getString("feeMode"),
                                def.getString("remainder")
                            )
                            val overrides = HashMap<Int, CreditInstallmentMath.Amounts>()
                            for (periodItem in CreditInstallmentStore.periods(db, groupId)) {
                                overrides[periodItem.index] = CreditInstallmentMath.Amounts(periodItem.principal, periodItem.fee)
                            }
                            CreditInstallmentMath.override(baseSchedule, overrides, planTotal, totalPlanFee)

                            val planCv = ContentValues()
                            planCv.put("definition", def.toString())
                            planCv.put("automatic", if (auto) 1 else 0)
                            planCv.put("revision", revision + 1)
                            planCv.put("last_error", "")
                            if (db.update(
                                    "credit_installment_plans",
                                    planCv,
                                    "id=? AND revision=?",
                                    arrayOf(groupId, revision.toString())
                                ) != 1
                            ) {
                                throw IllegalStateException("分期计划已变化，请重试")
                            }
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        saveLedger.close()
                    }

                    CreditInstallmentStore.afterCommit(activity)
                    dialog.dismiss()
                    Toast.makeText(activity, "分期计划已更新", Toast.LENGTH_SHORT).show()
                    onSaved?.run()
                } catch (e: Exception) {
                    Toast.makeText(activity, e.message ?: "保存失败", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    /**
     * Shows a dialog to create a new effective-dated CreditPolicy version without mutating
     * historical closed statements.
     */
    @JvmStatic
    fun showEditPolicyVersionDialog(a: Activity?, accountId: String?, onSaved: Runnable?) {
        if (!alive(a) || accountId == null || accountId.trim().isEmpty()) return
        val activity = a!!

        val anchorAt: Long
        val existingPolicy: JSONObject
        val minEffectiveDate: LocalDate
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            CreditOpening.ensure(db)
            CreditPolicy.ensure(db)
            CreditClosings.ensure(db)
            db.execSQL(POLICY_VERSIONS_SQL)

            val profile = AccountProfiles.read(db, accountId)
            if ("credit" != profile.optString("account_type") || "CNY" != profile.optString("currency")) {
                throw IllegalArgumentException("仅支持明确为人民币的信用账户")
            }
            db.rawQuery("SELECT anchor_at FROM credit_opening_anchors WHERE account_id=?", arrayOf(accountId)).use { c ->
                if (!c.moveToFirst()) throw IllegalStateException("请先确认信用期初构成")
                anchorAt = c.getLong(0)
            }
            existingPolicy = CreditPolicy.read(db, accountId) ?: throw IllegalStateException("请先确认初始信用账期规则")

            val zoneId = existingPolicy.optString("zone", ZoneId.systemDefault().id)
            val anchorDate = Instant.ofEpochMilli(anchorAt).atZone(ZoneId.of(zoneId)).toLocalDate()
            var latestClosed: LocalDate? = null
            db.rawQuery("SELECT MAX(statement_date) FROM credit_statement_versions WHERE account_id=?", arrayOf(accountId)).use { c ->
                if (c.moveToFirst() && !c.isNull(0) && c.getString(0).isNotEmpty()) {
                    latestClosed = LocalDate.parse(c.getString(0))
                }
            }
            val closedDate = latestClosed
            minEffectiveDate = if (closedDate != null && !closedDate.isBefore(anchorDate)) {
                closedDate.plusDays(1)
            } else {
                anchorDate.plusDays(1)
            }
        } catch (e: Exception) {
            Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
            return
        } finally {
            ledger.close()
        }

        val ui = SettingsUi.create(activity)
        val form = ui.col()
        ui.pad(form, 20, 8, 20, 4)

        val initialZone = existingPolicy.optString("zone", ZoneId.systemDefault().id)
        val today = LocalDate.now(ZoneId.of(initialZone))
        val effectiveDate = arrayOf(if (today.isBefore(minEffectiveDate)) minEffectiveDate else today)

        form.addView(ui.label("新版本生效日期（不改写历史已出账单）", 13, ui.muted, false))
        ui.gap(form, 4)
        val dateButton = MaterialButton(activity)
        dateButton.text = effectiveDate[0].toString()
        BudgetUiKit.styleOutlinedButton(dateButton, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui))
        dateButton.cornerRadius = ui.dp(20f)
        dateButton.setOnClickListener {
            DatePickerDialog(
                activity,
                { _, y, m, d ->
                    effectiveDate[0] = LocalDate.of(y, m + 1, d)
                    dateButton.text = effectiveDate[0].toString()
                },
                effectiveDate[0].year,
                effectiveDate[0].monthValue - 1,
                effectiveDate[0].dayOfMonth
            ).show()
        }
        form.addView(dateButton)

        ui.gap(form, 6)
        form.addView(ui.label("账单日 1–31", 13, ui.muted, false))
        val billingInput = EditText(activity)
        billingInput.isSingleLine = true
        billingInput.inputType = InputType.TYPE_CLASS_NUMBER
        billingInput.setText(existingPolicy.optInt("billing_day", 1).toString())
        BudgetUiKit.styleEditText(billingInput, ui)
        form.addView(billingInput)

        val sameDayCheck = CheckBox(activity)
        sameDayCheck.text = "账单日当天消费计入本期"
        sameDayCheck.setTextColor(ui.text)
        sameDayCheck.buttonTintList = BudgetUiKit.checkTintList(ui)
        sameDayCheck.isChecked = existingPolicy.optInt("same_day", 0) == 1
        form.addView(sameDayCheck)

        val modeSpinner = Spinner(activity)
        modeSpinner.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, arrayOf("固定还款日", "账单日后若干天"))
        modeSpinner.setSelection(if ("offset" == existingPolicy.optString("repay_mode")) 1 else 0)
        form.addView(modeSpinner)

        ui.gap(form, 6)
        form.addView(ui.label("还款日 1–31 ／ 间隔 1–60 天", 13, ui.muted, false))
        val repayInput = EditText(activity)
        repayInput.isSingleLine = true
        repayInput.inputType = InputType.TYPE_CLASS_NUMBER
        repayInput.setText(existingPolicy.optInt("repay_value", 20).toString())
        BudgetUiKit.styleEditText(repayInput, ui)
        form.addView(repayInput)

        ui.gap(form, 6)
        form.addView(ui.label("账期时区", 13, ui.muted, false))
        val zoneInput = EditText(activity)
        zoneInput.isSingleLine = true
        zoneInput.setText(initialZone)
        BudgetUiKit.styleEditText(zoneInput, ui)
        form.addView(zoneInput)

        ui.gap(form, 6)
        form.addView(ui.label("变更原因", 13, ui.muted, false))
        val reasonInput = EditText(activity)
        reasonInput.isSingleLine = true
        reasonInput.setText("调整账单日/还款日规则")
        BudgetUiKit.styleEditText(reasonInput, ui)
        form.addView(reasonInput)

        val scroll = ScrollView(activity)
        scroll.addView(form)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("新增生效版本账期规则")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存新版本", null)
            .create()

        dialog.setOnShowListener {
            tintDialogButtons(dialog, ui)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val billingDay = billingInput.text.toString().trim().toInt()
                    val sameDay = sameDayCheck.isChecked
                    val repayMode = if (modeSpinner.selectedItemPosition == 1) "offset" else "fixed"
                    val repayValue = repayInput.text.toString().trim().toInt()
                    val zone = ZoneId.of(zoneInput.text.toString().trim())
                    val reason = reasonInput.text.toString().trim()
                    if (reason.isEmpty() || reason.length > 200) {
                        throw IllegalArgumentException("请填写 1–200 字的变更原因")
                    }
                    if (effectiveDate[0].isBefore(minEffectiveDate)) {
                        throw IllegalArgumentException("生效日期须晚于历史已出账单及信用期初（不早于 $minEffectiveDate）")
                    }
                    CreditCycleDates.forDate(effectiveDate[0], billingDay, sameDay, repayMode, repayValue, zone)
                    val effectiveAt = effectiveDate[0].atStartOfDay(zone).toInstant().toEpochMilli()
                    val now = System.currentTimeMillis()

                    val saveLedger = Ledger(activity)
                    try {
                        val db = saveLedger.writableDatabase
                        CreditPolicy.ensure(db)
                        CreditClosings.ensure(db)
                        db.execSQL(POLICY_VERSIONS_SQL)
                        db.beginTransaction()
                        try {
                            var existingVersions = 0
                            var maxVersion = 0
                            db.rawQuery(
                                "SELECT COUNT(*), COALESCE(MAX(policy_version), 0) FROM credit_cycle_policy_versions WHERE account_id=?",
                                arrayOf(accountId)
                            ).use { c ->
                                if (c.moveToFirst()) {
                                    existingVersions = c.getInt(0)
                                    maxVersion = c.getInt(1)
                                }
                            }
                            if (existingVersions == 0) {
                                val base = ContentValues()
                                base.put("account_id", accountId)
                                base.put("policy_version", existingPolicy.optInt("policy_version", 1))
                                base.put("effective_at", existingPolicy.getLong("anchor_at"))
                                base.put("created_at", existingPolicy.getLong("created_at"))
                                base.put("anchor_at", existingPolicy.getLong("anchor_at"))
                                base.put("billing_day", existingPolicy.getInt("billing_day"))
                                base.put("same_day", existingPolicy.getInt("same_day"))
                                base.put("repay_mode", existingPolicy.getString("repay_mode"))
                                base.put("repay_value", existingPolicy.getInt("repay_value"))
                                base.put("zone", existingPolicy.getString("zone"))
                                base.put("allocation", existingPolicy.getString("allocation"))
                                base.put("reason", "初始已确认规则")
                                db.insertOrThrow("credit_cycle_policy_versions", null, base)
                                maxVersion = max(maxVersion, existingPolicy.optInt("policy_version", 1))
                            }

                            val nextVersion = maxVersion + 1
                            val next = ContentValues()
                            next.put("account_id", accountId)
                            next.put("policy_version", nextVersion)
                            next.put("effective_at", effectiveAt)
                            next.put("created_at", now)
                            next.put("anchor_at", anchorAt)
                            next.put("billing_day", billingDay)
                            next.put("same_day", if (sameDay) 1 else 0)
                            next.put("repay_mode", repayMode)
                            next.put("repay_value", repayValue)
                            next.put("zone", zone.id)
                            next.put("allocation", "oldest_billed_then_unbilled")
                            next.put("reason", reason)
                            db.insertOrThrow("credit_cycle_policy_versions", null, next)

                            val hasClosedStatements: Boolean
                            db.rawQuery("SELECT 1 FROM credit_statement_versions WHERE account_id=? LIMIT 1", arrayOf(accountId)).use { c ->
                                hasClosedStatements = c.moveToFirst()
                            }
                            if (!hasClosedStatements) {
                                val active = ContentValues()
                                active.put("billing_day", billingDay)
                                active.put("same_day", if (sameDay) 1 else 0)
                                active.put("repay_mode", repayMode)
                                active.put("repay_value", repayValue)
                                active.put("zone", zone.id)
                                db.update("credit_cycle_policies", active, "account_id=?", arrayOf(accountId))
                            }

                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        saveLedger.close()
                    }

                    dialog.dismiss()
                    Toast.makeText(
                        activity,
                        String.format(Locale.CHINA, "已保存新账期规则版本（生效日 %s）", effectiveDate[0]),
                        Toast.LENGTH_LONG
                    ).show()
                    onSaved?.run()
                } catch (e: Exception) {
                    Toast.makeText(activity, e.message ?: "规则格式无效", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun tintDialogButtons(dialog: AlertDialog, ui: SettingsUi) {
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(ui.accent)
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(ui.accent)
    }

    /**
     * Validates cash-advance / credit transfer-out against the account's credit limit,
     * current balance, and pending installment reserve.
     */
    @JvmStatic
    fun canCreditTransferOut(db: SQLiteDatabase?, accountId: String?, amount: BigDecimal?): Boolean {
        if (db == null || accountId == null || accountId.trim().isEmpty()) return false
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2) return false
        return try {
            val profile = AccountProfiles.read(db, accountId)
            if ("credit" != profile.optString("account_type")) return false

            val currentBalance: BigDecimal
            db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(accountId)).use { c ->
                if (!c.moveToFirst()) return false
                currentBalance = MoneyValues.parse(c.getString(0), true)
            }

            val settings = AccountCreditSettings.read(db, accountId)
            val limitRaw = settings.optString("credit_limit", "").trim()
            if (limitRaw.isEmpty()) return false

            val limit = MoneyValues.parse(limitRaw, false)
            val reserved = CreditInstallmentStore.pendingReserved(db, accountId)
            val available = limit.add(currentBalance).subtract(reserved)
            available >= amount
        } catch (_: Exception) {
            false
        }
    }
}
