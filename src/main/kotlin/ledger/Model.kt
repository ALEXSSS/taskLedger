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

enum class EntryKind { CREDIT, DEBIT, REVERSAL }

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
