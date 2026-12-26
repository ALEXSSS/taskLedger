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
