package ledger

import kotlin.test.assertEquals
import kotlin.test.assertTrue

const val AED_ACCOUNT = Assignment.AED_ACCOUNT
const val BHD_ACCOUNT = Assignment.BHD_ACCOUNT

fun newLedger(config: LedgerConfig = Assignment.config): Ledger = Ledger(Assignment.accounts, config)

// Events of the AED account. The value date is the booked day unless it is given.

fun credit(id: String, day: Int, amount: String, valueDate: Int = day): Credit =
    Credit(id, day, AED_ACCOUNT, aed(amount), valueDate)

fun debit(id: String, day: Int, amount: String, valueDate: Int = day): Debit =
    Debit(id, day, AED_ACCOUNT, aed(amount), valueDate)

fun reversal(id: String, day: Int, of: String, valueDate: Int = day): Reversal =
    Reversal(id, day, AED_ACCOUNT, of, valueDate)

fun authorization(id: String, day: Int, authId: String, amount: String): Authorization =
    Authorization(id, day, AED_ACCOUNT, authId, aed(amount), day)

fun settlement(id: String, day: Int, authId: String, amount: String, valueDate: Int = day): Settlement =
    Settlement(id, day, AED_ACCOUNT, authId, aed(amount), valueDate)

/** The brief's events up to and including [lastEventId]. The day of that event is still open. */
fun streamUpTo(lastEventId: String, config: LedgerConfig = Assignment.config): Ledger {
    val ledger = newLedger(config)
    ledger.submitAll(Assignment.events.take(Assignment.events.indexOfFirst { it.id == lastEventId } + 1))
    return ledger
}

fun Ledger.submitAll(events: List<Event>) = events.forEach { submit(it) }

fun Ledger.closeRemainingDays() = closeThrough(checkNotNull(config.lastDay))

fun Ledger.closeAndReport(): DayReport {
    closeDay()
    return report(today - 1)
}

fun Ledger.feeEntries(accountId: String = AED_ACCOUNT): List<Entry> =
    entries.filter { it.accountId == accountId && it.kind.isFee }

fun Ledger.authorization(authId: String): AuthView = authorizations().single { it.authId == authId }

fun DayReport.aedAccount(): AccountDay = accounts.single { it.accountId == AED_ACCOUNT }

fun DayReport.bhdAccount(): AccountDay = accounts.single { it.accountId == BHD_ACCOUNT }

fun List<Money>.formatted(): List<String> = map { it.format() }

fun assertRejected(record: EventRecord, reason: String) {
    assertEquals(Outcome.REJECTED, record.outcome)
    assertTrue(reason in record.detail, record.detail)
}
