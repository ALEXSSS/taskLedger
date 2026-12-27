package ledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Collections

class LedgerConfig(
    /** Null: the ledger has no last day. */
    val lastDay: Int? = null,
    /** Interest is credited at the end of every period of this many days. */
    val interestPeriodDays: Int = 6,
    overdraftFee: Map<Currency, Money> = mapOf(Currency.AED to aed("25.00")),
    val dailyRate: BigDecimal = BigDecimal("0.0004"),
) {
    /** A currency that is not listed has no fee. */
    val overdraftFee: Map<Currency, Money> = overdraftFee.toMap()

    init {
        require(lastDay == null || lastDay >= 1) { "the window has at least one day" }
        require(interestPeriodDays >= 1) { "an interest period has at least one day" }
        require(overdraftFee.all { (currency, fee) -> fee.currency == currency && fee.isPositive }) {
            "an overdraft fee is a positive amount in its own currency"
        }
        require(dailyRate.signum() >= 0) { "the daily rate is not negative" }
    }
}

/**
 * Keeps two lists that only grow: the event log (what arrived and what was decided) and the journal (the
 * postings). Everything else is computed from them: balances, holds, authorization states, past reports.
 */
class Ledger(accounts: List<Account>, val config: LedgerConfig = LedgerConfig()) {

    val accounts: List<Account> = accounts.toList()
    private val accountsById = accounts.associateBy { it.id }

    private val eventLog = mutableListOf<EventRecord>()
    private val journal = mutableListOf<Entry>()

    /** Read-only views: nobody outside can change the lists. */
    val events: List<EventRecord> = Collections.unmodifiableList(eventLog)
    val entries: List<Entry> = Collections.unmodifiableList(journal)

    /** The day being processed. */
    var today: Int = 1
        private set

    init {
        require(accountsById.size == accounts.size) { "account ids must be unique" }
    }

    // ---------------------------------------------------------------- events

    /** A malformed event is rejected and closes no day. Any other event first closes the days before its booked day. */
    fun submit(event: Event): EventRecord {
        val problem = problemWith(event)
        if (problem != null) return record(event, rejected(problem))
        closeThrough(event.bookedDay - 1)
        val late = event.bookedDay < today
        val warning = if (late) "late arrival: booked Day ${event.bookedDay}, received on Day $today" else null
        return record(event, decide(account(event.accountId), event), warning)
    }

    private fun record(event: Event, decision: Decision, warning: String? = null): EventRecord {
        val record = EventRecord(eventLog.size + 1, event, today, decision.outcome, decision.detail, warning)
        eventLog += record
        return record
    }

    /** What makes the event malformed, or null if nothing does. */
    private fun problemWith(event: Event): String? {
        val window = if (config.lastDay == null) "the window from Day 1 on" else "the Day 1..${config.lastDay} window"
        val account = accountsById[event.accountId]
        val amount = event.amount
        return when {
            !inWindow(today) -> "$window is closed"
            eventLog.any { it.event.id == event.id } -> "duplicate event id ${event.id}"
            account == null -> "unknown account ${event.accountId}"
            !inWindow(event.bookedDay) -> "booked day ${event.bookedDay} is outside $window"
            event.valueDate < 1 -> "value date Day ${event.valueDate} is outside $window"
            event.valueDate > event.bookedDay ->
                "value date Day ${event.valueDate} is after the booked day, Day ${event.bookedDay}; " +
                    "forward value dates are not supported"
            amount != null && amount.currency != account.currency ->
                "the amount is in ${amount.currency}, the account in ${account.currency}"
            amount != null && !amount.isPositive -> "the amount must be positive"
            event is Credit && event.instalments < 1 -> "a credit has at least one instalment"
            event is Credit && event.amount.minor < event.instalments ->
                "${event.amount} is too small to split into ${event.instalments} instalments"
            else -> null
        }
    }

    /** Every check comes before the first posting, so a rejected event posts nothing. */
    private fun decide(account: Account, event: Event): Decision = when (event) {
        is Credit -> credit(account, event)
        is Debit -> debit(account, event)
        is Authorization -> authorize(account, event)
        is Settlement -> settle(account, event)
        is Reversal -> reverse(account, event)
    }

    private fun credit(account: Account, event: Credit): Decision {
        val parts = event.amount.split(event.instalments)
        parts.forEach { post(account, EntryKind.CREDIT, it, event.valueDate, event.id) }
        val total = event.amount.format()
        val what = if (parts.size == 1) "credited $total" else
            "credited as ${parts.size} instalments: ${parts.joinToString(" + ") { it.format() }} = $total"
        return posted(event, what)
    }

    /** The balance is not checked: an account may go below zero. */
    private fun debit(account: Account, event: Debit): Decision {
        post(account, EntryKind.DEBIT, -event.amount, event.valueDate, event.id)
        return posted(event, "debited ${event.amount.format()}")
    }

    private fun authorize(account: Account, event: Authorization): Decision {
        val authorizations = authorizations()
        if (authorizations.any { it.authId == event.authId }) {
            return rejected("authorization id ${event.authId} is already on record")
        }
        val balance = ledgerBalance(account.id)
        val holds = authorizations.holdsOf(account)
        val remaining = balance - holds - event.amount
        val calculation = "ledger ${balance.format()} - holds ${holds.format()} - this hold ${event.amount.format()}" +
            " = ${remaining.format()}"
        return if (remaining.isNegative) Decision(Outcome.DECLINED, "$calculation, below zero")
        else Decision(Outcome.APPROVED, "$calculation, not below zero")
    }

    /** The balance is not checked: the money was put on hold when the authorization was approved. */
    private fun settle(account: Account, event: Settlement): Decision {
        val authId = event.authId
        val authorization = authorizations().find { it.authId == authId }
            ?: return rejected("no authorization $authId on record; nothing is posted and the funds stay in the account")
        val problem = when {
            authorization.accountId != account.id -> "authorization $authId belongs to another account"
            authorization.state == AuthState.DECLINED -> "authorization $authId was declined; there is no hold to settle"
            authorization.state == AuthState.SETTLED -> "authorization $authId is already settled"
            event.amount > authorization.amount ->
                "settlement of ${event.amount.format()} exceeds the hold of ${authorization.amount.format()}"
            event.valueDate < authorization.decidedOn ->
                "a settlement valued Day ${event.valueDate} would take effect before its authorization, " +
                    "which was approved on Day ${authorization.decidedOn}"
            else -> null
        }
        if (problem != null) return rejected(problem)

        post(account, EntryKind.SETTLEMENT, -event.amount, event.valueDate, event.id)
        val released = authorization.amount - event.amount
        return posted(
            event,
            "settled ${event.amount.format()} against the hold of ${authorization.amount.format()}; " +
                "${released.format()} released",
        )
    }

    private fun reverse(account: Account, event: Reversal): Decision {
        val targetId = event.reversesEventId
        val target = eventLog.find { it.event.id == targetId } ?: return rejected("no event $targetId to reverse")
        val problem = when {
            target.outcome != Outcome.POSTED ->
                "event $targetId was ${target.outcome.name.lowercase()}; there is nothing to reverse"
            target.event !is Credit && target.event !is Debit -> "only a credit or a debit can be reversed"
            target.event.accountId != account.id -> "event $targetId belongs to another account"
            eventLog.any { it.outcome == Outcome.POSTED && (it.event as? Reversal)?.reversesEventId == targetId } ->
                "event $targetId has already been reversed"
            event.valueDate != target.event.valueDate ->
                "a reversal must carry the value date of the entry it reverses, Day ${target.event.valueDate}, " +
                    "not Day ${event.valueDate}"
            else -> null
        }
        if (problem != null) return rejected(problem)

        val originals = journal.filter { it.sourceEventId == targetId }
        originals.forEach {
            post(account, EntryKind.REVERSAL, -it.amount, it.valueDate, event.id, reversesSeq = it.seq)
        }
        val reversed = originals.map { -it.amount }.total(account.currency)
        return posted(event, "reversed $targetId: ${reversed.signed()}")
    }

    private fun posted(event: Event, what: String): Decision =
        Decision(Outcome.POSTED, if (event.valueDate < today) "$what, back-valued to Day ${event.valueDate}" else what)

    private fun rejected(reason: String): Decision = Decision(Outcome.REJECTED, reason)

    /** The only place that writes to the journal. */
    private fun post(
        account: Account,
        kind: EntryKind,
        amount: Money,
        valueDate: Int,
        sourceEventId: String? = null,
        reversesSeq: Int? = null,
        closingWithoutFee: Money? = null,
    ) {
        val seq = journal.size + 1
        journal += Entry(seq, account.id, kind, amount, valueDate, today, sourceEventId, reversesSeq, closingWithoutFee)
    }

    // ------------------------------------------------------------ end of day

    /** Posts the fee and interest entries that are needed and moves to the next day. */
    fun closeDay() {
        check(inWindow(today)) { "every day of the window is already closed" }
        accounts.forEach { reviewDays(it) }
        today++
    }

    /** Closes every open day up to and including [day]. */
    fun closeThrough(day: Int) {
        while (today <= day && inWindow(today)) closeDay()
    }

    private fun inWindow(day: Int): Boolean = day >= 1 && (config.lastDay == null || day <= config.lastDay)

    /**
     * Goes through the days that today's entries can have changed, oldest first, because a fee or an interest
     * entry changes the balance of every later day. Interest comes before the fee of the same day: it is part of
     * that day's closing balance and may keep it out of overdraft.
     */
    private fun reviewDays(account: Account) {
        for (day in firstDayToReview(account)..today) {
            if (day % config.interestPeriodDays == 0) reviewInterest(account, day)
            reviewFee(account, day)
        }
    }

    /** The earliest value date among today's entries. The days before it cannot have changed. */
    private fun firstDayToReview(account: Account): Int =
        journal.filter { it.accountId == account.id && it.postedOn == today }.minOfOrNull { it.valueDate } ?: today

    /**
     * Charges a day that closes below zero, and gives the fee back if the day no longer does. The day's own fee
     * is left out of the balance; otherwise the fee alone could keep the day below zero.
     */
    private fun reviewFee(account: Account, day: Int) {
        val fee = config.overdraftFee[account.currency] ?: return
        val ownFee = netFee(account.id, day)
        val charged = !ownFee.isZero
        val closing = closingBalance(account.id, day) - ownFee
        if (closing.isNegative && !charged) {
            post(account, EntryKind.FEE, -fee, day, closingWithoutFee = closing)
        } else if (!closing.isNegative && charged) {
            val entry = journal.last { it.accountId == account.id && it.kind == EntryKind.FEE && it.valueDate == day }
            post(
                account, EntryKind.FEE_REVERSAL, -entry.amount, day,
                reversesSeq = entry.seq, closingWithoutFee = closing,
            )
        }
    }

    /**
     * Posts what the period ending on [creditDay] has earned minus what was already credited for it. On the
     * evening of that day this is the whole amount; later it is a correction.
     */
    private fun reviewInterest(account: Account, creditDay: Int) {
        val earned = dailyAccruals(account.id, creditDay).takeLast(config.interestPeriodDays).total(account.currency)
        val credited = sum(account.id) { it.kind.isInterest && it.valueDate == creditDay }
        if (earned != credited) {
            val kind = if (creditDay == today) EntryKind.INTEREST else EntryKind.INTEREST_CORRECTION
            post(account, kind, earned - credited, creditDay)
        }
    }

    // --------------------------------------------------------------- queries

    // asOf = 5 asks what was known on the evening of Day 5: what was posted or received later is left out.

    /** The sum of all entries valued on or before [day]. */
    fun closingBalance(accountId: String, day: Int): Money = sum(accountId) { it.valueDate <= day }

    /** The closing balances of Day 1 to [upToDay]. */
    fun closingBalances(accountId: String, upToDay: Int, asOf: Int = today): List<Money> =
        sumPerDay(accountId, upToDay, asOf) { true }.runningReduce { balance, change -> balance + change }

    fun ledgerBalance(accountId: String): Money = closingBalance(accountId, today)

    fun activeHolds(accountId: String, asOf: Int = today): Money = authorizations(asOf).holdsOf(account(accountId))

    fun availableBalance(accountId: String): Money = ledgerBalance(accountId) - activeHolds(accountId)

    /** The fee entries of [day] added up: a negative amount while the day is charged, otherwise zero. */
    fun netFee(accountId: String, day: Int): Money = sum(accountId) { it.kind.isFee && it.valueDate == day }

    /**
     * The interest of each of Day 1 to [upToDay]. The running total is rounded, not each day, and a day gets the
     * difference between two rounded totals, so the days always add up to the total. In fils, for the brief's stream:
     * exact totals 10, 20, 46, 64.6, 83.2, 101.8; rounded 10, 20, 46, 65, 83, 102; days 10, 10, 26, 19, 18, 19.
     */
    fun dailyAccruals(accountId: String, upToDay: Int, asOf: Int = today): List<Money> {
        // A day earns on its balance without the interest and the fee of that same day.
        val ownEntries = sumPerDay(accountId, upToDay, asOf) { it.sourceEventId == null }
        val earningBalances =
            closingBalances(accountId, upToDay, asOf).zip(ownEntries) { closing, own -> closing - own }
        val exactTotals = earningBalances.runningFold(BigDecimal.ZERO) { total, balance ->
            if (balance.isPositive) total + BigDecimal(balance.minor) * config.dailyRate else total
        }
        val roundedTotals = exactTotals.map { it.setScale(0, RoundingMode.HALF_EVEN).longValueExact() }
        return roundedTotals.zipWithNext { before, now -> Money(now - before, account(accountId).currency) }
    }

    /** Every authorization that got an answer, with its state. */
    fun authorizations(asOf: Int = today): List<AuthView> {
        val records = eventLog.filter { it.receivedOn <= asOf }
        val settlements = records.filter { it.outcome == Outcome.POSTED }
            .mapNotNull { it.event as? Settlement }.associateBy { it.authId }
        return records.filter { it.event is Authorization && it.outcome != Outcome.REJECTED }.map { record ->
            val request = record.event as Authorization
            val settlement = settlements[request.authId]
            val state = when {
                record.outcome == Outcome.DECLINED -> AuthState.DECLINED
                settlement != null -> AuthState.SETTLED
                else -> AuthState.APPROVED
            }
            AuthView(request.authId, request.accountId, state, request.amount, settlement?.amount, record.receivedOn)
        }
    }

    private fun List<AuthView>.holdsOf(account: Account): Money =
        filter { it.accountId == account.id && it.state == AuthState.APPROVED }
            .map { it.amount }.total(account.currency)

    private fun sum(accountId: String, counted: (Entry) -> Boolean): Money =
        journal.filter { it.accountId == accountId && counted(it) }.map { it.amount }.total(account(accountId).currency)

    /** What the counted entries add up to on each of Day 1 to [upToDay], in one pass over the journal. */
    private fun sumPerDay(accountId: String, upToDay: Int, asOf: Int, counted: (Entry) -> Boolean): List<Money> {
        val currency = account(accountId).currency
        val byDay = journal.filter { it.accountId == accountId && it.postedOn <= asOf && counted(it) }
            .groupBy { it.valueDate }
        return (1..upToDay).map { day -> byDay[day].orEmpty().map { it.amount }.total(currency) }
    }

    private fun account(accountId: String): Account =
        requireNotNull(accountsById[accountId]) { "unknown account $accountId" }
}

private class Decision(val outcome: Outcome, val detail: String)
