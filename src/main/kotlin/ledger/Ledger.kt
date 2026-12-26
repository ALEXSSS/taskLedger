package ledger

import java.util.Collections

/** The parameters of the exercise, kept in one place so that tests can vary them. */
class LedgerConfig(
    /** The replay window is Day 1..[lastDay]. */
    val lastDay: Int = 6,
    overdraftFee: Map<Currency, Money> = mapOf(Currency.AED to aed("25.00")),
    /** The daily interest rate as an exact fraction: 4 / 10,000 = 0.04 %. */
    val dailyRateNumerator: Long = 4,
    val dailyRateDenominator: Long = 10_000,
) {
    /** The overdraft fee per currency, as a copy of its own. The brief defines it for AED only. */
    val overdraftFee: Map<Currency, Money> = Collections.unmodifiableMap(LinkedHashMap(overdraftFee))

    init {
        require(lastDay >= 1) { "the window has at least one day" }
        // A fee of zero would be assessed again at every run, because a fee of zero never "stands".
        require(this.overdraftFee.all { (currency, fee) -> fee.currency == currency && fee.isPositive }) {
            "an overdraft fee is a positive amount in the currency it is defined for"
        }
        require(dailyRateNumerator >= 0 && dailyRateDenominator > 0) {
            "the daily rate is a fraction that is not negative"
        }
    }
}

/**
 * The ledger core.
 *
 * The only state it keeps is append-only lists: the event log (everything that arrived, with the
 * decision taken), the journal (the postings) and the end-of-day reports. Balances are computed from
 * the journal and authorization states from the event log whenever they are asked for, so there is
 * no second copy of the truth that could drift.
 */
class Ledger(accounts: List<Account>, val config: LedgerConfig = LedgerConfig()) {

    /** The accounts this ledger keeps, in the order given. Fixed for the life of the ledger. */
    val accounts: List<Account> = accounts.frozen()

    private val accountsById: Map<String, Account> = accounts.associateBy { it.id }
    private val eventLog = mutableListOf<EventRecord>()
    private val journal = mutableListOf<Entry>()
    private val dayReports = mutableListOf<DayReport>()

    init {
        require(accountsById.size == accounts.size) { "account ids must be unique" }
    }

    /** Read-only views: callers can look, only the ledger can append. */
    val events: List<EventRecord> = Collections.unmodifiableList(eventLog)
    val entries: List<Entry> = Collections.unmodifiableList(journal)

    /** What each end-of-day run saw and did, in the order the days were closed. */
    val reports: List<DayReport> = Collections.unmodifiableList(dayReports)

    /** The day being processed. It becomes `lastDay + 1` once every day of the window is closed. */
    var today: Int = 1
        private set

    // ------------------------------------------------------------------ intake

    /**
     * Takes one event, in stream order, in three steps:
     *
     *  1. is it well formed? If not, it is recorded as rejected and nothing else happens;
     *  2. a well-formed event booked on a later day closes the days before it;
     *  3. the ledger decides: post it, approve or decline it, or reject it for what the books say.
     *
     * Whatever the outcome, the event and the decision are appended to the event log.
     */
    fun submit(event: Event): EventRecord {
        val warnings = mutableListOf<String>()
        val decision = try {
            val account = wellFormed(event)
            advanceTo(event.bookedDay)
            if (event.bookedDay < today) {
                warnings += "late arrival: booked Day ${event.bookedDay}, received on Day $today"
            }
            decide(account, event)
        } catch (rejected: Rejected) {
            Decision(Outcome.REJECTED, rejected.reason)
        }
        val record = EventRecord(eventLog.size + 1, event, today, decision.outcome, decision.detail, warnings.frozen())
        eventLog += record
        return record
    }

    /**
     * Ends the day being processed. In this order: the fee run; the interest accruals on the balances
     * the fee run leaves behind; and, on the last day only, the capitalisation of those accruals
     * followed by one more look at the fees, because the interest credit is valued that day and so
     * belongs to its closing balance. It records what it saw and did as a [DayReport], then moves
     * the clock to the next day.
     */
    fun closeDay(): DayReport {
        check(today <= config.lastDay) { "every day of the window is already closed" }
        val day = today
        val received = eventLog.filter { it.receivedOn == day }
        val errors = mutableListOf<String>()
        for (record in received) {
            if (record.outcome == Outcome.REJECTED) errors += "${record.event.id} rejected: ${record.detail}"
            record.warnings.forEach { errors += "${record.event.id} warning: $it" }
        }
        val previous = dayReports.lastOrNull()
        val accountDays = accounts.map { account ->
            val before = previous?.accounts?.single { it.accountId == account.id }
            val closingBeforeFees = closingBalance(account.id, day)
            val feeEntries = runFees(account, day)
            // The figure each of those decisions was taken on, read now, before interest can move it.
            val feeBasis = feeEntries.map { closingBalance(account.id, it.valueDate) - netFee(account.id, it.valueDate) }
            val closingAfterFees = closingBalance(account.id, day)
            val accruals = interestSchedule(account.id, day)
            val capitalised = if (day == config.lastDay) capitalise(account, accruals) else null
            val feesAfterInterest = if (capitalised != null) runFees(account, day) else emptyList()
            val closings = (1..day).map { closingBalance(account.id, it) }
            // Where no fee is defined for the currency, an overdrawn day is reported instead of charged:
            // once, when the day becomes overdrawn, with the figure it ends this run on.
            val feeDefined = account.currency in config.overdraftFee
            val uncharged = if (feeDefined) emptyList() else (1..day).filter { closings[it - 1].isNegative }
            for (overdrawn in uncharged - before?.uncharged.orEmpty().toSet()) {
                errors += "${account.id}: Day $overdrawn closes at ${closings[overdrawn - 1].format()} but no overdraft fee " +
                    "is defined for ${account.currency}; none assessed"
            }
            AccountDay(
                accountId = account.id,
                currency = account.currency,
                closingBeforeFees = closingBeforeFees,
                feeEntries = feeEntries.frozen(),
                feeBasis = feeBasis.frozen(),
                closingAfterFees = closingAfterFees,
                accruals = accruals.frozen(),
                accrualsRestated = restatements(before?.accruals.orEmpty(), accruals),
                capitalised = capitalised,
                feesAfterInterest = feesAfterInterest.frozen(),
                closing = closings.last(),
                activeHolds = activeHolds(account.id),
                available = availableBalance(account.id),
                closings = closings.frozen(),
                restated = restatements(before?.closings.orEmpty(), closings),
                uncharged = uncharged.frozen(),
            )
        }
        val known = authorizations()
        val unmatched = eventLog.filter { record ->
            val settlement = record.event as? Settlement
            settlement != null && record.outcome == Outcome.REJECTED && known.none { it.authId == settlement.authId }
        }
        val report = DayReport(day, received.frozen(), accountDays.frozen(), known.frozen(), unmatched.frozen(), errors.frozen())
        dayReports += report
        today = day + 1
        return report
    }

    fun closeRemainingDays() {
        while (today <= config.lastDay) closeDay()
    }

    private fun advanceTo(day: Int) {
        while (today < day && today <= config.lastDay) closeDay()
    }

    /** The days whose figure is no longer what the previous end-of-day run reported for them. */
    private fun restatements(reported: List<Money>, now: List<Money>): List<Restatement> =
        reported.mapIndexedNotNull { index, was ->
            if (was == now[index]) null else Restatement(index + 1, was, now[index])
        }.frozen()

    // ------------------------------------------------------------- end of day

    /**
     * The overdraft fee run. It looks at every day up to today, oldest first, because a back-valued
     * entry may have changed a day that was closed long ago.
     *
     * For each day the question is: leaving that day's own fee aside, is the closing balance negative?
     *  - negative and no fee stands against the day: assess the fee, value-dated to that day;
     *  - not negative but a fee still stands: its reason is gone, so post a compensating reversal.
     *
     * Either posting moves the closing balance of every later day, which is why the days are walked
     * in order. At most one fee stands against a day, so running this again changes nothing.
     *
     * A currency with no fee defined is never charged; [closeDay] reports its overdrawn days instead.
     */
    private fun runFees(account: Account, upToDay: Int): List<Entry> {
        val fee = config.overdraftFee[account.currency] ?: return emptyList()
        val posted = mutableListOf<Entry>()
        for (day in 1..upToDay) {
            val standingFee = netFee(account.id, day)
            val closingBeforeFee = closingBalance(account.id, day) - standingFee
            if (closingBeforeFee.isNegative && standingFee.isZero) {
                posted += post(account, EntryKind.FEE, -fee, day, sourceEventId = null)
            } else if (!closingBeforeFee.isNegative && !standingFee.isZero) {
                val assessed = journal.last { it.accountId == account.id && it.kind == EntryKind.FEE && it.valueDate == day }
                posted += post(account, EntryKind.FEE_REVERSAL, -standingFee, day, sourceEventId = null, reversesSeq = assessed.seq)
            }
        }
        return posted
    }

    /**
     * Credits the accrued interest as one entry at the end of the last day. The credit is the sum of
     * the daily accruals by construction, so the two can never disagree.
     */
    private fun capitalise(account: Account, accruals: List<Money>): Entry? {
        val total = accruals.total(account.currency)
        return if (total.isPositive) post(account, EntryKind.INTEREST, total, config.lastDay, sourceEventId = null) else null
    }

    // ----------------------------------------------------------------- queries

    /**
     * Closing ledger balance of [day]: every entry whose value date is on or before that day, as known
     * right now. A back-valued entry arriving later changes the answer for the days it reaches.
     */
    fun closingBalance(accountId: String, day: Int): Money =
        journal.filter { it.accountId == accountId && it.valueDate <= day }
            .map { it.amount }
            .total(account(accountId).currency)

    /** The ledger balance right now: the closing balance of the day being processed. */
    fun ledgerBalance(accountId: String): Money = closingBalance(accountId, today)

    /**
     * The overdraft fee standing against [day] right now: minus the fee while one is in force, zero
     * if none was assessed or the one assessed has been reversed.
     */
    fun netFee(accountId: String, day: Int): Money =
        journal.filter { it.accountId == accountId && it.valueDate == day && it.kind in FEE_KINDS }
            .map { it.amount }
            .total(account(accountId).currency)

    /**
     * Daily interest for Day 1..[upToDay], as the balances stand right now.
     *
     * A day earns rate x closing balance when that balance is positive, which is rarely a whole number
     * of fils. Rounding each day on its own lets the errors pile up: the assignment stream would pay
     * 1.03 for a true 1.018. Instead the exact running total is kept, and each day is given the
     * difference between the rounded running total today and the rounded running total yesterday.
     * Every accrual is a whole number of fils, the accruals add up to the true total rounded once,
     * and no remainder is left to discard.
     */
    fun interestSchedule(accountId: String, upToDay: Int): List<Money> {
        val currency = account(accountId).currency
        var exactNumerator = 0L   // running sum of (positive closing balance in fils) x (rate numerator)
        var alreadyAccrued = 0L   // fils given to the earlier days
        return (1..upToDay).map { day ->
            val base = interestBase(accountId, day)
            if (base.isPositive) {
                exactNumerator = Math.addExact(exactNumerator, Math.multiplyExact(base.minor, config.dailyRateNumerator))
            }
            val roundedTotal = divideRoundHalfEven(exactNumerator, config.dailyRateDenominator)
            val accrual = roundedTotal - alreadyAccrued
            alreadyAccrued = roundedTotal
            Money(accrual, currency)
        }
    }

    /** What a day earns interest on: its closing balance, not counting interest credited on that same day. */
    private fun interestBase(accountId: String, day: Int): Money =
        journal.filter { it.accountId == accountId && it.valueDate <= day }
            .filterNot { it.kind == EntryKind.INTEREST && it.valueDate == day }
            .map { it.amount }
            .total(account(accountId).currency)

    /** Every authorization the ledger has decided, with its current state read off the event log. */
    fun authorizations(): List<AuthView> =
        eventLog.filter { it.event is Authorization && it.outcome != Outcome.REJECTED }.map { record ->
            val request = record.event as Authorization
            val settlement = eventLog
                .firstOrNull { it.outcome == Outcome.POSTED && (it.event as? Settlement)?.authId == request.authId }
                ?.event as Settlement?
            val state = when {
                record.outcome == Outcome.DECLINED -> AuthState.DECLINED
                settlement != null -> AuthState.SETTLED
                else -> AuthState.APPROVED
            }
            AuthView(request.authId, request.accountId, state, request.amount, settlement?.amount, record.receivedOn)
        }

    /** The sum of holds that are approved and not yet settled. */
    fun activeHolds(accountId: String): Money =
        authorizations().filter { it.accountId == accountId && it.state == AuthState.APPROVED }
            .map { it.amount }
            .total(account(accountId).currency)

    /** What the customer can still spend: the ledger balance minus the active holds. */
    fun availableBalance(accountId: String): Money = ledgerBalance(accountId) - activeHolds(accountId)

    private fun account(accountId: String): Account =
        accountsById[accountId] ?: throw IllegalArgumentException("unknown account $accountId")

    // ------------------------------------------------------------- well-formed

    /**
     * Everything that can be checked without looking at a balance or at an earlier decision: the
     * event's own fields, its id against the log, and the window still being open. An event that
     * fails here is noise: it is recorded as rejected, which uses up its id like any other record,
     * and has no other effect. In particular it does not move the clock, so a malformed event
     * stamped with a far-off day cannot close days behind everybody's back.
     */
    private fun wellFormed(event: Event): Account {
        ensure(today <= config.lastDay) { "the Day 1..${config.lastDay} window is closed" }
        ensure(eventLog.none { it.event.id == event.id }) { "duplicate event id ${event.id}" }
        val account = accountsById[event.accountId] ?: reject("unknown account ${event.accountId}")
        ensure(event.bookedDay in 1..config.lastDay) {
            "booked day ${event.bookedDay} is outside the Day 1..${config.lastDay} window"
        }
        ensure(event.valueDate >= 1) {
            "value date Day ${event.valueDate} is outside the Day 1..${config.lastDay} window"
        }
        ensure(event.valueDate <= event.bookedDay) {
            "value date Day ${event.valueDate} is after the booked day, Day ${event.bookedDay}; " +
                "forward value dates are not supported"
        }
        when (event) {
            is Credit -> {
                ensureAmount(account, event.amount)
                ensure(event.instalments >= 1) { "a credit has at least one instalment" }
                ensure(event.amount.minor >= event.instalments) {
                    "${event.amount} is too small to split into ${event.instalments} instalments"
                }
            }
            is Debit -> ensureAmount(account, event.amount)
            is Authorization -> ensureAmount(account, event.amount)
            is Settlement -> ensureAmount(account, event.amount)
            is Reversal -> Unit
        }
        return account
    }

    private fun ensureAmount(account: Account, amount: Money) {
        ensure(amount.currency == account.currency) {
            "${amount.currency} amount on a ${account.currency} account"
        }
        ensure(amount.isPositive) { "the amount must be positive" }
    }

    // --------------------------------------------------------------- decisions

    /**
     * Decides a well-formed event against the books. Each handler finishes its checks before it
     * writes anything, so an event rejected here leaves no partial entries either.
     */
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
        val detail = if (parts.size == 1) {
            "credited ${event.amount.format()}"
        } else {
            "credited as ${parts.size} instalments: ${parts.joinToString(" + ") { it.format() }} = ${event.amount.format()}"
        }
        return Decision(Outcome.POSTED, detail + valueNote(event.valueDate))
    }

    /** A debit is not checked against the balance: an account may go overdrawn. */
    private fun debit(account: Account, event: Debit): Decision {
        post(account, EntryKind.DEBIT, -event.amount, event.valueDate, event.id)
        return Decision(Outcome.POSTED, "debited ${event.amount.format()}" + valueNote(event.valueDate))
    }

    /**
     * Approved only if the available balance stays at or above zero once the hold is applied. The
     * decision is taken once, on what the ledger knows at that moment, and is never revisited: the
     * merchant has already been given the answer.
     */
    private fun authorize(account: Account, event: Authorization): Decision {
        ensure(eventLog.none { it.outcome != Outcome.REJECTED && (it.event as? Authorization)?.authId == event.authId }) {
            "authorization id ${event.authId} is already on record"
        }
        val ledgerNow = ledgerBalance(account.id)
        val holds = activeHolds(account.id)
        val after = ledgerNow - holds - event.amount
        val sum = "ledger ${ledgerNow.format()} - holds ${holds.format()} - this hold ${event.amount.format()} = ${after.format()}"
        return if (after.isNegative) {
            Decision(Outcome.DECLINED, "$sum, below zero")
        } else {
            Decision(Outcome.APPROVED, "$sum, not below zero")
        }
    }

    /**
     * A settlement turns an approved hold into a real debit and releases the hold. Without an
     * approved, unsettled hold there is nothing to settle: the event is rejected and no money leaves
     * the account. It is not checked against the balance, because the funds were reserved when the
     * authorization was approved.
     */
    private fun settle(account: Account, event: Settlement): Decision {
        val authorization = authorizations().firstOrNull { it.authId == event.authId }
            ?: reject("no authorization ${event.authId} on record; nothing is posted and the funds stay in the account")
        ensure(authorization.accountId == account.id) { "authorization ${event.authId} belongs to another account" }
        ensure(authorization.state != AuthState.DECLINED) {
            "authorization ${event.authId} was declined; there is no hold to settle"
        }
        ensure(authorization.state != AuthState.SETTLED) { "authorization ${event.authId} is already settled" }
        ensure(event.amount <= authorization.amount) {
            "settlement of ${event.amount.format()} exceeds the hold of ${authorization.amount.format()}"
        }
        // Valued before the hold existed, the debit would overdraw days on which nothing was spent.
        ensure(event.valueDate >= authorization.decidedOn) {
            "a settlement valued Day ${event.valueDate} would take effect before its authorization, " +
                "which was approved on Day ${authorization.decidedOn}"
        }
        post(account, EntryKind.SETTLEMENT, -event.amount, event.valueDate, event.id)
        val released = authorization.amount - event.amount
        return Decision(
            Outcome.POSTED,
            "settled ${event.amount.format()} against the hold of ${authorization.amount.format()}; " +
                "${released.format()} released" + valueNote(event.valueDate),
        )
    }

    /**
     * Posts the opposite of every entry the target event wrote. Nothing is removed. A reversal says
     * "this should never have happened", so it has to count from the same day as the entry it takes
     * back, and its value date must say so.
     */
    private fun reverse(account: Account, event: Reversal): Decision {
        val target = eventLog.firstOrNull { it.event.id == event.reversesEventId }
            ?: reject("no event ${event.reversesEventId} to reverse")
        ensure(target.outcome == Outcome.POSTED) {
            "event ${event.reversesEventId} was ${target.outcome.name.lowercase()}; there is nothing to reverse"
        }
        ensure(target.event is Credit || target.event is Debit) { "only a credit or a debit can be reversed" }
        ensure(target.event.accountId == account.id) { "event ${event.reversesEventId} belongs to another account" }
        ensure(eventLog.none { it.outcome == Outcome.POSTED && (it.event as? Reversal)?.reversesEventId == event.reversesEventId }) {
            "event ${event.reversesEventId} has already been reversed"
        }
        val originals = journal.filter { it.sourceEventId == event.reversesEventId }
        // Valued earlier, it would put the money into days on which the original had not yet moved it.
        // Valued later, it would leave the days in between as the original made them, fees included.
        ensure(originals.all { it.valueDate == event.valueDate }) {
            "a reversal must carry the value date of the entry it reverses, Day ${originals.first().valueDate}, " +
                "not Day ${event.valueDate}"
        }
        val compensating = originals.map { original ->
            post(account, EntryKind.REVERSAL, -original.amount, event.valueDate, event.id, reversesSeq = original.seq)
        }
        val net = compensating.map { it.amount }.total(account.currency)
        return Decision(Outcome.POSTED, "reversed ${event.reversesEventId}: ${net.signed()}" + valueNote(event.valueDate))
    }

    private fun valueNote(valueDate: Int): String =
        if (valueDate < today) ", back-valued to Day $valueDate" else ""

    /** The single place where the journal grows. */
    private fun post(
        account: Account,
        kind: EntryKind,
        amount: Money,
        valueDate: Int,
        sourceEventId: String?,
        reversesSeq: Int? = null,
    ): Entry {
        val entry = Entry(journal.size + 1, account.id, kind, amount, valueDate, today, sourceEventId, reversesSeq)
        journal += entry
        return entry
    }
}

private val FEE_KINDS = setOf(EntryKind.FEE, EntryKind.FEE_REVERSAL)

/** A read-only copy: a record or a snapshot must not be alterable through a list it carries. */
private fun <T> List<T>.frozen(): List<T> = Collections.unmodifiableList(ArrayList(this))

private data class Decision(val outcome: Outcome, val detail: String)

/** Raised inside [Ledger] when an event is refused; it becomes a REJECTED record, not a crash. */
private class Rejected(val reason: String) : RuntimeException(reason)

private fun reject(reason: String): Nothing = throw Rejected(reason)

private inline fun ensure(condition: Boolean, reason: () -> String) {
    if (!condition) reject(reason())
}
