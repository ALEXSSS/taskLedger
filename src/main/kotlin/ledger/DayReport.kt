package ledger

/** What was known on the evening of [day]. */
data class DayReport(
    val day: Int,
    /** The first day of the current interest period. */
    val periodStart: Int,
    val events: List<EventRecord>,
    val accounts: List<AccountDay>,
    val authorizations: List<AuthView>,
    val unmatchedSettlements: List<EventRecord>,
    val errors: List<String>,
)

data class AccountDay(
    val accountId: String,
    val currency: Currency,
    /** The fee and interest entries written that evening. */
    val eveningEntries: List<Entry>,
    /** The closing balance of each day from Day 1, and the days that differ from the evening before. */
    val closings: List<Money>,
    val restated: List<Restatement>,
    /** The same for the interest of each day. */
    val accruals: List<Money>,
    val accrualsRestated: List<Restatement>,
    val activeHolds: Money,
) {
    val feeEntries: List<Entry> get() = eveningEntries.filter { it.kind.isFee }
    val interestCorrections: List<Entry> get() = eveningEntries.filter { it.kind == EntryKind.INTEREST_CORRECTION }

    /** The interest credit, if a period ended that day and earned something. */
    val interestCredit: Entry? get() = eveningEntries.find { it.kind == EntryKind.INTEREST }

    val closing: Money get() = closings.last()
    val closingBeforeFees: Money get() = closing - eveningEntries.map { it.amount }.total(currency)
    val closingAfterFees: Money get() = closing - (interestCredit?.amount ?: Money.zero(currency))
    val available: Money get() = closing - activeHolds
}

/** An earlier day whose figure has changed since the evening before. */
data class Restatement(val day: Int, val reported: Money, val now: Money)

/**
 * The report of a closed day. It is not stored: a record never changes, so taking those received and posted up to
 * that evening always gives the same report.
 */
fun Ledger.report(day: Int): DayReport {
    require(day in 1 until today) { "Day $day is not closed" }
    val received = events.filter { it.receivedOn == day }
    val accountDays = accounts.map { accountDay(it, day) }
    val errors = mutableListOf<String>()
    for (record in received) {
        if (record.outcome == Outcome.REJECTED) errors += "${record.event.id} rejected: ${record.detail}"
        if (record.warning != null) errors += "${record.event.id} warning: ${record.warning}"
    }
    accountDays.forEach { errors += overdrawnWithoutFee(it) }
    return DayReport(
        day = day,
        periodStart = day - (day - 1) % config.interestPeriodDays,
        events = received,
        accounts = accountDays,
        authorizations = authorizations(asOf = day),
        unmatchedSettlements = unmatchedSettlements(asOf = day),
        errors = errors,
    )
}

/** Rejected settlements that name an unknown authorization. */
fun Ledger.unmatchedSettlements(asOf: Int = today): List<EventRecord> {
    val known = authorizations(asOf).map { it.authId }.toSet()
    return events.filter {
        it.receivedOn <= asOf && it.outcome == Outcome.REJECTED &&
            it.event is Settlement && it.event.authId !in known
    }
}

private fun Ledger.accountDay(account: Account, day: Int): AccountDay {
    val closings = closingBalances(account.id, day, asOf = day)
    val accruals = dailyAccruals(account.id, day, asOf = day)
    return AccountDay(
        accountId = account.id,
        currency = account.currency,
        eveningEntries = entries.filter { it.accountId == account.id && it.postedOn == day && it.sourceEventId == null },
        closings = closings,
        restated = changes(closingBalances(account.id, day - 1, asOf = day - 1), closings),
        accruals = accruals,
        accrualsRestated = changes(dailyAccruals(account.id, day - 1, asOf = day - 1), accruals),
        activeHolds = activeHolds(account.id, asOf = day),
    )
}

private fun changes(before: List<Money>, now: List<Money>): List<Restatement> =
    before.indices.filter { before[it] != now[it] }.map { Restatement(it + 1, before[it], now[it]) }

/** A currency with no fee is not charged. A day is reported instead, once, when it becomes overdrawn. */
private fun Ledger.overdrawnWithoutFee(account: AccountDay): List<String> {
    if (account.currency in config.overdraftFee) return emptyList()
    val thisDay = account.closings.size to account.closing
    val changedDays = account.restated.filter { !it.reported.isNegative }.map { it.day to it.now } + thisDay
    return changedDays.filter { (_, closing) -> closing.isNegative }.map { (day, closing) ->
        "${account.accountId}: Day $day closes at ${closing.format()} but no overdraft fee is defined for " +
            "${account.currency}; none assessed"
    }
}
