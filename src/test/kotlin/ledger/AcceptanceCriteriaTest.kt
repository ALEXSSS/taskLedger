package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One test per acceptance criterion of the brief. An accepted criterion is tested as written; for a refused one
 * the test shows what happens instead. The reasons are in REJECTED.md.
 */
class AcceptanceCriteriaTest {

    private fun Ledger.daysWithFee(): List<Int> = (1..6).filter { !netFee(AED_ACCOUNT, it).isZero }

    // "The Day 2 closing ledger balance, evaluated at end of Day 5 and before any fee is assessed, is AED -370.00."
    @Test
    fun `criterion 1 ACCEPTED - Day 2 closes at minus 370 when evaluated at the end of Day 5 before any fee`() {
        val ledger = streamUpTo("E8")

        assertEquals(5, ledger.today)
        assertTrue(ledger.feeEntries().isEmpty())
        assertEquals(aed("-370.00"), ledger.closingBalance(AED_ACCOUNT, 2))
    }

    // "E7 causes exactly one overdraft fee to be assessed, on Day 2."
    @Test
    fun `criterion 2 REFUSED - E7 causes three fees, for Days 2, 4 and 5`() {
        val ledger = streamUpTo("E8")
        val beforeFees = ledger.closingBalances(AED_ACCOUNT, 5).formatted()
        ledger.closeDay()

        assertEquals(listOf(2, 4, 5), ledger.feeEntries().map { it.valueDate })
        assertEquals(
            listOf("250.00", "-370.00", "30.00", "-155.00", "-155.00"), beforeFees,
            "Days 4 and 5 are overdrawn even without the Day 2 fee",
        )
        assertEquals(aed("5.00"), ledger.closingBalance(AED_ACCOUNT, 3), "Day 3 stays above zero: 30.00 less the Day 2 fee")

        val withoutE7 = replay(Assignment.accounts, Assignment.events.filterNot { it.id == "E7" || it.id == "E9" })
        assertTrue(withoutE7.feeEntries().isEmpty(), "all three fees are caused by E7")
    }

    // "The Day 4 settlement of Auth-A must be accepted."
    @Test
    fun `criterion 3 ACCEPTED - the Day 4 settlement of Auth-A is accepted`() {
        val ledger = streamUpTo("E5")

        assertEquals(Outcome.POSTED, ledger.events.last().outcome)
        assertEquals(AuthState.SETTLED, ledger.authorization("Auth-A").state)
        assertEquals(aed("-185.00"), ledger.entries.single { it.sourceEventId == "E5" }.amount)
        assertEquals(aed("465.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("0.00"), ledger.activeHolds(AED_ACCOUNT), "the whole hold is released")
    }

    // "Any settlement referencing an authorization ID not present in the ledger must be rejected and the funds
    //  must not leave the account."
    @Test
    fun `criterion 4 ACCEPTED - a settlement naming an unknown authorization is rejected and moves no money`() {
        val before = streamUpTo("E5")
        val ledger = streamUpTo("E6")

        assertEquals(Outcome.REJECTED, ledger.events.last().outcome)
        assertEquals(before.entries, ledger.entries)
        assertEquals(aed("465.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("465.00"), ledger.availableBalance(AED_ACCOUNT))
        assertTrue(ledger.closeAndReport().errors.any { it.startsWith("E6 rejected") })
        assertEquals(Outcome.REJECTED, ledger.submit(settlement("X1", day = 5, authId = "Auth-Q", amount = "0.01")).outcome)
    }

    // "If Auth-B is approved, its hold reduces available balance but not ledger balance."
    @Test
    fun `criterion 5 ACCEPTED - an approved hold lowers available balance only, though in this stream Auth-B is declined`() {
        assertEquals(AuthState.DECLINED, streamUpTo("E8").authorization("Auth-B").state)

        // Without E7 there is enough money, Auth-B is approved, and the criterion can be tested.
        val ledger = streamUpTo("E6")
        ledger.closeDay()
        assertEquals(aed("465.00"), ledger.ledgerBalance(AED_ACCOUNT))
        ledger.submit(Assignment.events.single { it.id == "E8" })

        assertEquals(AuthState.APPROVED, ledger.authorization("Auth-B").state)
        assertEquals(aed("465.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("375.00"), ledger.availableBalance(AED_ACCOUNT))
    }

    // "After E9, all balances and fees return to their pre-E7 values."
    @Test
    fun `criterion 6 REFUSED - right after E9 the balance is 390 and three fees remain`() {
        val beforeE7 = streamUpTo("E6").also { it.closeDay() }
        assertEquals(aed("465.00"), beforeE7.ledgerBalance(AED_ACCOUNT))

        // Right after E9 the 620.00 is back, but the three fees are still charged.
        val ledger = streamUpTo("E9")
        assertEquals(aed("390.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(listOf(2, 4, 5), ledger.daysWithFee())

        // The ledger gives them back in the evening. That is my decision, not a rule of the brief (AMBIGUITIES.md, B5
        // and B6).
        ledger.closeDay()
        assertTrue(ledger.daysWithFee().isEmpty())
        assertEquals(
            listOf("250.00", "250.00", "650.00", "465.00", "465.00"),
            ledger.closingBalances(AED_ACCOUNT, 5).formatted(),
        )

        // Nothing is undone: the record only grows, and Auth-B stays declined.
        assertEquals(beforeE7.entries, ledger.entries.take(beforeE7.entries.size))
        assertEquals(6, ledger.feeEntries().size, "three fees and three reversals")
        assertEquals(aed("-230.00"), ledger.report(5).aedAccount().closing, "the Day 5 report is not rewritten")
        assertEquals(AuthState.DECLINED, ledger.authorization("Auth-B").state)
    }

    // "The three BHD instalments in E10 must each be BHD 3.334."
    @Test
    fun `criterion 7 REFUSED - three times 3334 fils is 10002, so the instalments are 3333, 3333 and 3334`() {
        assertEquals(bhd("10.002"), List(3) { bhd("3.334") }.total(Currency.BHD))

        val instalments = streamUpTo("E10").entries.filter { it.sourceEventId == "E10" }.map { it.amount }
        assertEquals(listOf(bhd("3.333"), bhd("3.333"), bhd("3.334")), instalments)
        assertEquals(bhd("10.000"), instalments.total(Currency.BHD))
    }

    // "If the rounded daily interest accruals do not sum to the capitalized total, the remainder is discarded."
    @Test
    fun `criterion 8 REFUSED - no remainder is discarded, the accruals sum exactly to the capitalised credit`() {
        val ledger = replay(Assignment.accounts, Assignment.events)

        for (account in Assignment.accounts) {
            val credit = ledger.entries.single { it.accountId == account.id && it.kind == EntryKind.INTEREST }
            assertEquals(credit.amount, ledger.dailyAccruals(account.id, 6).total(account.currency), account.id)
        }
        // The exact interest is 1.018. Six days rounded one by one would give 1.03.
        assertEquals(
            listOf("0.10", "0.10", "0.26", "0.19", "0.18", "0.19"),
            ledger.dailyAccruals(AED_ACCOUNT, 6).formatted(),
        )
    }
}
