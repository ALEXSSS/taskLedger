package ledger

data class Account(val id: String, val currency: Currency)

/** Something that arrives from outside and asks the ledger to do something. */
sealed interface Event {
    val id: String

    /** The day the sender says the event was booked. */
    val bookedDay: Int
    val accountId: String

    /** The day from which the event counts towards closing balances. */
    val valueDate: Int
}

data class Credit(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val amount: Money,
    override val valueDate: Int,
    /** A credit may be posted as several near-equal instalments that add up to [amount]. */
    val instalments: Int = 1,
) : Event

data class Debit(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val amount: Money,
    override val valueDate: Int,
) : Event

/** A card authorization: asks to reserve [amount] (a hold). It moves no money by itself. */
data class Authorization(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val authId: String,
    val amount: Money,
    override val valueDate: Int,
) : Event

/** The merchant's final claim against an earlier authorization. This is what moves the money. */
data class Settlement(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val authId: String,
    val amount: Money,
    override val valueDate: Int,
) : Event

/** Undoes an earlier credit or debit by posting its opposite. The original stays in the ledger. */
data class Reversal(
    override val id: String,
    override val bookedDay: Int,
    override val accountId: String,
    val reversesEventId: String,
    override val valueDate: Int,
) : Event

enum class Outcome {
    /** Ledger entries were written. */
    POSTED,

    /** An authorization was granted and its hold is in place. */
    APPROVED,

    /** An authorization was refused for lack of available balance. A business answer, not an error. */
    DECLINED,

    /** The event was invalid: nothing was written. Reported as an error. */
    REJECTED,
}

/**
 * One line of the append-only event log: what arrived, on which processing day, and what the ledger
 * decided. Written once, together with its outcome, and never changed afterwards.
 */
data class EventRecord(
    val seq: Int,
    val event: Event,
    /** The processing day on which the ledger received the event (may be later than its booked day). */
    val receivedOn: Int,
    val outcome: Outcome,
    /** The reason or the arithmetic behind the outcome, for the report. */
    val detail: String,
    val warnings: List<String> = emptyList(),
)

enum class EntryKind {
    CREDIT,
    DEBIT,
    SETTLEMENT,
    REVERSAL,

    /** An overdraft fee the ledger assessed itself, value-dated to the day it is for. */
    FEE,

    /** Compensates a fee whose reason disappeared when the day's balance was restated. */
    FEE_REVERSAL,

    /** The single credit that capitalises the accrued interest at the end of the window. */
    INTEREST,
}

/**
 * One posting in the append-only ledger. [amount] is signed: money in is positive, money out is
 * negative. Corrections are new entries that point at the one they compensate via [reversesSeq].
 */
data class Entry(
    val seq: Int,
    val accountId: String,
    val kind: EntryKind,
    val amount: Money,
    /** The day from which the entry counts towards closing balances. */
    val valueDate: Int,
    /** The processing day on which the entry was written. */
    val postedOn: Int,
    /** The event that caused the entry; null for entries the ledger generates itself. */
    val sourceEventId: String?,
    val reversesSeq: Int? = null,
)

enum class AuthState {
    /** The hold is in place and reduces the available balance. */
    APPROVED,

    /** Refused at request time; there never was a hold. */
    DECLINED,

    /** Settled: the hold is gone and a debit for the settled amount is in the ledger. */
    SETTLED,
}

/** Where one authorization stands right now. Derived from the event log, never stored. */
data class AuthView(
    val authId: String,
    val accountId: String,
    val state: AuthState,
    /** The amount the authorization asked to hold. */
    val amount: Money,
    /** The amount it was settled for, once it is settled. */
    val settled: Money?,
    /** The processing day on which the ledger took the decision. */
    val decidedOn: Int,
)
