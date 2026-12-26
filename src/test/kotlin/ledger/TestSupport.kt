package ledger

const val AED_ACCOUNT = Assignment.AED_ACCOUNT
const val BHD_ACCOUNT = Assignment.BHD_ACCOUNT

fun newLedger(config: LedgerConfig = LedgerConfig()): Ledger = Ledger(Assignment.accounts, config)

/** Short event builders for the AED account; the value date defaults to the booked day. */
fun credit(id: String, day: Int, amount: String, valueDate: Int = day): Credit =
    Credit(id, day, AED_ACCOUNT, aed(amount), valueDate)

fun debit(id: String, day: Int, amount: String, valueDate: Int = day): Debit =
    Debit(id, day, AED_ACCOUNT, aed(amount), valueDate)

fun reversal(id: String, day: Int, of: String, valueDate: Int = day): Reversal =
    Reversal(id, day, AED_ACCOUNT, of, valueDate)

fun authorization(id: String, day: Int, authId: String, amount: String): Authorization =
    Authorization(id, day, AED_ACCOUNT, authId, aed(amount), day)

fun settlement(id: String, day: Int, authId: String, amount: String): Settlement =
    Settlement(id, day, AED_ACCOUNT, authId, aed(amount), day)

/** The ACC-001 events of the assignment stream, E1..E9, in stream order. */
fun aedEvents(): List<Event> = Assignment.events.filter { it.accountId == AED_ACCOUNT }

fun Ledger.submitAll(events: List<Event>) = events.forEach { submit(it) }

fun Ledger.feeEntries(accountId: String = AED_ACCOUNT): List<Entry> =
    entries.filter { it.accountId == accountId && (it.kind == EntryKind.FEE || it.kind == EntryKind.FEE_REVERSAL) }
