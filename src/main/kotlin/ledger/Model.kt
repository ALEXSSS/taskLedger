package ledger

data class Account(val id: String, val currency: Currency)

sealed interface Event {
    val id: String

    /** The day the event belongs to. It can arrive later. */
    val bookedDay: Int
    val accountId: String

    /** Null for a reversal: its amount is that of the event it reverses. */
    val amount: Money?

    /** The day from which the money counts in the closing balance. */
    val valueDate: Int
}

data class Credit(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    override val amount: Money,
    override val valueDate: Int,
    val instalments: Int = 1,
) : Event

data class Debit(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    override val amount: Money,
    override val valueDate: Int,
) : Event

/** Asks to put [amount] on hold. No money moves, so the value date is checked but not used. */
data class Authorization(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val authId: String,
    override val amount: Money,
    override val valueDate: Int,
) : Event

/** Takes all or part of the money on hold and releases the rest. */
data class Settlement(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val authId: String,
    override val amount: Money,
    override val valueDate: Int,
) : Event

/** Undoes a credit or a debit by posting its opposite. */
data class Reversal(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val reversesEventId: String,
    override val valueDate: Int,
) : Event {
    override val amount: Money? get() = null
}

/** DECLINED is a normal answer: not enough money for the hold. REJECTED is an error. Neither posts anything. */
enum class Outcome { POSTED, APPROVED, DECLINED, REJECTED }

/** A line of the event log. */
data class EventRecord(
    val seq: Int,
    val event: Event,
    val receivedOn: Int,
    val outcome: Outcome,
    /** The explanation printed in the report. */
    val detail: String,
    val warning: String? = null,
)

enum class EntryKind {
    CREDIT, DEBIT, SETTLEMENT, REVERSAL, FEE, FEE_REVERSAL, INTEREST,

    /** The difference, up or down, when the interest of a period that has ended turns out wrong. */
    INTEREST_CORRECTION;

    val isFee: Boolean get() = this == FEE || this == FEE_REVERSAL
    val isInterest: Boolean get() = this == INTEREST || this == INTEREST_CORRECTION
}

/**
 * A line of the journal. Money in is positive, money out is negative. It counts in the closing balances from
 * [valueDate] on; [postedOn] is the day it was written.
 */
data class Entry(
    val seq: Int,
    val accountId: String,
    val kind: EntryKind,
    val amount: Money,
    val valueDate: Int,
    val postedOn: Int,
    /** Null for fees and interest: the ledger writes them itself. */
    val sourceEventId: String?,
    val reversesSeq: Int? = null,
    /** Only on fee entries: the day's closing balance without its own fee, which decided the entry. */
    val closingWithoutFee: Money? = null,
)

enum class AuthState { APPROVED, DECLINED, SETTLED }

data class AuthView(
    val authId: String,
    val accountId: String,
    val state: AuthState,
    /** The amount asked for. */
    val amount: Money,
    /** The amount taken, once settled. */
    val settled: Money?,
    val decidedOn: Int,
)
