package ledger

/** An earlier day whose figure is no longer what the previous end-of-day run reported for it. */
data class Restatement(val day: Int, val reported: Money, val now: Money)

/**
 * What one end-of-day run saw and did for one account. It is a snapshot taken at that moment: later
 * restatements do not change it, they show up in the reports of the days that follow.
 */
data class AccountDay(
    val accountId: String,
    val currency: Currency,
    /** Closing ledger balance of the day before this run assessed or reversed any fee. */
    val closingBeforeFees: Money,
    /** Fees assessed and fee reversals posted by this run; each one's value date is the day it is for. */
    val feeEntries: List<Entry>,
    /**
     * For each of [feeEntries], in the same order: the closing balance of the day it is for, leaving
     * that day's own fee aside. This is the figure the fee run decided on.
     */
    val feeBasis: List<Money>,
    /** Closing ledger balance of the day once the fee run is done. */
    val closingAfterFees: Money,
    /**
     * Interest accrued for each of Day 1..day, as the balances stood at the end of this run. Until
     * the window closes these figures are provisional: they follow the balances when those are restated.
     */
    val accruals: List<Money>,
    /** Earlier days whose accrual moved since the previous run reported it. */
    val accrualsRestated: List<Restatement>,
    /** The single interest credit; present only in the run that closes the window. */
    val capitalised: Entry?,
    /** Fee entries written when the fees were looked at again after the interest credit; usually none. */
    val feesAfterInterest: List<Entry>,
    /** Closing ledger balance at the very end of the run, capitalised interest included. */
    val closing: Money,
    /** Holds still in place at the close. */
    val activeHolds: Money,
    /** Closing ledger balance minus the active holds. */
    val available: Money,
    /** Closing balance of each of Day 1..day as known at the end of this run. */
    val closings: List<Money>,
    /** Earlier days whose closing balance moved since the previous run reported them. */
    val restated: List<Restatement>,
    /**
     * The days that stand overdrawn at the end of this run and could not be charged, because no fee is
     * defined for the currency. Always empty for a currency that has a fee.
     */
    val uncharged: List<Int>,
)

/** What one end-of-day run saw and did. */
data class DayReport(
    val day: Int,
    /** The events received on this processing day, each with the decision taken. */
    val events: List<EventRecord>,
    val accounts: List<AccountDay>,
    /** Every authorization known at the close and where it stands. */
    val authorizations: List<AuthView>,
    /** Rejected settlements that named an authorization the ledger has never seen. */
    val unmatchedSettlements: List<EventRecord>,
    /** Rejected events, warnings and end-of-day problems of this day. */
    val errors: List<String>,
)
