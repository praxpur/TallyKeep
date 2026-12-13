package cn.localledger.app

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

/** Adapts explicitly posted records to the statement engine without replaying the opening history. */
internal object CreditLedgerView {
    class State {
        @JvmField val pending: MutableList<String> = ArrayList()
        @JvmField val closingChanges: MutableList<CreditClosings.Change> = ArrayList()
        @JvmField var result: CreditStatementEngine.Result? = null
        @JvmField var actualBalance: BigDecimal? = null
        @JvmField var policy: JSONObject? = null
    }

    private fun linked(bill: JSONObject, id: String): Boolean =
        id == bill.optString("accountId") ||
            id == bill.optString("fromAccountId") ||
            id == bill.optString("toAccountId")

    private fun fingerprint(bill: JSONObject): String {
        val key = StringBuilder()
        val fields = arrayOf(
            "billId", "transactionType", "transactionTime", "accountId", "fromAccountId",
            "toAccountId", "accountPostingVersion", "refundOf", "currency", "transferKind",
            "creditInstallmentId", "creditInstallmentPeriod", "creditInstallmentRole",
            "creditInstallmentKind", "creditTargetBucket"
        )
        for (field in fields) {
            key.append(field).append('=').append(bill.optString(field)).append('|')
        }
        val amount = BigDecimal(bill.optString("amount"))
        require(amount.abs() <= BigDecimal("9999999999999.99")) { "金额超出信用计算范围" }
        return key.append(amount.stripTrailingZeros().toPlainString()).toString()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun load(db: SQLiteDatabase, account: String): State {
        val own = !db.inTransaction()
        if (own) db.beginTransaction()
        try {
            val state = State()
            CreditOpening.ensure(db)
            val policy = CreditPolicy.read(db, account)
                ?: throw IllegalStateException("请先确认信用期初及账期规则")
            state.policy = policy

            val opening = db.rawQuery("SELECT * FROM credit_opening_anchors WHERE account_id=?", arrayOf(account)).use { c ->
                if (!c.moveToFirst()) throw IllegalStateException("信用期初缺失")
                JSONObject().apply {
                    for (i in 0 until c.columnCount) put(c.getColumnName(i), c.getString(i))
                }
            }

            val anchor = opening.getLong("anchor_at")
            val now = System.currentTimeMillis()
            if (anchor != policy.getLong("anchor_at")) throw IllegalStateException("期初与账期规则不一致")

            val actualBalance = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(account)).use { c ->
                if (!c.moveToFirst()) throw IllegalStateException("账户不存在")
                BigDecimal(c.getString(0))
            }
            state.actualBalance = actualBalance

            val live = LinkedHashMap<String, JSONObject>()
            db.rawQuery("SELECT id,raw FROM bills ORDER BY transaction_time,id", null).use { c ->
                while (c.moveToNext()) {
                    live[c.getString(0)] = JSONObject(c.getString(1))
                }
            }

            val baseline = HashMap<String, JSONObject>()
            val snapshot = JSONArray(opening.getString("bills_snapshot"))
            for (i in 0 until snapshot.length()) {
                val item = snapshot.getJSONObject(i)
                val before = JSONObject(item.getString("raw"))
                val id = item.getString("bill_id")
                baseline[id] = item
                val current = live[id]
                val wasLive = item.getString("state") == "live"
                if (wasLive && (current == null || fingerprint(before) != fingerprint(current))) {
                    state.pending.add("期初包含的账单已修改、移出账户或回收：$id")
                }
                if (!wasLive && current != null) {
                    state.pending.add("期初已回收的账单被恢复：$id")
                }
            }

            val events = ArrayList<CreditStatementEngine.Event>()
            for ((id, bill) in live) {
                if (baseline.containsKey(id) || !linked(bill, account)) continue
                val at = bill.optLong("transactionTime", 0)
                if (at <= anchor || at > now) {
                    state.pending.add("补录历史或未来日期账单需要核对：$id")
                    continue
                }
                val repayment = bill.optInt("accountPostingVersion", -1) == 3 &&
                    bill.optString("transferKind") == "credit_repayment" &&
                    account == bill.optString("toAccountId")
                if ((!repayment && (bill.optInt("accountPostingVersion", -1) != 1 || account != bill.optString("accountId"))) ||
                    !BudgetStore.isCny(bill)
                ) {
                    state.pending.add("账户分录版本或币种不能用于账期计算：$id")
                    continue
                }

                val direction = bill.optString("transactionType")
                val parentId = bill.optString("refundOf", "")
                val kind: CreditStatementEngine.Kind
                var reference = ""
                if (bill.optString("creditInstallmentId", "").isNotEmpty()) {
                    CreditInstallmentStore.validateManagedBill(db, bill)
                }
                if (bill.optString("creditInstallmentKind") == "statement" &&
                    bill.optString("creditInstallmentRole") == "adjustment"
                ) {
                    kind = CreditStatementEngine.Kind.STATEMENT_REFINANCE
                    reference = bill.optString("creditTargetBucket")
                } else if (repayment) {
                    kind = CreditStatementEngine.Kind.CREDIT
                } else if (parentId.isEmpty()) {
                    kind = when (direction) {
                        "expenses" -> CreditStatementEngine.Kind.CHARGE
                        "income" -> CreditStatementEngine.Kind.CREDIT
                        else -> {
                            state.pending.add("未知信用交易方向：$id")
                            continue
                        }
                    }
                } else {
                    val parent = live[parentId]
                    if (parent == null) {
                        state.pending.add("退款原账单缺失：$id")
                        continue
                    }
                    val sameAccount = account == parent.optString("accountId")
                    if (direction == "income") {
                        if (sameAccount && parent.optString("transactionType") == "expenses") {
                            if (baseline.containsKey(parentId) || parent.optLong("transactionTime") <= anchor) {
                                state.pending.add("期初前消费退款需明确原账期归属：$id")
                                continue
                            }
                            kind = CreditStatementEngine.Kind.EXPENSE_REFUND
                            reference = parentId
                        } else {
                            kind = CreditStatementEngine.Kind.CREDIT
                        }
                    } else if (direction == "expenses") {
                        if (!sameAccount || baseline.containsKey(parentId) || parent.optLong("transactionTime") <= anchor) {
                            state.pending.add("历史或跨账户收入退款需核对还款分配：$id")
                            continue
                        }
                        kind = CreditStatementEngine.Kind.INCOME_REFUND
                        reference = parentId
                    } else {
                        state.pending.add("退款方向无效：$id")
                        continue
                    }
                }
                events.add(
                    CreditStatementEngine.Event(
                        id,
                        Instant.ofEpochMilli(at),
                        kind,
                        BigDecimal(bill.getString("amount")),
                        reference
                    )
                )
            }

            if (state.pending.isEmpty()) {
                val rules = CreditStatementEngine.Policy(
                    policy.getInt("billing_day"),
                    policy.getInt("same_day") == 1,
                    policy.getString("repay_mode"),
                    policy.getInt("repay_value"),
                    ZoneId.of(policy.getString("zone"))
                )
                val start = CreditStatementEngine.Opening(
                    Instant.ofEpochMilli(anchor),
                    BigDecimal(opening.getString("billed_unpaid")),
                    BigDecimal(opening.getString("unbilled")),
                    BigDecimal(opening.getString("overpayment"))
                )
                try {
                    val result = CreditStatementEngine.evaluate(start, rules, events, Instant.ofEpochMilli(now))
                    state.result = result
                    if (result.expectedBalance.compareTo(actualBalance) != 0) {
                        state.pending.add(
                            "账期分录余额与账户余额不一致：账期 ¥${result.expectedBalance.toPlainString()}，账户 ¥${actualBalance.toPlainString()}。请核对余额调整或缺失账单。"
                        )
                    } else {
                        val records = JSONArray()
                        for (event in events) {
                            if (event.kind == CreditStatementEngine.Kind.CHARGE ||
                                event.kind == CreditStatementEngine.Kind.EXPENSE_REFUND
                            ) {
                                records.put(
                                    JSONObject()
                                        .put("id", event.id)
                                        .put("at", event.at.toEpochMilli())
                                        .put("kind", event.kind.name)
                                        .put("amount", event.amount.toPlainString())
                                        .put("reference", event.reference)
                                )
                            }
                        }
                        state.closingChanges.addAll(CreditClosings.inspect(db, account, policy, result, records))
                        for (change in state.closingChanges) {
                            state.pending.add(
                                "${change.statementDate} 账内出账快照发生变化，需要复核更正：¥${change.oldIssued} → ¥${change.newIssued}"
                            )
                        }
                    }
                } catch (error: IllegalArgumentException) {
                    state.pending.add(error.message ?: "信用记录无法完整分配")
                }
            }

            if (own) db.setTransactionSuccessful()
            return state
        } finally {
            if (own) db.endTransaction()
        }
    }
}
