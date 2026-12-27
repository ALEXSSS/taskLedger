package ledger

/** The accounts and the events of the brief, in the brief's order. */
object Assignment {
    const val AED_ACCOUNT = "ACC-001"
    const val BHD_ACCOUNT = "ACC-002"

    val config: LedgerConfig = LedgerConfig(lastDay = 6, interestPeriodDays = 6)

    val accounts: List<Account> = listOf(
        Account(AED_ACCOUNT, Currency.AED),
        Account(BHD_ACCOUNT, Currency.BHD),
    )

    val events: List<Event> = listOf(
        Credit("E1", bookedDay = 1, accountId = AED_ACCOUNT, amount = aed("1200.00"), valueDate = 1),
        Debit("E2", bookedDay = 1, accountId = AED_ACCOUNT, amount = aed("950.00"), valueDate = 1),
        Authorization("E3", bookedDay = 2, accountId = AED_ACCOUNT, authId = "Auth-A", amount = aed("200.00"), valueDate = 2),
        Credit("E4", bookedDay = 3, accountId = AED_ACCOUNT, amount = aed("400.00"), valueDate = 3),
        Settlement("E5", bookedDay = 4, accountId = AED_ACCOUNT, authId = "Auth-A", amount = aed("185.00"), valueDate = 4),
        Settlement("E6", bookedDay = 4, accountId = AED_ACCOUNT, authId = "Auth-Z", amount = aed("180.00"), valueDate = 4),
        Debit("E7", bookedDay = 5, accountId = AED_ACCOUNT, amount = aed("620.00"), valueDate = 2),
        Authorization("E8", bookedDay = 5, accountId = AED_ACCOUNT, authId = "Auth-B", amount = aed("90.00"), valueDate = 5),
        Reversal("E9", bookedDay = 6, accountId = AED_ACCOUNT, reversesEventId = "E7", valueDate = 2),
        // Booked on Day 5, but the brief lists it after the Day 6 event.
        Credit("E10", bookedDay = 5, accountId = BHD_ACCOUNT, amount = bhd("10.000"), valueDate = 5, instalments = 3),
    )
}

/** Feeds [events] to a new ledger in the given order, then closes up to the last day, or the open day if there is none. */
fun replay(accounts: List<Account>, events: List<Event>, config: LedgerConfig = Assignment.config): Ledger {
    val ledger = Ledger(accounts, config)
    events.forEach { ledger.submit(it) }
    ledger.closeThrough(config.lastDay ?: ledger.today)
    return ledger
}
