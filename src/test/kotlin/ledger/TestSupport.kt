package ledger

const val AED_ACCOUNT = "ACC-001"
const val BHD_ACCOUNT = "ACC-002"

fun newLedger(config: LedgerConfig = LedgerConfig()): Ledger =
    Ledger(listOf(Account(AED_ACCOUNT, Currency.AED), Account(BHD_ACCOUNT, Currency.BHD)), config)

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
fun aedEvents(): List<Event> = listOf(
    credit("E1", day = 1, amount = "1200.00"),
    debit("E2", day = 1, amount = "950.00"),
    authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"),
    credit("E4", day = 3, amount = "400.00"),
    settlement("E5", day = 4, authId = "Auth-A", amount = "185.00"),
    settlement("E6", day = 4, authId = "Auth-Z", amount = "180.00"),
    debit("E7", day = 5, amount = "620.00", valueDate = 2),
    authorization("E8", day = 5, authId = "Auth-B", amount = "90.00"),
    reversal("E9", day = 6, of = "E7", valueDate = 2),
)

fun Ledger.submitAll(events: List<Event>) = events.forEach { submit(it) }

fun Ledger.feeEntries(accountId: String = AED_ACCOUNT): List<Entry> =
    entries.filter { it.accountId == accountId && (it.kind == EntryKind.FEE || it.kind == EntryKind.FEE_REVERSAL) }
