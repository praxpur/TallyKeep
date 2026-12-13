package cn.localledger.app

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.PriorityQueue

/** Pure account-side ledger under an explicitly selected allocation policy, not bank data. */
object CreditStatementEngine {
    const val OPENING_BILLED = "opening:billed"
    const val OPENING_UNBILLED = "opening:unbilled"
    private val ZERO = BigDecimal("0.00")
    private val MAX = BigDecimal("9999999999999.99")

    enum class Kind { CHARGE, CREDIT, EXPENSE_REFUND, INCOME_REFUND, STATEMENT_REFINANCE }

    class Opening(
        @JvmField val anchor: Instant,
        billedUnpaid: BigDecimal,
        unbilled: BigDecimal,
        overpayment: BigDecimal
    ) {
        @JvmField val billedUnpaid: BigDecimal = money(billedUnpaid, false)
        @JvmField val unbilled: BigDecimal = money(unbilled, false)
        @JvmField val overpayment: BigDecimal = money(overpayment, false)

        init {
            if (anchor.toEpochMilli() <= 0) throw bad("期初时间无效")
        }
    }

    class Policy(
        @JvmField val billingDay: Int,
        @JvmField val statementDayInCurrentCycle: Boolean,
        @JvmField val repayMode: String,
        @JvmField val repayValue: Int,
        @JvmField val zone: ZoneId
    ) {
        init {
            CreditCycleDates.forDate(LocalDate.of(2024, 1, 15), billingDay, statementDayInCurrentCycle, repayMode, repayValue, zone)
        }

        fun cycle(at: Instant): CreditCycleDates.Cycle =
            CreditCycleDates.forDate(at, billingDay, statementDayInCurrentCycle, repayMode, repayValue, zone)
    }

    class Event(
        @JvmField val id: String,
        @JvmField val at: Instant,
        @JvmField val kind: Kind,
        amount: BigDecimal,
        reference: String?
    ) {
        @JvmField val amount: BigDecimal
        @JvmField val reference: String = reference ?: ""

        init {
            if (id.trim().isEmpty() || id.length > 200 || id.startsWith("opening:")) {
                throw bad("事件标识无效")
            }
            this.amount = money(amount, true)
        }
    }

    class Bucket internal constructor(s: State) {
        @JvmField val id: String = s.id
        @JvmField val statementDate: LocalDate? = s.cycle?.statementDate
        @JvmField val repaymentDate: LocalDate? = s.cycle?.repaymentDate
        @JvmField val issued: BigDecimal? = if (s.grossKnown) s.gross else null
        @JvmField val remaining: BigDecimal = s.remaining
        @JvmField val closed: Boolean = s.closed
        @JvmField val grossKnown: Boolean = s.grossKnown
    }

    class Result internal constructor(
        states: Collection<State>,
        @JvmField val overpayment: BigDecimal,
        @JvmField val expectedBalance: BigDecimal
    ) {
        @JvmField val buckets: List<Bucket>
        @JvmField val debtTotal: BigDecimal
        @JvmField val balanceReconcilable: Boolean = true

        init {
            val result = ArrayList<Bucket>()
            var debt = ZERO
            for (s in states) {
                result.add(Bucket(s))
                debt = debt.add(s.remaining)
            }
            buckets = Collections.unmodifiableList(result)
            debtTotal = debt
        }
    }

    internal class State(
        val id: String,
        val cycle: CreditCycleDates.Cycle?,
        val grossKnown: Boolean,
        var gross: BigDecimal,
        var remaining: BigDecimal,
        var closed: Boolean
    ) {
        var revision: Long = 0
    }

    private class Origin(val bucket: State, val amount: BigDecimal) {
        var refunded: BigDecimal = ZERO
    }

    private class Allocation(val bucket: State?, var amount: BigDecimal, var revision: Long)

    private class Credit(val amount: BigDecimal) {
        var refunded: BigDecimal = ZERO
        val allocations = ArrayList<Allocation>()
    }

    private class Engine(opening: Opening, val policy: Policy) {
        val states = LinkedHashMap<String, State>()
        val origins = HashMap<String, Origin>()
        val credits = HashMap<String, Credit>()
        var pool: BigDecimal = opening.overpayment
        var expected: BigDecimal = money(pool.subtract(opening.billedUnpaid).subtract(opening.unbilled), false, true)
        var poolRevision: Long = 0

        init {
            val billed = State(OPENING_BILLED, null, false, ZERO, opening.billedUnpaid, true)
            states[billed.id] = billed
            val current = policy.cycle(opening.anchor)
            val unbilled = State(key(current), current, false, opening.unbilled, opening.unbilled, false)
            states[unbilled.id] = unbilled
            origins[OPENING_BILLED] = Origin(billed, opening.billedUnpaid)
            origins[OPENING_UNBILLED] = Origin(unbilled, opening.unbilled)
            applyPool()
            verify()
        }

        fun bucket(at: Instant): State {
            val cycle = policy.cycle(at)
            val id = key(cycle)
            return states.getOrPut(id) { State(id, cycle, true, ZERO, ZERO, false) }
        }

        fun ordered(): List<State> {
            val ordered = ArrayList(states.values)
            ordered.sortWith { a, b ->
                when {
                    a.cycle == null && b.cycle == null -> 0
                    a.cycle == null -> -1
                    b.cycle == null -> 1
                    else -> a.cycle.endExclusive.compareTo(b.cycle.endExclusive)
                }
            }
            return ordered
        }

        fun close(at: Instant) {
            for (state in states.values) {
                if (state.cycle != null && !at.isBefore(Instant.ofEpochMilli(state.cycle.endMillis()))) {
                    state.closed = true
                }
            }
        }

        fun applyPool() {
            for (state in ordered()) {
                if (pool.signum() == 0) break
                val applied = pool.min(state.remaining)
                if (applied.signum() > 0) {
                    state.remaining = state.remaining.subtract(applied)
                    state.revision++
                    pool = pool.subtract(applied)
                    poolRevision++
                }
            }
        }

        fun charge(event: Event) {
            val state = bucket(event.at)
            if (state.closed) throw bad("不能向已关闭账期新增消费")
            state.gross = money(state.gross.add(event.amount), false)
            state.remaining = money(state.remaining.add(event.amount), false)
            state.revision++
            origins[event.id] = Origin(state, event.amount)
            applyPool()
            expected = money(expected.subtract(event.amount), false, true)
        }

        fun credit(event: Event) {
            val credit = Credit(event.amount)
            var left = event.amount
            for (state in ordered()) {
                if (left.signum() == 0) break
                val applied = left.min(state.remaining)
                if (applied.signum() > 0) {
                    state.remaining = state.remaining.subtract(applied)
                    state.revision++
                    credit.allocations.add(Allocation(state, applied, state.revision))
                    left = left.subtract(applied)
                }
            }
            if (left.signum() > 0) {
                pool = money(pool.add(left), false)
                poolRevision++
                credit.allocations.add(Allocation(null, left, poolRevision))
            }
            credits[event.id] = credit
            expected = money(expected.add(event.amount), false, true)
        }

        /** Debt rescheduling offsets one chosen closed statement; it is neither income nor repayment. */
        fun refinance(event: Event) {
            val state = states[event.reference] ?: throw bad("账单分期引用的账期不存在")
            if (!state.closed) throw bad("只有已出账的账期可以申请账单分期")
            if (event.amount > state.remaining) throw bad("账单分期金额超过该期剩余欠款")
            state.remaining = state.remaining.subtract(event.amount)
            state.revision++
            expected = money(expected.add(event.amount), false, true)
        }

        fun expenseRefund(event: Event) {
            val origin = origins[event.reference] ?: throw bad("退款原消费缺失或未明确期初归属")
            if (origin.refunded.add(event.amount) > origin.amount) throw bad("退款超过原消费剩余额度")
            val state = origin.bucket
            if (!state.closed) {
                if (state.gross < event.amount) throw bad("期初净额不足以证明可退款本金")
                state.gross = state.gross.subtract(event.amount)
            }
            val paid = event.amount.min(state.remaining)
            state.remaining = state.remaining.subtract(paid)
            state.revision++
            val excess = event.amount.subtract(paid)
            if (excess.signum() > 0) {
                pool = money(pool.add(excess), false)
                poolRevision++
                applyPool()
            }
            origin.refunded = origin.refunded.add(event.amount)
            expected = money(expected.add(event.amount), false, true)
        }

        fun incomeRefund(event: Event) {
            val credit = credits[event.reference] ?: throw bad("收入退款缺少可追踪的原收入")
            if (credit.refunded.add(event.amount) > credit.amount) throw bad("退款超过原收入剩余额度")
            var left = event.amount
            val selected = ArrayList<Allocation>()
            var i = credit.allocations.size - 1
            while (i >= 0 && left.signum() > 0) {
                val a = credit.allocations[i]
                i--
                if (a.amount.signum() == 0) continue
                val current = a.bucket?.revision ?: poolRevision
                if (current != a.revision) throw bad("原收入分配已受后续交易影响，需人工复核")
                selected.add(a)
                left = left.subtract(left.min(a.amount))
            }
            if (left.signum() != 0) throw bad("收入分配记录不完整")
            left = event.amount
            for (a in selected) {
                val undo = left.min(a.amount)
                if (a.bucket == null) {
                    if (pool < undo) throw bad("原收入溢缴已被使用")
                    pool = pool.subtract(undo)
                    poolRevision++
                    a.revision = poolRevision
                } else {
                    a.bucket.remaining = money(a.bucket.remaining.add(undo), false)
                    a.bucket.revision++
                    a.revision = a.bucket.revision
                }
                a.amount = a.amount.subtract(undo)
                left = left.subtract(undo)
            }
            credit.refunded = credit.refunded.add(event.amount)
            expected = money(expected.subtract(event.amount), false, true)
            applyPool()
        }

        fun verify() {
            var debt = ZERO
            for (state in states.values) {
                money(state.remaining, false)
                money(state.gross, false)
                debt = money(debt.add(state.remaining), false)
            }
            if (pool.subtract(debt).compareTo(expected) != 0) {
                throw IllegalStateException("信用余额守恒检查失败")
            }
        }
    }

    @JvmStatic
    fun evaluate(opening: Opening, policy: Policy, input: List<Event>, asOf: Instant): Result {
        if (asOf.isBefore(opening.anchor)) throw bad("核对时刻早于期初")
        val events = ArrayList(input)
        events.sortWith(compareBy<Event> { it.at }.thenBy { it.id })
        val ids = HashSet<String>()
        for (event in events) {
            if (!ids.add(event.id)) throw bad("事件标识重复")
            if (!event.at.isAfter(opening.anchor) || event.at.isAfter(asOf)) {
                throw bad("交易须位于期初之后及核对时刻之前")
            }
            if ((event.kind == Kind.CHARGE || event.kind == Kind.CREDIT) && event.reference.isNotEmpty()) {
                throw bad("普通消费或收入不能携带退款关联")
            }
            if ((event.kind == Kind.EXPENSE_REFUND || event.kind == Kind.INCOME_REFUND) && event.reference.isEmpty()) {
                throw bad("退款缺少原单关联")
            }
            if (event.kind == Kind.STATEMENT_REFINANCE && event.reference.isEmpty()) {
                throw bad("账单分期缺少指定的已出账账期")
            }
        }
        val orderedEvents = dependencyOrder(events)
        val engine = Engine(opening, policy)
        for (event in orderedEvents) {
            engine.close(event.at)
            when (event.kind) {
                Kind.CHARGE -> engine.charge(event)
                Kind.CREDIT -> engine.credit(event)
                Kind.EXPENSE_REFUND -> engine.expenseRefund(event)
                Kind.INCOME_REFUND -> engine.incomeRefund(event)
                Kind.STATEMENT_REFINANCE -> engine.refinance(event)
            }
            engine.verify()
        }
        engine.close(asOf)
        return Result(engine.ordered(), engine.pool, engine.expected)
    }

    /** At a shared timestamp, debt rescheduling precedes charges; refund parents still precede children. */
    private fun dependencyOrder(sorted: List<Event>): List<Event> {
        val result = ArrayList<Event>()
        var start = 0
        while (start < sorted.size) {
            var end = start + 1
            while (end < sorted.size && sorted[end].at == sorted[start].at) end++
            val group = HashMap<String, Event>()
            for (i in start until end) group[sorted[i].id] = sorted[i]
            val degrees = HashMap<String, Int>()
            val children = HashMap<String, MutableList<Event>>()
            val ready = PriorityQueue<Event>(
                compareBy<Event> { if (it.kind == Kind.STATEMENT_REFINANCE) 0 else 1 }.thenBy { it.id }
            )
            for (i in start until end) {
                val event = sorted[i]
                val dependency = (event.kind == Kind.EXPENSE_REFUND || event.kind == Kind.INCOME_REFUND) &&
                    event.reference.isNotEmpty() && group.containsKey(event.reference)
                degrees[event.id] = if (dependency) 1 else 0
                if (dependency) {
                    children.getOrPut(event.reference) { ArrayList() }.add(event)
                } else {
                    ready.add(event)
                }
            }
            var written = 0
            while (ready.isNotEmpty()) {
                val event = ready.remove()
                result.add(event)
                written++
                for (child in children[event.id].orEmpty()) {
                    val remaining = degrees[child.id]!! - 1
                    degrees[child.id] = remaining
                    if (remaining == 0) ready.add(child)
                }
            }
            if (written != end - start) throw bad("同一时间的退款关联存在循环")
            start = end
        }
        return result
    }

    private fun key(cycle: CreditCycleDates.Cycle): String = "statement:${cycle.statementDate}"

    private fun money(value: BigDecimal?, positive: Boolean): BigDecimal = money(value, positive, false)

    private fun money(value: BigDecimal?, positive: Boolean, signed: Boolean): BigDecimal {
        if (value == null || value.scale() > 2 || value.abs() > MAX ||
            (!signed && value.signum() < 0) || (positive && value.signum() <= 0)
        ) {
            throw bad("信用金额无效、超过范围或超过两位小数")
        }
        return value.setScale(2)
    }

    private fun bad(message: String) = IllegalArgumentException(message)
}
