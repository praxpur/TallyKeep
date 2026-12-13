package cn.localledger.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale

/** Multi-dimension report aggregation engine backed by Ledger and BillAccounting. */
object ReportEngine {
    const val DIM_CATEGORY = "category"
    const val DIM_PARENT_CATEGORY = "parent_category"
    const val DIM_TAG = "tag"
    const val DIM_MEMBER = "member"
    const val DIM_MERCHANT = "merchant"
    const val DIM_ACCOUNT = "account"

    const val PERIOD_WEEK = "week"
    const val PERIOD_MONTH = "month"
    const val PERIOD_YEAR = "year"
    const val PERIOD_CUSTOM = "custom"

    const val MODE_EXPENSE = "expenses"
    const val MODE_INCOME = "income"
    const val MODE_BALANCE = "balance"

    private val PARENT_GROUPS = HashMap<String, String>()

    init {
        putGroup("饮食饮品", "meals", "snacks", "tobacco&alcohol")
        putGroup("购物消费", "shopping", "dailyNecessities", "clothing", "digital", "beauty", "makeup")
        putGroup("居住缴费", "housing", "homeFurnishing", "billsPayment", "telecommunication")
        putGroup("出行娱乐", "transportation", "travel", "entertainment", "sports")
        putGroup("生活服务", "medical", "education", "socialRelations", "pet", "childrearing", "insurance", "service", "charity", "investment")
        putGroup("职业收入", "salary", "bonus", "part-timeIncome", "business", "financialManagement", "livingExpenses", "secondHandTrading")
    }

    private fun putGroup(groupName: String, vararg codes: String) {
        for (code in codes) {
            PARENT_GROUPS[code] = groupName
        }
    }

    class BreakdownEntry(
        @JvmField val key: String,
        @JvmField val label: String,
        @JvmField val amount: BigDecimal,
        @JvmField val count: Int,
        @JvmField val percentage: Float
    )

    class DailyBalance(
        @JvmField val dayStartMillis: Long,
        @JvmField val dateLabel: String,
        @JvmField val income: BigDecimal,
        @JvmField val expense: BigDecimal,
        @JvmField val net: BigDecimal,
        @JvmField val count: Int
    )

    class ReportResult(
        @JvmField val dimension: String,
        @JvmField val periodType: String,
        @JvmField val mode: String,
        @JvmField val startMillis: Long,
        @JvmField val endMillis: Long,
        @JvmField val totalIncome: BigDecimal,
        @JvmField val totalExpense: BigDecimal,
        @JvmField val totalNet: BigDecimal,
        @JvmField val totalCount: Int,
        private val activeCount: Int,
        entries: List<BreakdownEntry>,
        dailyBalances: List<DailyBalance>
    ) {
        @JvmField
        val entries: List<BreakdownEntry> = Collections.unmodifiableList(entries)

        @JvmField
        val dailyBalances: List<DailyBalance> = Collections.unmodifiableList(dailyBalances)

        constructor(
            dimension: String,
            periodType: String,
            mode: String,
            startMillis: Long,
            endMillis: Long,
            totalIncome: BigDecimal,
            totalExpense: BigDecimal,
            totalNet: BigDecimal,
            totalCount: Int,
            entries: List<BreakdownEntry>,
            dailyBalances: List<DailyBalance>
        ) : this(
            dimension,
            periodType,
            mode,
            startMillis,
            endMillis,
            totalIncome,
            totalExpense,
            totalNet,
            totalCount,
            totalCount,
            entries,
            dailyBalances
        )

        fun topEntries(limit: Int): List<BreakdownEntry> {
            return if (limit <= 0 || limit >= entries.size) entries else entries.subList(0, limit)
        }

        fun toStatistics(): Statistics {
            val days = maxOf(1, dailyBalances.size)
            val stats = Statistics(days)
            for (i in dailyBalances.indices) {
                val day = dailyBalances[i]
                val dayVal = when (mode) {
                    MODE_INCOME -> day.income
                    MODE_BALANCE -> day.net
                    else -> day.expense
                }
                stats.daily[i] = dayVal
            }
            var sum = BigDecimal.ZERO
            for (entry in entries) {
                val existing = stats.categories[entry.label]
                stats.categories[entry.label] = existing?.add(entry.amount) ?: entry.amount
                sum = sum.add(entry.amount)
            }
            var neg = 0
            for (amount in stats.categories.values) {
                if (amount.signum() < 0) neg++
            }
            stats.total = when (mode) {
                MODE_INCOME -> totalIncome
                MODE_BALANCE -> totalNet
                else -> totalExpense
            }
            if (entries.isEmpty()) stats.total = sum
            stats.count = activeCount
            stats.negativeCount = neg
            return stats
        }
    }

    @JvmStatic
    fun periodRange(periodType: String?, anchorMillis: Long): LongArray {
        val start = Calendar.getInstance()
        start.timeInMillis = anchorMillis
        start.set(Calendar.HOUR_OF_DAY, 0)
        start.set(Calendar.MINUTE, 0)
        start.set(Calendar.SECOND, 0)
        start.set(Calendar.MILLISECOND, 0)

        val end: Calendar
        when (periodType) {
            PERIOD_WEEK -> {
                start.firstDayOfWeek = Calendar.MONDAY
                val dow = start.get(Calendar.DAY_OF_WEEK)
                val diff = if (dow == Calendar.SUNDAY) 6 else (dow - Calendar.MONDAY)
                start.add(Calendar.DAY_OF_MONTH, -diff)
                end = start.clone() as Calendar
                end.add(Calendar.DAY_OF_MONTH, 7)
            }
            PERIOD_YEAR -> {
                start.set(Calendar.MONTH, Calendar.JANUARY)
                start.set(Calendar.DAY_OF_MONTH, 1)
                end = start.clone() as Calendar
                end.add(Calendar.YEAR, 1)
            }
            else -> {
                start.set(Calendar.DAY_OF_MONTH, 1)
                end = start.clone() as Calendar
                end.add(Calendar.MONTH, 1)
            }
        }
        return longArrayOf(start.timeInMillis, end.timeInMillis)
    }

    @JvmStatic
    fun shiftAnchor(periodType: String?, anchorMillis: Long, delta: Int): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = anchorMillis
        when (periodType) {
            PERIOD_WEEK -> c.add(Calendar.WEEK_OF_YEAR, delta)
            PERIOD_YEAR -> c.add(Calendar.YEAR, delta)
            else -> c.add(Calendar.MONTH, delta)
        }
        return c.timeInMillis
    }

    @JvmStatic
    fun generate(
        context: Context?,
        dimension: String?,
        periodType: String?,
        mode: String?,
        startMillis: Long,
        endMillis: Long
    ): ReportResult {
        val bookId = if (context == null) null else BookStore.getActiveBookId(context)
        return generate(context, dimension, periodType, mode, startMillis, endMillis, bookId)
    }

    @JvmStatic
    fun generate(
        context: Context?,
        dimension: String?,
        periodType: String?,
        mode: String?,
        startMillis: Long,
        endMillis: Long,
        bookId: String?
    ): ReportResult {
        val normDim = normalizeDimension(dimension)
        val normPeriod = normalizePeriod(periodType)
        val normMode = normalizeMode(mode)

        val excludeDuplicates = context != null && ReportSettings.isExcludeDuplicates(context)
        val includeRefunds = context == null || ReportSettings.isIncludeRefunds(context)
        val countInStatsMode = if (context == null) {
            ReimbursementSettings.MODE_KEEP_EXPENSE
        } else {
            ReimbursementSettings.getCountInStatsMode(context)
        }

        if (endMillis <= startMillis || context == null) {
            return ReportResult(
                normDim, normPeriod, normMode, startMillis, endMillis,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0,
                emptyList(), emptyList()
            )
        }

        CurrencyStore.getBaseCurrency(context)
        val ledger = Ledger(context)
        try {
            val db = ledger.readableDatabase
            return generateFromDb(
                db,
                normDim,
                normPeriod,
                normMode,
                startMillis,
                endMillis,
                excludeDuplicates,
                includeRefunds,
                countInStatsMode,
                bookId
            )
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun generateFromDb(
        db: SQLiteDatabase?,
        dimension: String?,
        periodType: String?,
        mode: String?,
        startMillis: Long,
        endMillis: Long,
        excludeDuplicates: Boolean,
        includeRefunds: Boolean
    ): ReportResult {
        return generateFromDb(
            db,
            dimension,
            periodType,
            mode,
            startMillis,
            endMillis,
            excludeDuplicates,
            includeRefunds,
            ReimbursementSettings.MODE_KEEP_EXPENSE,
            null
        )
    }

    @JvmStatic
    fun generateFromDb(
        db: SQLiteDatabase?,
        dimension: String?,
        periodType: String?,
        mode: String?,
        startMillis: Long,
        endMillis: Long,
        excludeDuplicates: Boolean,
        includeRefunds: Boolean,
        countInStatsMode: String?,
        bookId: String?
    ): ReportResult {
        val normDim = normalizeDimension(dimension)
        val normPeriod = normalizePeriod(periodType)
        val normMode = normalizeMode(mode)
        val normStatsMode = if (ReimbursementSettings.MODE_OFFSET_EXPENSE == countInStatsMode) {
            ReimbursementSettings.MODE_OFFSET_EXPENSE
        } else {
            ReimbursementSettings.MODE_KEEP_EXPENSE
        }
        val cleanBookId = if (bookId == null || bookId.trim().isEmpty()) null else bookId.trim()

        if (db == null || endMillis <= startMillis) {
            return ReportResult(
                normDim, normPeriod, normMode, startMillis, endMillis,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0,
                emptyList(), emptyList()
            )
        }

        val categoryLookup = CategoryStore.byId(db)
        val accountNames = loadAccountNames(db)
        val parentNames = loadParentNames(db, categoryLookup)
        val tagNames = loadTagNames(db)
        val memberNames = loadMemberNames(db)
        CurrencyStore.getBaseCurrency(null)
        var hasCurrenciesTable = tableExists(db, "currencies")
        if (!hasCurrenciesTable && !db.isReadOnly) {
            CurrencyStore.ensure(db)
            hasCurrenciesTable = true
        }

        var totalIncome = BigDecimal.ZERO
        var totalExpense = BigDecimal.ZERO
        var totalCount = 0
        var activeCount = 0

        val groups = LinkedHashMap<String, GroupAccumulator>()
        val daysMap = initDayBuckets(startMillis, endMillis)

        db.rawQuery(
            "SELECT transaction_time, raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time ASC",
            arrayOf(startMillis.toString(), endMillis.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val txTime = c.getLong(0)
                val raw = c.getString(1)
                try {
                    val bill = JSONObject(raw)
                    if (cleanBookId != null && !BookStore.billMatchesBook(bill, cleanBookId)) continue
                    if (excludeDuplicates && bill.optBoolean("isDuplicate", false)) continue
                    if (!includeRefunds && BillAccounting.refund(bill)) continue

                    val dir = BillAccounting.direction(bill)
                    if ("income" != dir && "expenses" != dir) continue

                    var signedAmt = BillAccounting.amount(bill)
                    if (ReimbursementSettings.MODE_OFFSET_EXPENSE == normStatsMode
                        && "expenses" == dir
                        && !BillAccounting.refund(bill)
                        && "done" == bill.optString("reimburseStatus", "")
                    ) {
                        val reimbRaw = bill.optString("reimburseAmount", "").trim()
                        if (reimbRaw.isNotEmpty()) {
                            try {
                                val reimbAmt = BigDecimal(reimbRaw)
                                if (reimbAmt.signum() > 0) {
                                    signedAmt = signedAmt.subtract(reimbAmt).max(BigDecimal.ZERO)
                                }
                            } catch (_: NumberFormatException) {
                            }
                        }
                    }
                    val billCurrency = bill.optString("currency", "").trim()
                    if (hasCurrenciesTable) {
                        signedAmt = CurrencyStore.convertToBase(db, signedAmt, billCurrency) ?: signedAmt
                    }
                    val inc = if ("income" == dir) signedAmt else BigDecimal.ZERO
                    val exp = if ("expenses" == dir) signedAmt else BigDecimal.ZERO

                    totalIncome = totalIncome.add(inc)
                    totalExpense = totalExpense.add(exp)
                    totalCount++

                    val dayStart = dayStartMillis(bill.optLong("transactionTime", txTime))
                    var dayAcc = daysMap[dayStart]
                    if (dayAcc == null) {
                        dayAcc = DayAccumulator(dayStart)
                        daysMap[dayStart] = dayAcc
                    }
                    dayAcc.income = dayAcc.income.add(inc)
                    dayAcc.expense = dayAcc.expense.add(exp)
                    dayAcc.count++

                    val entryDelta: BigDecimal = when (normMode) {
                        MODE_INCOME -> {
                            if ("income" != dir) continue
                            inc
                        }
                        MODE_EXPENSE -> {
                            if ("expenses" != dir) continue
                            exp
                        }
                        else -> inc.subtract(exp)
                    }
                    activeCount++

                    val keys = extractDimensionKeys(
                        bill, normDim, categoryLookup, accountNames, parentNames, tagNames, memberNames
                    )
                    for (kl in keys) {
                        var acc = groups[kl.key]
                        if (acc == null) {
                            acc = GroupAccumulator(kl.key, kl.label)
                            groups[kl.key] = acc
                        }
                        acc.amount = acc.amount.add(entryDelta)
                        acc.count++
                    }
                } catch (_: JSONException) {
                } catch (_: IllegalArgumentException) {
                }
            }
        }

        val totalNet = totalIncome.subtract(totalExpense)

        val sortedGroups = ArrayList(groups.values)
        sortedGroups.sortWith { a, b ->
            if (MODE_BALANCE == normMode) {
                b.amount.abs().compareTo(a.amount.abs())
            } else {
                b.amount.compareTo(a.amount)
            }
        }

        var pctDenominator = BigDecimal.ZERO
        for (g in sortedGroups) {
            if (MODE_BALANCE == normMode) {
                pctDenominator = pctDenominator.add(g.amount.abs())
            } else if (g.amount.signum() > 0) {
                pctDenominator = pctDenominator.add(g.amount)
            }
        }

        val entries = ArrayList<BreakdownEntry>(sortedGroups.size)
        for (g in sortedGroups) {
            var pct = 0f
            if (pctDenominator.signum() > 0) {
                val num = if (MODE_BALANCE == normMode) g.amount.abs() else g.amount.max(BigDecimal.ZERO)
                pct = num.multiply(BigDecimal("100"))
                    .divide(pctDenominator, 2, RoundingMode.HALF_UP)
                    .toFloat()
            }
            entries.add(BreakdownEntry(g.key, g.label, g.amount, g.count, pct))
        }

        val dayFmt = SimpleDateFormat("MM月dd日 E", Locale.CHINA)
        val dailyBalances = ArrayList<DailyBalance>(daysMap.size)
        val sortedDays = ArrayList(daysMap.keys)
        sortedDays.sort()
        for (dStart in sortedDays) {
            val da = daysMap[dStart] ?: continue
            dailyBalances.add(
                DailyBalance(
                    da.dayStartMillis,
                    dayFmt.format(Date(da.dayStartMillis)),
                    da.income,
                    da.expense,
                    da.income.subtract(da.expense),
                    da.count
                )
            )
        }

        return ReportResult(
            normDim, normPeriod, normMode, startMillis, endMillis,
            totalIncome, totalExpense, totalNet, totalCount, activeCount, entries, dailyBalances
        )
    }

    private fun initDayBuckets(startMillis: Long, endMillis: Long): MutableMap<Long, DayAccumulator> {
        val map = LinkedHashMap<Long, DayAccumulator>()
        val c = Calendar.getInstance()
        c.timeInMillis = startMillis
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        var guard = 0
        while (c.timeInMillis < endMillis && guard < 4000) {
            val d = c.timeInMillis
            map[d] = DayAccumulator(d)
            c.add(Calendar.DAY_OF_MONTH, 1)
            guard++
        }
        return map
    }

    private fun dayStartMillis(timeMillis: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = timeMillis
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun tableExists(db: SQLiteDatabase, tableName: String): Boolean {
        return try {
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                arrayOf(tableName)
            ).use { c -> c.moveToFirst() }
        } catch (_: Exception) {
            false
        }
    }

    private fun loadAccountNames(db: SQLiteDatabase): Map<String, String> {
        val names = HashMap<String, String>()
        if (!tableExists(db, "asset_accounts")) return names
        try {
            db.rawQuery("SELECT id, name FROM asset_accounts", null).use { c ->
                while (c.moveToNext()) {
                    names[c.getString(0)] = c.getString(1)
                }
            }
        } catch (_: Exception) {
        }
        return names
    }

    private fun loadParentNames(
        db: SQLiteDatabase,
        categoryLookup: Map<String, CategoryStore.Category>
    ): Map<String, String> {
        val parents = HashMap<String, String>()
        if (!tableExists(db, "category_hierarchy")) return parents
        try {
            db.rawQuery(
                "SELECT category_id, parent_id FROM category_hierarchy WHERE is_deleted=0 AND parent_id <> ''",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val catId = c.getString(0)
                    val parentId = c.getString(1)
                    if (!catId.isNullOrEmpty() && !parentId.isNullOrEmpty()) {
                        val display = CategoryStore.displayName(categoryLookup, parentId)
                        if (display.isNotEmpty()) {
                            parents[catId] = display
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return parents
    }

    private fun loadTagNames(db: SQLiteDatabase): Map<String, String> {
        val names = HashMap<String, String>()
        if (!tableExists(db, TagStore.TABLE)) return names
        try {
            db.rawQuery("SELECT id, name FROM " + TagStore.TABLE, null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    if (!id.isNullOrEmpty() && !name.isNullOrEmpty()) {
                        names[id] = name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return names
    }

    private fun loadMemberNames(db: SQLiteDatabase): Map<String, String> {
        val names = HashMap<String, String>()
        if (!tableExists(db, MemberStore.TABLE)) return names
        try {
            db.rawQuery("SELECT id, name FROM " + MemberStore.TABLE, null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    if (!id.isNullOrEmpty() && !name.isNullOrEmpty()) {
                        names[id] = name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return names
    }

    private fun extractDimensionKeys(
        bill: JSONObject,
        dimension: String,
        categoryLookup: Map<String, CategoryStore.Category>,
        accountNames: Map<String, String>,
        parentNames: Map<String, String>,
        tagNames: Map<String, String>,
        memberNames: Map<String, String>
    ): List<KeyLabel> {
        return when (dimension) {
            DIM_PARENT_CATEGORY -> {
                val explicit = bill.optString("parentCategory", "").trim()
                if (explicit.isNotEmpty()) {
                    val label = CategoryStore.displayName(categoryLookup, explicit)
                    return listOf(KeyLabel(explicit, label))
                }
                val cat = bill.optString("category", "").trim()
                var group = parentNames[cat]
                if (group.isNullOrEmpty()) group = PARENT_GROUPS[cat]
                if (group.isNullOrEmpty()) group = "其他分类"
                listOf(KeyLabel(group, group))
            }
            DIM_TAG -> {
                val list = ArrayList<KeyLabel>()
                val seenKeys = HashSet<String>()
                val arr = bill.optJSONArray(BillExtras.KEY_TAGS)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.opt(i)
                        var key = ""
                        var label = ""
                        if (item is JSONObject) {
                            val id = item.optString("id", "").trim()
                            val name = item.optString("name", item.optString("content", "")).trim()
                            key = id.ifEmpty { name }
                            val resolved = if (id.isNotEmpty()) tagNames[id] else null
                            label = if (!resolved.isNullOrEmpty()) resolved else name.ifEmpty { key }
                        } else if (item != null) {
                            key = item.toString().trim()
                            val resolved = tagNames[key]
                            label = if (!resolved.isNullOrEmpty()) resolved else key
                        }
                        if (key.isNotEmpty() && seenKeys.add(key)) {
                            list.add(KeyLabel(key, label))
                        }
                    }
                }
                if (list.isEmpty()) {
                    val single = firstNonEmpty(bill, "tag", BillExtras.KEY_TAGS)
                    if (single.isNotEmpty()) {
                        for (part in single.split("[,，]".toRegex())) {
                            val trimmed = part.trim()
                            if (trimmed.isNotEmpty() && seenKeys.add(trimmed)) {
                                val resolved = tagNames[trimmed]
                                val label = if (!resolved.isNullOrEmpty()) resolved else trimmed
                                list.add(KeyLabel(trimmed, label))
                            }
                        }
                    }
                }
                if (list.isEmpty()) {
                    list.add(KeyLabel("__none__", "未设置标签"))
                }
                list
            }
            DIM_MEMBER -> {
                val memberId = firstNonEmpty(bill, BillExtras.KEY_MEMBER_ID)
                if (memberId.isNotEmpty()) {
                    var memberName = memberNames[memberId]
                    if (memberName.isNullOrEmpty()) {
                        memberName = firstNonEmpty(bill, "memberName", "member", "role")
                    }
                    if (memberName.isEmpty()) memberName = memberId
                    return listOf(KeyLabel(memberId, memberName))
                }
                var member = firstNonEmpty(bill, "member", "role", "memberName")
                if (member.isEmpty()) member = "默认成员"
                listOf(KeyLabel(member, member))
            }
            DIM_MERCHANT -> {
                var merchant = firstNonEmpty(bill, "merchant_name", "merchantName", "merchant", "shop", "shopName")
                if (merchant.isEmpty()) merchant = "未填写商家"
                listOf(KeyLabel(merchant, merchant))
            }
            DIM_ACCOUNT -> {
                val accId = bill.optString("accountId", "").trim()
                var accName = if (accId.isEmpty()) "" else accountNames[accId]
                if (accName.isNullOrEmpty()) {
                    accName = firstNonEmpty(bill, "accountName")
                }
                if (accName.isEmpty()) accName = if (accId.isEmpty()) "未关联账户" else accId
                val key = accId.ifEmpty { "__none__" }
                listOf(KeyLabel(key, accName))
            }
            else -> {
                var code = bill.optString("category", "").trim()
                if (code.isEmpty()) code = "other"
                val label = CategoryStore.displayName(categoryLookup, code)
                listOf(KeyLabel(code, label))
            }
        }
    }

    private fun firstNonEmpty(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val valStr = obj.optString(key, "").trim()
            if (valStr.isNotEmpty()) return valStr
        }
        return ""
    }

    private fun normalizeDimension(d: String?): String {
        return if (DIM_PARENT_CATEGORY == d || DIM_TAG == d || DIM_MEMBER == d ||
            DIM_MERCHANT == d || DIM_ACCOUNT == d
        ) {
            d
        } else {
            DIM_CATEGORY
        }
    }

    private fun normalizePeriod(p: String?): String {
        return if (PERIOD_WEEK == p || PERIOD_YEAR == p || PERIOD_CUSTOM == p) {
            p
        } else {
            PERIOD_MONTH
        }
    }

    private fun normalizeMode(m: String?): String {
        return if (MODE_INCOME == m || MODE_BALANCE == m) {
            m
        } else {
            MODE_EXPENSE
        }
    }

    private class KeyLabel(val key: String, val label: String)

    private class GroupAccumulator(val key: String, val label: String) {
        var amount: BigDecimal = BigDecimal.ZERO
        var count: Int = 0
    }

    private class DayAccumulator(val dayStartMillis: Long) {
        var income: BigDecimal = BigDecimal.ZERO
        var expense: BigDecimal = BigDecimal.ZERO
        var count: Int = 0
    }
}
