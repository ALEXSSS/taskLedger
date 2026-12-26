package ledger

/** What one end-of-day run saw and did for one account. A snapshot: later restatements do not change it. */
data class AccountDay(
    val accountId: String,
    val currency: Currency,
    /** Closing ledger balance of the day before this run assessed or reversed any fee. */
    val closingBeforeFees: Money,
    /** Fees assessed and fee reversals posted by this run; each one's value date is the day it is for. */
    val feeEntries: List<Entry>,
    /** Closing ledger balance of the day once the fee run is done. */
    val closingAfterFees: Money,
    /** Interest accrued for each of Day 1..day, as the balances stood at the end of this run. */
    val accruals: List<Money>,
    /** The single interest credit; present only in the run that closes the window. */
    val capitalised: Entry?,
    /** Closing ledger balance at the very end of the run, capitalised interest included. */
    val closing: Money,
)

/** What one end-of-day run saw and did. */
data class DayReport(
    val day: Int,
    val accounts: List<AccountDay>,
    val errors: List<String>,
)
