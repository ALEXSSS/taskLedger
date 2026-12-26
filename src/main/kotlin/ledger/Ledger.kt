package ledger

import java.util.Collections

/** The parameters of the exercise, kept in one place so that tests can vary them. */
class LedgerConfig(
    /** The replay window is Day 1..[lastDay]. */
    val lastDay: Int = 6,
)

/**
 * The ledger core.
 *
 * The only state it keeps is two append-only lists: the event log (everything that arrived, with the
 * decision taken) and the journal (the postings). Every balance is computed from the journal when it
 * is asked for, so there is no second copy of the truth that could drift.
 */
class Ledger(accounts: List<Account>, val config: LedgerConfig = LedgerConfig()) {

    private val accounts: Map<String, Account> = accounts.associateBy { it.id }
    private val eventLog = mutableListOf<EventRecord>()
    private val journal = mutableListOf<Entry>()

    /** Read-only views: callers can look, only the ledger can append. */
    val events: List<EventRecord> = Collections.unmodifiableList(eventLog)
    val entries: List<Entry> = Collections.unmodifiableList(journal)

    /** The day being processed. It becomes `lastDay + 1` once every day of the window is closed. */
    var today: Int = 1
        private set

    // ------------------------------------------------------------------ intake

    /**
     * Takes one event, in stream order. Earlier days are closed first if the event belongs to a later
     * day. The decision is recorded in the event log whatever it is; a rejected event writes no entry.
     */
    fun submit(event: Event): EventRecord {
        advanceTo(event.bookedDay)
        val warnings = mutableListOf<String>()
        if (event.bookedDay < today && today <= config.lastDay) {
            warnings += "late arrival: booked Day ${event.bookedDay}, received on Day $today"
        }
        val decision = try {
            decide(event)
        } catch (rejected: Rejected) {
            Decision(Outcome.REJECTED, rejected.reason)
        }
        val record = EventRecord(eventLog.size + 1, event, today, decision.outcome, decision.detail, warnings)
        eventLog += record
        return record
    }

    /** Ends the day being processed and moves the clock to the next one. */
    fun closeDay() {
        check(today <= config.lastDay) { "every day of the window is already closed" }
        today += 1
    }

    fun closeRemainingDays() {
        while (today <= config.lastDay) closeDay()
    }

    private fun advanceTo(day: Int) {
        while (today < day && today <= config.lastDay) closeDay()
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

    private fun account(accountId: String): Account =
        accounts[accountId] ?: throw IllegalArgumentException("unknown account $accountId")

    // --------------------------------------------------------------- decisions

    /** Validates completely before writing anything, so a rejected event leaves no partial entries. */
    private fun decide(event: Event): Decision {
        ensure(today <= config.lastDay) { "the Day 1..${config.lastDay} window is closed" }
        ensure(eventLog.none { it.event.id == event.id }) { "duplicate event id ${event.id}" }
        val account = accounts[event.accountId] ?: reject("unknown account ${event.accountId}")
        ensure(event.bookedDay >= 1) { "booked day ${event.bookedDay} is before Day 1" }
        ensure(event.valueDate in 1..config.lastDay) {
            "value date Day ${event.valueDate} is outside the Day 1..${config.lastDay} window"
        }
        return when (event) {
            is Credit -> credit(account, event)
            is Debit -> debit(account, event)
            is Reversal -> reverse(account, event)
        }
    }

    private fun credit(account: Account, event: Credit): Decision {
        ensureAmount(account, event.amount)
        ensure(event.instalments >= 1) { "a credit has at least one instalment" }
        ensure(event.amount.minor >= event.instalments) {
            "${event.amount} is too small to split into ${event.instalments} instalments"
        }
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
        ensureAmount(account, event.amount)
        post(account, EntryKind.DEBIT, -event.amount, event.valueDate, event.id)
        return Decision(Outcome.POSTED, "debited ${event.amount.format()}" + valueNote(event.valueDate))
    }

    /** Posts the opposite of every entry the target event wrote. Nothing is removed. */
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
        val compensating = originals.map { original ->
            post(account, EntryKind.REVERSAL, -original.amount, event.valueDate, event.id, reversesSeq = original.seq)
        }
        val net = compensating.map { it.amount }.total(account.currency)
        return Decision(Outcome.POSTED, "reversed ${event.reversesEventId}: ${net.format()}" + valueNote(event.valueDate))
    }

    private fun ensureAmount(account: Account, amount: Money) {
        ensure(amount.currency == account.currency) {
            "${amount.currency} amount on a ${account.currency} account"
        }
        ensure(amount.isPositive) { "the amount must be positive" }
    }

    private fun valueNote(valueDate: Int): String = when {
        valueDate < today -> ", back-valued to Day $valueDate"
        valueDate > today -> ", forward-valued to Day $valueDate"
        else -> ""
    }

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

private data class Decision(val outcome: Outcome, val detail: String)

/** Raised inside [Ledger] when an event fails validation; it becomes a REJECTED record, not a crash. */
private class Rejected(val reason: String) : RuntimeException(reason)

private fun reject(reason: String): Nothing = throw Rejected(reason)

private inline fun ensure(condition: Boolean, reason: () -> String) {
    if (!condition) reject(reason())
}
