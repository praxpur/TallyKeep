package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID

/**
 * Budget definitions, period range calculations, scope matching, carry-over,
 * and same-period budget transfers, independent of legacy monthly_budgets.
 */
object BudgetStore {
    const val KIND_EXPENSES = "expenses"
    const val KIND_INCOME = "income"
    const val KIND_BALANCE = "balance"

    const val PERIOD_MONTH = "month"
    const val PERIOD_YEAR = "year"
    const val PERIOD_WEEK = "week"
    const val PERIOD_CUSTOM = "custom"

    private val MAX_AMOUNT = BigDecimal("9999999999999999.99")
    private val DOT_DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.CHINA)
    private val SHORT_DOT_DATE = DateTimeFormatter.ofPattern("MM.dd", Locale.CHINA)

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS budget_definitions(" +
                "id TEXT PRIMARY KEY," +
                "month TEXT NOT NULL," +
                "name TEXT NOT NULL," +
                "kind TEXT NOT NULL," +
                "category_id TEXT NOT NULL DEFAULT ''," +
                "account_id TEXT NOT NULL DEFAULT ''," +
                "base_amount TEXT NOT NULL," +
                "revision INTEGER NOT NULL DEFAULT 0," +
                "period_type TEXT NOT NULL DEFAULT 'month'," +
                "start_date TEXT NOT NULL DEFAULT ''," +
                "end_date TEXT NOT NULL DEFAULT ''," +
                "icon_key TEXT NOT NULL DEFAULT ''," +
                "icon_color INTEGER NOT NULL DEFAULT 0," +
                "carry_over INTEGER NOT NULL DEFAULT 0," +
                "carried_amount TEXT NOT NULL DEFAULT '0.00'," +
                "show_home INTEGER NOT NULL DEFAULT 1," +
                "hidden INTEGER NOT NULL DEFAULT 0," +
                "sort_order INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS budget_transfers(" +
                "id TEXT PRIMARY KEY," +
                "month TEXT NOT NULL," +
                "from_id TEXT NOT NULL," +
                "to_id TEXT NOT NULL," +
                "amount TEXT NOT NULL," +
                "created_at INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS budget_definitions_month ON budget_definitions(month)")

        val cols = HashSet<String>()
        db.rawQuery("PRAGMA table_info(budget_definitions)", null).use { c ->
            while (c.moveToNext()) cols.add(c.getString(1))
        }
        addColumnIfMissing(db, cols, "period_type", "TEXT NOT NULL DEFAULT 'month'")
        addColumnIfMissing(db, cols, "start_date", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, cols, "end_date", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, cols, "icon_key", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, cols, "icon_color", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "carry_over", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "carried_amount", "TEXT NOT NULL DEFAULT '0.00'")
        addColumnIfMissing(db, cols, "show_home", "INTEGER NOT NULL DEFAULT 1")
        addColumnIfMissing(db, cols, "hidden", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "sort_order", "INTEGER NOT NULL DEFAULT 0")
    }

    private fun addColumnIfMissing(
        db: SQLiteDatabase,
        cols: Set<String>,
        name: String,
        def: String
    ) {
        if (!cols.contains(name)) {
            db.execSQL("ALTER TABLE budget_definitions ADD COLUMN $name $def")
        }
    }

    @JvmStatic
    fun month(value: String?): String {
        try {
            val parsed = YearMonth.parse(value)
            if (parsed.year < 1900 || parsed.year > 2100 || parsed.toString() != value) {
                throw IllegalArgumentException()
            }
            return value
        } catch (_: Exception) {
            throw IllegalArgumentException("月份格式须为 yyyy-MM，年份为 1900–2100")
        }
    }

    @JvmStatic
    fun periodType(value: String?): String {
        if (value == null || value.trim().isEmpty()) return PERIOD_MONTH
        val p = value.trim()
        if (PERIOD_MONTH == p || PERIOD_YEAR == p || PERIOD_WEEK == p || PERIOD_CUSTOM == p) {
            return p
        }
        throw IllegalArgumentException("预算周期无效")
    }

    @JvmStatic
    fun parseIsoDate(value: String): LocalDate {
        try {
            val parsed = LocalDate.parse(value.trim())
            if (parsed.year < 1900 || parsed.year > 2100) {
                throw IllegalArgumentException()
            }
            return parsed
        } catch (_: Exception) {
            throw IllegalArgumentException("日期格式须为 yyyy-MM-dd，年份为 1900–2100")
        }
    }

    @JvmStatic
    fun money(value: String?): BigDecimal {
        try {
            val amount = BigDecimal(value!!.trim())
            if (amount.scale() > 2 ||
                amount.precision() > 18 ||
                amount.signum() < 0 ||
                amount > MAX_AMOUNT
            ) {
                throw NumberFormatException()
            }
            return amount.setScale(2, RoundingMode.UNNECESSARY)
        } catch (_: Exception) {
            throw IllegalArgumentException("金额须为非负数，最多两位小数")
        }
    }

    @JvmStatic
    fun signedMoney(value: String?): BigDecimal {
        try {
            val amount = BigDecimal(value!!.trim())
            if (amount.scale() > 2 ||
                amount.precision() > 18 ||
                amount.abs() > MAX_AMOUNT
            ) {
                throw NumberFormatException()
            }
            return amount.setScale(2, RoundingMode.UNNECESSARY)
        } catch (_: Exception) {
            throw IllegalArgumentException("金额格式无效，最多两位小数")
        }
    }

    @JvmStatic
    fun targetMoney(kind: String?, value: String?): BigDecimal {
        return if (KIND_BALANCE == kind) signedMoney(value) else money(value)
    }

    @JvmStatic
    fun isCny(bill: JSONObject): Boolean {
        var currency = bill.optString("currency", "").trim()
        if (currency.isEmpty()) currency = bill.optString("primaryCurrency", "").trim()
        return currency.isEmpty() ||
            currency.equals("CNY", ignoreCase = true) ||
            currency.equals("RMB", ignoreCase = true) ||
            currency == "人民币" ||
            currency == "元" ||
            currency == "¥" ||
            currency == "￥"
    }

    @JvmStatic
    fun kindName(kind: String?): String {
        return when (kind) {
            KIND_EXPENSES -> "支出预算"
            KIND_INCOME -> "收入目标"
            else -> "结余目标"
        }
    }

    @JvmStatic
    fun periodLabel(periodType: String?, kind: String?): String {
        val expense = KIND_EXPENSES == kind
        return when (periodType ?: PERIOD_MONTH) {
            PERIOD_YEAR -> if (expense) "年预算" else "年目标"
            PERIOD_WEEK -> if (expense) "周预算" else "周目标"
            PERIOD_CUSTOM -> "自定义"
            else -> if (expense) "月预算" else "月目标"
        }
    }

    @JvmStatic
    fun periodFrequencyLabel(periodType: String?): String {
        return when (periodType ?: PERIOD_MONTH) {
            PERIOD_YEAR -> "每年"
            PERIOD_WEEK -> "每周"
            PERIOD_CUSTOM -> "自定义"
            else -> "每月"
        }
    }

    @JvmStatic
    fun resolvePeriod(monthStr: String?, periodType: String?, startDate: String?, endDate: String?): PeriodRange {
        val pt = periodType(periodType)
        val ym = YearMonth.parse(month(monthStr))
        val start: LocalDate
        val end: LocalDate
        when (pt) {
            PERIOD_YEAR -> {
                start = LocalDate.of(ym.year, 1, 1)
                end = LocalDate.of(ym.year, 12, 31)
            }
            PERIOD_WEEK -> {
                start = if (startDate != null && startDate.trim().isNotEmpty()) {
                    parseIsoDate(startDate)
                } else {
                    var anchor = LocalDate.now()
                    if (YearMonth.from(anchor) != ym) anchor = ym.atDay(1)
                    anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                }
                end = if (endDate != null && endDate.trim().isNotEmpty()) parseIsoDate(endDate) else start.plusDays(6)
                if (end.isBefore(start)) throw IllegalArgumentException("结束日期不能早于开始日期")
            }
            PERIOD_CUSTOM -> {
                if (startDate == null || startDate.trim().isEmpty() || endDate == null || endDate.trim().isEmpty()) {
                    throw IllegalArgumentException("自定义周期须填写开始日期与结束日期")
                }
                start = parseIsoDate(startDate)
                end = parseIsoDate(endDate)
                if (end.isBefore(start)) throw IllegalArgumentException("结束日期不能早于开始日期")
            }
            else -> {
                start = ym.atDay(1)
                end = ym.atEndOfMonth()
            }
        }
        return PeriodRange(start, end)
    }

    class PeriodRange(
        @JvmField val start: LocalDate,
        @JvmField val end: LocalDate
    ) {
        fun startMillis(): Long = start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

        fun endExclusiveMillis(): Long = end.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

        fun overlapsMonth(ym: YearMonth): Boolean {
            val ms = ym.atDay(1)
            val me = ym.atEndOfMonth()
            return !end.isBefore(ms) && !start.isAfter(me)
        }

        fun totalDays(): Long = maxOf(1L, ChronoUnit.DAYS.between(start, end) + 1L)

        fun remainingDaysFrom(today: LocalDate): Long {
            if (today.isBefore(start)) return totalDays()
            if (today.isAfter(end)) return 0L
            return maxOf(1L, ChronoUnit.DAYS.between(today, end) + 1L)
        }

        fun paceFraction(today: LocalDate): Float {
            if (today.isBefore(start)) return 0f
            if (today.isAfter(end)) return 1f
            val elapsed = ChronoUnit.DAYS.between(start, today) + 1L
            return maxOf(0f, minOf(1f, elapsed.toFloat() / totalDays().toFloat()))
        }

        fun formatRange(showYear: Boolean): String {
            val fmt = if (showYear) DOT_DATE else SHORT_DOT_DATE
            return "${start.format(fmt)} - ${end.format(fmt)}"
        }
    }

    class Spec {
        @JvmField var month: String? = null
        @JvmField var name: String? = null
        @JvmField var kind: String? = null
        @JvmField var category: String = ""
        @JvmField var account: String = ""
        @JvmField var amount: String? = null
        @JvmField var periodType: String = PERIOD_MONTH
        @JvmField var startDate: String = ""
        @JvmField var endDate: String = ""
        @JvmField var iconKey: String = ""
        @JvmField var iconColor: Int = 0
        @JvmField var carryOver: Boolean = false
        @JvmField var carriedAmount: String = "0.00"
        @JvmField var showHome: Boolean = true
        @JvmField var hidden: Boolean = false
        @JvmField var sortOrder: Int = 0
    }

    class TransferRecord(
        @JvmField val id: String,
        @JvmField val month: String,
        @JvmField val fromId: String,
        @JvmField val toId: String,
        @JvmField val fromName: String,
        @JvmField val toName: String,
        @JvmField val amount: BigDecimal,
        @JvmField val createdAt: Long
    )

    class Budget @JvmOverloads constructor(
        @JvmField val id: String,
        @JvmField val month: String,
        @JvmField val name: String,
        @JvmField val kind: String,
        category: String?,
        account: String?,
        @JvmField val base: BigDecimal,
        @JvmField val revision: Long,
        @JvmField val adjustment: BigDecimal,
        @JvmField val income: BigDecimal,
        @JvmField val expense: BigDecimal,
        periodType: String? = PERIOD_MONTH,
        startDate: String? = "",
        endDate: String? = "",
        iconKey: String? = "",
        @JvmField val iconColor: Int = 0,
        @JvmField val carryOver: Boolean = false,
        carried: BigDecimal? = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY),
        @JvmField val showHome: Boolean = true,
        @JvmField val hidden: Boolean = false,
        @JvmField val sortOrder: Int = 0
    ) {
        @JvmField val category: String = category ?: ""
        @JvmField val account: String = account ?: ""
        @JvmField val periodType: String = if (periodType.isNullOrEmpty()) PERIOD_MONTH else periodType
        @JvmField val startDate: String = startDate ?: ""
        @JvmField val endDate: String = endDate ?: ""
        @JvmField val iconKey: String = iconKey ?: ""
        @JvmField val carried: BigDecimal = carried ?: BigDecimal.ZERO

        fun goal(): BigDecimal = base.add(carried).add(adjustment)

        fun actual(): BigDecimal = when (kind) {
            KIND_EXPENSES -> expense
            KIND_INCOME -> income
            else -> income.subtract(expense)
        }

        fun remaining(): BigDecimal = goal().subtract(actual())

        fun transferable(): BigDecimal =
            (if (KIND_EXPENSES == kind) remaining().min(goal()) else goal()).max(BigDecimal.ZERO)

        fun overspent(): Boolean = KIND_EXPENSES == kind && remaining().signum() < 0

        fun reached(): Boolean = KIND_EXPENSES != kind && actual() >= goal()

        fun periodRange(): PeriodRange = resolvePeriod(month, periodType, startDate, endDate)

        fun dailyBudget(): BigDecimal {
            val days = periodRange().totalDays()
            return goal().divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP)
        }

        fun remainingDailyAvg(today: LocalDate): BigDecimal {
            val remDays = periodRange().remainingDaysFrom(today)
            if (remDays <= 0L) return BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY)
            return remaining().divide(BigDecimal.valueOf(remDays), 2, RoundingMode.HALF_UP)
        }

        fun progressPermille(): Int {
            val g = goal()
            val a = actual()
            if (g.signum() <= 0) {
                if (KIND_EXPENSES == kind) {
                    return if (a.signum() > 0) 1000 else 0
                }
                return if (a >= g) 1000 else 0
            }
            if (a.signum() <= 0 && KIND_BALANCE != kind) return 0
            if (KIND_BALANCE == kind && a.signum() <= 0) return 0
            if (a >= g) return 1000
            return a.multiply(BigDecimal("1000"))
                .divide(g, 0, RoundingMode.HALF_UP)
                .toInt()
        }

        fun percent(): BigDecimal {
            val g = goal()
            val a = actual()
            if (g.signum() <= 0) {
                return if (a >= g && a.signum() != 0) BigDecimal("100.0") else BigDecimal.ZERO.setScale(1)
            }
            return a.multiply(BigDecimal("100"))
                .divide(g, 1, RoundingMode.HALF_UP)
        }

        fun scope(): String = scopeWithLookups(emptyMap(), emptyMap())

        fun scopeWithAccounts(accountNames: Map<String, String>?): String =
            scopeWithLookups(emptyMap(), accountNames)

        fun scopeWithLookups(
            categoryMap: Map<String, CategoryStore.Category>?,
            accountNames: Map<String, String>?
        ): String {
            val catLabel = if (category.isEmpty()) {
                "全部分类"
            } else {
                val parts = splitTokens(category)
                val names = parts.map { CategoryStore.displayName(categoryMap, it) }
                joinTruncated(names, 3)
            }
            val accLabel = if (account.isEmpty()) {
                "全部账户"
            } else {
                val parts = splitTokens(account)
                if (accountNames.isNullOrEmpty()) {
                    if (parts.size == 1) "指定账户" else "${parts.size} 个账户"
                } else {
                    val names = parts.map { accountNames[it] ?: "指定账户" }
                    joinTruncated(names, 2)
                }
            }
            return "$catLabel · $accLabel"
        }

        fun toSpec(): Spec {
            return Spec().apply {
                month = this@Budget.month
                name = this@Budget.name
                kind = this@Budget.kind
                category = this@Budget.category
                account = this@Budget.account
                amount = this@Budget.base.toPlainString()
                periodType = this@Budget.periodType
                startDate = this@Budget.startDate
                endDate = this@Budget.endDate
                iconKey = this@Budget.iconKey
                iconColor = this@Budget.iconColor
                carryOver = this@Budget.carryOver
                carriedAmount = this@Budget.carried.toPlainString()
                showHome = this@Budget.showHome
                hidden = this@Budget.hidden
                sortOrder = this@Budget.sortOrder
            }
        }
    }

    @JvmStatic
    fun splitTokens(csv: String?): List<String> {
        val list = ArrayList<String>()
        if (csv == null || csv.trim().isEmpty()) return list
        for (part in csv.split(",")) {
            val trimmed = part.trim()
            if (trimmed.isNotEmpty() && !list.contains(trimmed)) list.add(trimmed)
        }
        return list
    }

    @JvmStatic
    fun joinTokens(items: List<String>?): String {
        if (items.isNullOrEmpty()) return ""
        val clean = ArrayList<String>()
        for (item in items) {
            val t = item.trim()
            if (t.isNotEmpty() && !clean.contains(t)) clean.add(t)
        }
        return clean.joinToString(",")
    }

    private fun joinTruncated(items: List<String>, limit: Int): String {
        if (items.size <= limit) return items.joinToString("、")
        val sub = items.subList(0, limit)
        return "${sub.joinToString("、")} 等${items.size}项"
    }

    @JvmStatic
    fun definitionValues(
        id: String?,
        month: String?,
        name: String?,
        kind: String?,
        category: String?,
        account: String?,
        amount: String?,
        revision: Long
    ): ContentValues {
        val spec = Spec().apply {
            this.month = month
            this.name = name
            this.kind = kind
            this.category = category ?: ""
            this.account = account ?: ""
            this.amount = amount
        }
        return definitionValues(id, spec, revision)
    }

    @JvmStatic
    fun definitionValues(id: String?, spec: Spec, revision: Long): ContentValues {
        if (id.isNullOrEmpty()) throw IllegalArgumentException("预算标识无效")
        val cleanMonth = month(spec.month)
        val title = spec.name?.trim() ?: ""
        if (title.isEmpty() || title.length > 80) throw IllegalArgumentException("预算名称须为 1–80 字")
        if (KIND_EXPENSES != spec.kind && KIND_INCOME != spec.kind && KIND_BALANCE != spec.kind) {
            throw IllegalArgumentException("预算方向无效")
        }
        if (revision < 0 || revision >= Long.MAX_VALUE - 1) throw IllegalArgumentException("预算版本无效")
        val pt = periodType(spec.periodType)
        var sDate = spec.startDate.trim()
        var eDate = spec.endDate.trim()
        if (PERIOD_WEEK == pt || PERIOD_CUSTOM == pt) {
            val r = resolvePeriod(cleanMonth, pt, sDate, eDate)
            sDate = r.start.toString()
            eDate = r.end.toString()
        } else {
            sDate = ""
            eDate = ""
        }
        val baseAmt = targetMoney(spec.kind, spec.amount)
        val carriedAmt = if (spec.carriedAmount.trim().isEmpty()) {
            BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY)
        } else {
            signedMoney(spec.carriedAmount)
        }

        return ContentValues().apply {
            put("id", id)
            put("month", cleanMonth)
            put("name", title)
            put("kind", spec.kind)
            put("category_id", joinTokens(splitTokens(spec.category)))
            put("account_id", joinTokens(splitTokens(spec.account)))
            put("base_amount", baseAmt.toPlainString())
            put("revision", revision)
            put("period_type", pt)
            put("start_date", sDate)
            put("end_date", eDate)
            put("icon_key", spec.iconKey.trim())
            put("icon_color", spec.iconColor)
            put("carry_over", if (spec.carryOver) 1 else 0)
            put("carried_amount", carriedAmt.toPlainString())
            put("show_home", if (spec.showHome) 1 else 0)
            put("hidden", if (spec.hidden) 1 else 0)
            put("sort_order", spec.sortOrder)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun list(db: SQLiteDatabase, monthStr: String): List<Budget> {
        ensure(db)
        month(monthStr)
        val viewYm = YearMonth.parse(monthStr)
        val ids = ArrayList<String>()
        db.rawQuery("SELECT id FROM budget_definitions ORDER BY sort_order, rowid", null).use { c ->
            while (c.moveToNext()) ids.add(c.getString(0))
        }
        val result = ArrayList<Budget>()
        for (id in ids) {
            val b = read(db, id)
            if (belongsToViewMonth(b, monthStr, viewYm)) result.add(b)
        }
        return result
    }

    private fun belongsToViewMonth(b: Budget, monthStr: String, viewYm: YearMonth): Boolean {
        if (PERIOD_MONTH == b.periodType) return monthStr == b.month
        if (PERIOD_YEAR == b.periodType) {
            return YearMonth.parse(b.month).year == viewYm.year
        }
        return b.periodRange().overlapsMonth(viewYm)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun listFiltered(
        db: SQLiteDatabase,
        monthStr: String,
        kindFilter: String?,
        periodFilter: String?,
        includeHidden: Boolean
    ): List<Budget> {
        val baseList = list(db, monthStr)
        val out = ArrayList<Budget>()
        for (b in baseList) {
            if (!includeHidden && b.hidden) continue
            if (!kindFilter.isNullOrEmpty() && kindFilter != b.kind) continue
            if (!periodFilter.isNullOrEmpty() && "all" != periodFilter && periodFilter != b.periodType) {
                continue
            }
            out.add(b)
        }
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun listHomeBudgets(db: SQLiteDatabase, monthStr: String): List<Budget> {
        val baseList = list(db, monthStr)
        val out = ArrayList<Budget>()
        for (b in baseList) {
            if (!b.hidden && b.showHome) out.add(b)
        }
        return out
    }

    @JvmStatic
    fun accountNames(db: SQLiteDatabase): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        try {
            db.rawQuery("SELECT id, name FROM asset_accounts ORDER BY sort_order, rowid", null).use { c ->
                while (c.moveToNext()) map[c.getString(0)] = c.getString(1)
            }
        } catch (_: Exception) {
        }
        try {
            db.rawQuery("SELECT id, raw FROM recycled_accounts", null).use { c ->
                while (c.moveToNext()) {
                    if (!map.containsKey(c.getString(0))) {
                        try {
                            map[c.getString(0)] = JSONObject(c.getString(1)).optString("name", "已回收账户")
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun matchesScope(filterCsv: String?, actualValue: String?): Boolean {
        if (filterCsv.isNullOrEmpty()) return true
        val actual = actualValue ?: ""
        if (!filterCsv.contains(",")) return filterCsv == actual
        return splitTokens(filterCsv).contains(actual)
    }

    private fun disjointScope(aCsv: String?, bCsv: String?): Boolean {
        if (aCsv.isNullOrEmpty() || bCsv.isNullOrEmpty()) return false
        val a = splitTokens(aCsv)
        val b = splitTokens(bCsv)
        for (item in a) {
            if (b.contains(item)) return false
        }
        return true
    }

    @JvmStatic
    @Throws(Exception::class)
    fun read(db: SQLiteDatabase, id: String): Budget {
        ensure(db)
        val monthStr: String
        val name: String
        val kind: String
        val category: String
        val account: String
        val periodType: String
        val startDate: String
        val endDate: String
        val iconKey: String
        val base: BigDecimal
        val carried: BigDecimal
        val revision: Long
        val iconColor: Int
        val sortOrder: Int
        val carryOver: Boolean
        val showHome: Boolean
        val hidden: Boolean

        db.rawQuery(
            "SELECT month,name,kind,category_id,account_id,base_amount,revision," +
                "period_type,start_date,end_date,icon_key,icon_color," +
                "carry_over,carried_amount,show_home,hidden,sort_order " +
                "FROM budget_definitions WHERE id=?",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("预算不存在")
            monthStr = c.getString(0)
            name = c.getString(1)
            kind = c.getString(2)
            category = c.getString(3)
            account = c.getString(4)
            base = targetMoney(kind, c.getString(5))
            revision = c.getLong(6)
            periodType = periodType(c.getString(7))
            startDate = c.getString(8)
            endDate = c.getString(9)
            iconKey = c.getString(10)
            iconColor = c.getInt(11)
            carryOver = c.getInt(12) != 0
            carried = signedMoney(c.getString(13))
            showHome = c.getInt(14) != 0
            hidden = c.getInt(15) != 0
            sortOrder = c.getInt(16)
        }

        var adjustment = BigDecimal.ZERO
        db.rawQuery(
            "SELECT from_id,to_id,amount FROM budget_transfers WHERE from_id=? OR to_id=?",
            arrayOf(id, id)
        ).use { c ->
            while (c.moveToNext()) {
                val amount = money(c.getString(2))
                adjustment = adjustment.add(if (id == c.getString(1)) amount else amount.negate())
            }
        }

        val range = resolvePeriod(monthStr, periodType, startDate, endDate)
        val start = range.startMillis()
        val end = range.endExclusiveMillis()
        var income = BigDecimal.ZERO
        var expense = BigDecimal.ZERO
        db.rawQuery(
            "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
            arrayOf(start.toString(), end.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val bill = JSONObject(c.getString(0))
                var scope = bill
                if (BillAccounting.refund(bill)) {
                    var foundParent = false
                    db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(bill.optString("refundOf"))).use { parent ->
                        if (parent.moveToFirst()) {
                            scope = JSONObject(parent.getString(0))
                            foundParent = true
                        }
                    }
                    if (!foundParent) continue
                }
                if (!matchesScope(category, scope.optString("category"))) continue
                if (!matchesScope(account, scope.optString("accountId"))) continue
                if (!isCny(bill) || !isCny(scope)) continue
                income = income.add(BillAccounting.income(bill))
                expense = expense.add(BillAccounting.expense(bill))
            }
        }
        return Budget(
            id,
            monthStr,
            name,
            kind,
            category,
            account,
            base,
            revision,
            adjustment,
            income,
            expense,
            periodType,
            range.start.toString(),
            range.end.toString(),
            iconKey,
            iconColor,
            carryOver,
            carried,
            showHome,
            hidden,
            sortOrder
        )
    }

    @JvmStatic
    @Throws(Exception::class)
    fun listMatchingBills(db: SQLiteDatabase, b: Budget): List<JSONObject> {
        ensure(db)
        val range = b.periodRange()
        val list = ArrayList<JSONObject>()
        db.rawQuery(
            "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC",
            arrayOf(range.startMillis().toString(), range.endExclusiveMillis().toString())
        ).use { c ->
            while (c.moveToNext()) {
                val bill = JSONObject(c.getString(0))
                var scope = bill
                if (BillAccounting.refund(bill)) {
                    var foundParent = false
                    db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(bill.optString("refundOf"))).use { parent ->
                        if (parent.moveToFirst()) {
                            scope = JSONObject(parent.getString(0))
                            foundParent = true
                        }
                    }
                    if (!foundParent) continue
                }
                if (!matchesScope(b.category, scope.optString("category"))) continue
                if (!matchesScope(b.account, scope.optString("accountId"))) continue
                if (!isCny(bill) || !isCny(scope)) continue
                if (KIND_EXPENSES == b.kind && BillAccounting.expense(bill).signum() == 0) continue
                if (KIND_INCOME == b.kind && BillAccounting.income(bill).signum() == 0) continue
                if (KIND_BALANCE == b.kind &&
                    BillAccounting.income(bill).signum() == 0 &&
                    BillAccounting.expense(bill).signum() == 0
                ) continue
                list.add(bill)
            }
        }
        return list
    }

    @JvmStatic
    fun previousMonthActual(
        db: SQLiteDatabase,
        monthStr: String?,
        kind: String?,
        category: String?,
        account: String?
    ): BigDecimal {
        return try {
            ensure(db)
            val prev = YearMonth.parse(month(monthStr)).minusMonths(1)
            val range = resolvePeriod(prev.toString(), PERIOD_MONTH, "", "")
            var income = BigDecimal.ZERO
            var expense = BigDecimal.ZERO
            db.rawQuery(
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
                arrayOf(range.startMillis().toString(), range.endExclusiveMillis().toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val bill = JSONObject(c.getString(0))
                    var scope = bill
                    if (BillAccounting.refund(bill)) {
                        var foundParent = false
                        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(bill.optString("refundOf"))).use { parent ->
                            if (parent.moveToFirst()) {
                                scope = JSONObject(parent.getString(0))
                                foundParent = true
                            }
                        }
                        if (!foundParent) continue
                    }
                    if (!matchesScope(category, scope.optString("category"))) continue
                    if (!matchesScope(account, scope.optString("accountId"))) continue
                    if (!isCny(bill) || !isCny(scope)) continue
                    income = income.add(BillAccounting.income(bill))
                    expense = expense.add(BillAccounting.expense(bill))
                }
            }
            when (kind) {
                KIND_INCOME -> income
                KIND_BALANCE -> income.subtract(expense)
                else -> expense
            }
        } catch (_: Exception) {
            BigDecimal.ZERO
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun listTransfers(db: SQLiteDatabase, budgetId: String): List<TransferRecord> {
        ensure(db)
        val names = HashMap<String, String>()
        db.rawQuery("SELECT id, name FROM budget_definitions", null).use { c ->
            while (c.moveToNext()) names[c.getString(0)] = c.getString(1)
        }
        val records = ArrayList<TransferRecord>()
        db.rawQuery(
            "SELECT id,month,from_id,to_id,amount,created_at FROM budget_transfers WHERE from_id=? OR to_id=? ORDER BY created_at DESC",
            arrayOf(budgetId, budgetId)
        ).use { c ->
            while (c.moveToNext()) {
                val fromId = c.getString(2)
                val toId = c.getString(3)
                records.add(
                    TransferRecord(
                        c.getString(0),
                        c.getString(1),
                        fromId,
                        toId,
                        names[fromId] ?: "已删除预算",
                        names[toId] ?: "已删除预算",
                        money(c.getString(4)),
                        c.getLong(5)
                    )
                )
            }
        }
        return records
    }

    @JvmStatic
    @Throws(Exception::class)
    fun create(
        context: Context,
        month: String?,
        name: String?,
        kind: String?,
        category: String?,
        account: String?,
        amount: String?
    ): String {
        val spec = Spec().apply {
            this.month = month
            this.name = name
            this.kind = kind
            this.category = category ?: ""
            this.account = account ?: ""
            this.amount = amount
        }
        return create(context, spec)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun create(context: Context, spec: Spec): String {
        val id = UUID.randomUUID().toString()
        val values = definitionValues(id, spec, 0)
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                validateAccountsExist(db, values.getAsString("account_id"))
                db.insertOrThrow("budget_definitions", null, values)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        return id
    }

    private fun validateAccountsExist(db: SQLiteDatabase, accountCsv: String?) {
        for (accId in splitTokens(accountCsv)) {
            db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(accId)).use { c ->
                if (!c.moveToFirst()) throw IllegalArgumentException("所选账户不存在")
            }
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun edit(context: Context, expected: Budget, name: String?, amount: String?) {
        val spec = expected.toSpec().apply {
            this.name = name
            this.amount = amount
        }
        edit(context, expected, spec)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun edit(context: Context, expected: Budget, spec: Spec) {
        val values = definitionValues(expected.id, spec, expected.revision + 1)
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                if (current.revision != expected.revision) throw IllegalStateException("预算已变化，请重新打开")
                validateAccountsExist(db, values.getAsString("account_id"))
                val newBase = targetMoney(spec.kind, spec.amount)
                val newCarried = signedMoney(values.getAsString("carried_amount"))
                val effective = newBase.add(newCarried).add(current.adjustment)
                if (KIND_BALANCE != spec.kind && effective.signum() < 0) {
                    throw IllegalArgumentException("基础额度不能低于已经转出的净额度")
                }
                if (db.update(
                        "budget_definitions",
                        values,
                        "id=? AND revision=?",
                        arrayOf(expected.id, expected.revision.toString())
                    ) != 1
                ) {
                    throw IllegalStateException("预算已变化")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun delete(context: Context, expected: Budget) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                if (current.revision != expected.revision) throw IllegalStateException("预算已变化，请重新打开")
                db.rawQuery(
                    "SELECT 1 FROM budget_transfers WHERE from_id=? OR to_id=? LIMIT 1",
                    arrayOf(expected.id, expected.id)
                ).use { c ->
                    if (c.moveToFirst()) {
                        throw IllegalStateException("该预算存在额度转移记录，不可直接删除；请改为隐藏或保留对账记录")
                    }
                }
                if (db.delete(
                        "budget_definitions",
                        "id=? AND revision=?",
                        arrayOf(expected.id, expected.revision.toString())
                    ) != 1
                ) {
                    throw IllegalStateException("预算已变化")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun copyToNextPeriod(context: Context, source: Budget): String {
        val next = source.toSpec()
        val ym = YearMonth.parse(source.month)
        when (source.periodType) {
            PERIOD_YEAR -> next.month = ym.plusYears(1).toString()
            PERIOD_WEEK -> {
                val r = source.periodRange()
                val nextStart = r.end.plusDays(1)
                val nextEnd = nextStart.plusDays(6)
                next.month = YearMonth.from(nextStart).toString()
                next.startDate = nextStart.toString()
                next.endDate = nextEnd.toString()
            }
            PERIOD_CUSTOM -> {
                val r = source.periodRange()
                val span = ChronoUnit.DAYS.between(r.start, r.end)
                val nextStart = r.end.plusDays(1)
                val nextEnd = nextStart.plusDays(span)
                next.month = YearMonth.from(nextStart).toString()
                next.startDate = nextStart.toString()
                next.endDate = nextEnd.toString()
            }
            else -> next.month = ym.plusMonths(1).toString()
        }
        next.carriedAmount = if (source.carryOver) source.remaining().toPlainString() else "0.00"
        return create(context, next)
    }

    @JvmStatic
    fun legacyMonthlyBudget(db: SQLiteDatabase, monthStr: String): BigDecimal? {
        try {
            db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", arrayOf(monthStr)).use { c ->
                if (c.moveToFirst()) return BigDecimal(c.getString(0))
            }
        } catch (_: Exception) {
        }
        return null
    }

    @JvmStatic
    @Throws(Exception::class)
    fun migrateLegacyMonthlyBudget(context: Context, monthStr: String): String {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            val legacy = legacyMonthlyBudget(db, monthStr) ?: throw IllegalStateException("该月没有旧版月度总预算")
            val spec = Spec().apply {
                month = monthStr
                name = "月度总预算"
                kind = KIND_EXPENSES
                periodType = PERIOD_MONTH
                amount = money(legacy.toPlainString()).toPlainString()
                showHome = true
            }
            db.beginTransaction()
            try {
                val id = UUID.randomUUID().toString()
                val values = definitionValues(id, spec, 0)
                db.insertOrThrow("budget_definitions", null, values)
                db.delete("monthly_budgets", "month=?", arrayOf(monthStr))
                db.setTransactionSuccessful()
                return id
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        for (table in arrayOf("budget_definitions", "budget_transfers")) {
            val rows = JSONArray()
            db.rawQuery("SELECT * FROM $table ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) {
                        if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) row.put(c.getColumnName(i), c.getLong(i))
                        else row.put(c.getColumnName(i), c.getString(i))
                    }
                    rows.put(row)
                }
            }
            root.put(table, rows)
        }
    }

    private fun sameRow(cursor: Cursor, expected: ContentValues): Boolean {
        for (key in expected.keySet()) {
            val col = cursor.getColumnIndex(key)
            if (col < 0) continue
            val left = cursor.getString(col)
            val right = expected.getAsString(key)
            if (left != right) return false
        }
        return true
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject) {
        if (!db.inTransaction()) throw IllegalStateException("预算导入必须在事务中执行")
        ensure(db)
        try {
            val fresh = HashSet<String>()
            val seen = HashSet<String>()
            val definitions = root.optJSONArray("budget_definitions")
            if (definitions != null) {
                for (i in 0 until definitions.length()) {
                    val item = definitions.getJSONObject(i)
                    val id = item.getString("id")
                    if (!seen.add(id)) throw IllegalArgumentException("备份含重复预算标识")
                    val spec = Spec().apply {
                        month = item.getString("month")
                        name = item.getString("name")
                        kind = item.getString("kind")
                        category = item.optString("category_id", "")
                        account = item.optString("account_id", "")
                        amount = item.getString("base_amount")
                        periodType = item.optString("period_type", PERIOD_MONTH)
                        startDate = item.optString("start_date", "")
                        endDate = item.optString("end_date", "")
                        iconKey = item.optString("icon_key", "")
                        iconColor = item.optInt("icon_color", 0)
                        carryOver = item.optInt("carry_over", 0) != 0
                        carriedAmount = item.optString("carried_amount", "0.00")
                        showHome = item.optInt("show_home", 1) != 0
                        hidden = item.optInt("hidden", 0) != 0
                        sortOrder = item.optInt("sort_order", 0)
                    }
                    val values = definitionValues(id, spec, item.optLong("revision", 0))

                    var existsSame = false
                    db.rawQuery("SELECT * FROM budget_definitions WHERE id=?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            if (!sameRow(c, values)) throw IllegalArgumentException("同标识预算存在不同内容，请先核对")
                            existsSame = true
                        }
                    }
                    if (existsSame) continue
                    val accountCsv = values.getAsString("account_id")
                    for (account in splitTokens(accountCsv)) {
                        var exists: Boolean
                        db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(account)).use { c ->
                            exists = c.moveToFirst()
                        }
                        if (!exists) {
                            db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(account)).use { c ->
                                exists = c.moveToFirst()
                            }
                        }
                        if (!exists) throw IllegalArgumentException("预算引用的账户不存在")
                    }
                    db.insertOrThrow("budget_definitions", null, values)
                    fresh.add(id)
                }
            }

            seen.clear()
            val transfers = root.optJSONArray("budget_transfers")
            if (transfers != null) {
                for (i in 0 until transfers.length()) {
                    val item = transfers.getJSONObject(i)
                    val id = item.getString("id")
                    val fromId = item.getString("from_id")
                    val toId = item.getString("to_id")
                    val period = month(item.getString("month"))
                    if (id.isEmpty() || !seen.add(id)) throw IllegalArgumentException("预算转移标识无效或重复")
                    val amount = money(item.getString("amount"))
                    val created = item.getLong("created_at")
                    if (amount.signum() <= 0 || created <= 0) throw IllegalArgumentException("预算转移金额或时间无效")
                    val value = ContentValues().apply {
                        put("id", id)
                        put("month", period)
                        put("from_id", fromId)
                        put("to_id", toId)
                        put("amount", amount.toPlainString())
                        put("created_at", created)
                    }
                    var existsSame = false
                    db.rawQuery("SELECT * FROM budget_transfers WHERE id=?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            if (!sameRow(c, value)) throw IllegalArgumentException("同标识预算转移存在不同内容")
                            existsSame = true
                        }
                    }
                    if (existsSame) continue
                    if (!fresh.contains(fromId) || !fresh.contains(toId)) {
                        throw IllegalArgumentException("新增预算转移涉及已有预算，不能自动合并额度")
                    }
                    val from = read(db, fromId)
                    val to = read(db, toId)
                    if (!compatible(from, to) || period != from.month) {
                        throw IllegalArgumentException("预算转移范围或月份无效")
                    }
                    db.insertOrThrow("budget_transfers", null, value)
                }
            }
            for (id in fresh) {
                val b = read(db, id)
                if (KIND_BALANCE != b.kind && b.goal().signum() < 0) {
                    throw IllegalArgumentException("备份预算的转出额度大于可用基础额度")
                }
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("预算导入失败：${e.message}")
        }
    }

    @JvmStatic
    fun compatible(from: Budget, to: Budget): Boolean {
        if (from.id == to.id) return false
        if (from.kind != to.kind) return false
        if (from.periodType != to.periodType) return false
        val samePeriod = if (PERIOD_WEEK == from.periodType || PERIOD_CUSTOM == from.periodType) {
            from.startDate == to.startDate && from.endDate == to.endDate
        } else {
            from.month == to.month
        }
        if (!samePeriod) return false
        return disjointScope(from.category, to.category) || disjointScope(from.account, to.account)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun transfer(context: Context, expectedFrom: Budget, expectedTo: Budget, value: String?) {
        val amount = money(value)
        if (amount.signum() <= 0) throw IllegalArgumentException("转移金额须大于零")
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val from = read(db, expectedFrom.id)
                val to = read(db, expectedTo.id)
                if (from.revision != expectedFrom.revision || to.revision != expectedTo.revision) {
                    throw IllegalStateException("预算已变化，请重新核对")
                }
                if (!compatible(from, to)) {
                    throw IllegalArgumentException("仅可在同周期同方向且范围不重叠的预算间转移")
                }
                if (amount > from.transferable()) {
                    throw IllegalArgumentException("可转移额度不足，当前可转 ${from.transferable().toPlainString()}")
                }
                val audit = ContentValues().apply {
                    put("id", UUID.randomUUID().toString())
                    put("month", from.month)
                    put("from_id", from.id)
                    put("to_id", to.id)
                    put("amount", amount.toPlainString())
                    put("created_at", System.currentTimeMillis())
                }
                db.insertOrThrow("budget_transfers", null, audit)
                for (budget in arrayOf(from, to)) {
                    val changed = ContentValues().apply {
                        put("revision", budget.revision + 1)
                    }
                    if (db.update(
                            "budget_definitions",
                            changed,
                            "id=? AND revision=?",
                            arrayOf(budget.id, budget.revision.toString())
                        ) != 1
                    ) {
                        throw IllegalStateException("预算已变化")
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }
}
