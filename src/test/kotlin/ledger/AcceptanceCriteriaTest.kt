package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * One test per acceptance criterion of the brief, numbered as the brief lists them and quoted above
 * each test. An ACCEPTED criterion is asserted as written. A REFUSED criterion is asserted against
 * what is actually true; the reasoning is in REJECTED.md.
 */
class AcceptanceCriteriaTest {

    /** A ledger that has received the stream up to and including [lastEventId]; the day it is on stays open. */
    private fun streamUpTo(lastEventId: String): Ledger {
        val ledger = Ledger(Assignment.accounts)
        for (event in Assignment.events) {
            ledger.submit(event)
            if (event.id == lastEventId) break
        }
        return ledger
    }

    private fun Ledger.authState(authId: String): AuthState = authorizations().single { it.authId == authId }.state

    private fun Ledger.daysWithFeeStanding(): List<Int> = (1..6).filter { !netFee(AED_ACCOUNT, it).isZero }

    // 1. "The Day 2 closing ledger balance, evaluated at end of Day 5 and before any fee is assessed,
    //     is AED -370.00."
    @Test
    fun `criterion 1 ACCEPTED - Day 2 closes at minus 370 when evaluated at the end of Day 5 before any fee`() {
        val ledger = streamUpTo("E8")   // all of Day 5 has arrived; its end-of-day run has not happened

        assertEquals(5, ledger.today)
        assertTrue(ledger.feeEntries().isEmpty(), "no fee has been assessed yet")
        // 1,200.00 - 950.00 - 620.00. The Auth-A hold is not a ledger entry; the Day 3 credit is not Day 2.
        assertEquals(aed("-370.00"), ledger.closingBalance(AED_ACCOUNT, 2))
    }

    // 2. "E7 causes exactly one overdraft fee to be assessed, on Day 2."
    @Test
    fun `criterion 2 REFUSED - E7 causes three fees, for Days 2, 4 and 5`() {
        val ledger = streamUpTo("E8")
        val beforeFees = (1..5).map { ledger.closingBalance(AED_ACCOUNT, it).format() }
        ledger.closeDay()   // end of Day 5

        assertEquals(listOf(2, 4, 5), ledger.feeEntries().map { it.valueDate })
        // Days 4 and 5 are overdrawn by E7 itself, before any fee is counted: this is not a fee-on-fee effect.
        assertEquals(listOf("250.00", "-370.00", "30.00", "-155.00", "-155.00"), beforeFees)
        // Day 3 is the near miss: 30.00 before the Day 2 fee, 5.00 after it, still not negative.
        assertEquals(aed("5.00"), ledger.closingBalance(AED_ACCOUNT, 3))

        // Take E7 (and the reversal that names it) out of the stream and no fee is ever assessed.
        val withoutE7 = replay(Assignment.accounts, Assignment.events.filterNot { it.id == "E7" || it.id == "E9" })
        assertTrue(withoutE7.feeEntries().isEmpty(), "all three fees are E7's doing")
    }

    // 3. "The Day 4 settlement of Auth-A must be accepted."
    @Test
    fun `criterion 3 ACCEPTED - the Day 4 settlement of Auth-A is accepted`() {
        val ledger = streamUpTo("E5")

        assertEquals(Outcome.POSTED, ledger.events.single { it.event.id == "E5" }.outcome)
        assertEquals(AuthState.SETTLED, ledger.authState("Auth-A"))
        assertEquals(aed("-185.00"), ledger.entries.single { it.sourceEventId == "E5" }.amount)
        assertEquals(aed("465.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("0.00"), ledger.activeHolds(AED_ACCOUNT), "the whole 200.00 hold is released, 15.00 of it unused")
    }

    // 4. "Any settlement referencing an authorization ID not present in the ledger must be rejected
    //     and the funds must not leave the account."
    @Test
    fun `criterion 4 ACCEPTED - a settlement naming an unknown authorization is rejected and moves no money`() {
        val before = streamUpTo("E5")
        val ledger = streamUpTo("E6")

        val record = ledger.events.single { it.event.id == "E6" }
        assertEquals(Outcome.REJECTED, record.outcome)
        assertEquals(before.entries, ledger.entries, "not one entry was written")
        assertEquals(aed("465.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("465.00"), ledger.availableBalance(AED_ACCOUNT))
        assertTrue(ledger.closeDay().errors.any { it.startsWith("E6 rejected") }, "and it is reported as an error")

        // "Any": the rule is not special to Auth-Z or to Day 4.
        val other = ledger.submit(Settlement("X1", 5, AED_ACCOUNT, "Auth-Q", aed("0.01"), 5))
        assertEquals(Outcome.REJECTED, other.outcome)
    }

    // 5. "If Auth-B is approved, its hold reduces available balance but not ledger balance."
    @Test
    fun `criterion 5 ACCEPTED - an approved hold lowers available balance only, though in this stream Auth-B is declined`() {
        // As the stream is given the "if" is false: E7 arrives first on Day 5 and Auth-B is declined.
        val asGiven = streamUpTo("E8")
        assertEquals(AuthState.DECLINED, asGiven.authState("Auth-B"))
        assertEquals(aed("0.00"), asGiven.activeHolds(AED_ACCOUNT))

        // Without E7, Auth-B is approved, and then the criterion holds exactly as written.
        val withoutE7 = Ledger(Assignment.accounts)
        Assignment.events.filter { it.id in setOf("E1", "E2", "E3", "E4", "E5", "E6") }.forEach { withoutE7.submit(it) }
        withoutE7.closeDay()   // end of Day 4
        val ledgerBefore = withoutE7.ledgerBalance(AED_ACCOUNT)
        val entriesBefore = withoutE7.entries.size
        withoutE7.submit(Assignment.events.single { it.id == "E8" })

        assertEquals(AuthState.APPROVED, withoutE7.authState("Auth-B"))
        assertEquals(aed("465.00"), ledgerBefore)
        assertEquals(ledgerBefore, withoutE7.ledgerBalance(AED_ACCOUNT), "ledger balance untouched")
        assertEquals(aed("375.00"), withoutE7.availableBalance(AED_ACCOUNT), "available balance down by the 90.00 hold")
        assertEquals(entriesBefore, withoutE7.entries.size, "a hold writes no ledger entry")
    }

    // 6. "After E9, all balances and fees return to their pre-E7 values."
    @Test
    fun `criterion 6 REFUSED - E9 by itself restores neither balances nor fees, and the record never goes back`() {
        val beforeE7 = streamUpTo("E6").also { it.closeDay() }   // Day 5 has just opened, E7 has not arrived
        assertEquals(aed("465.00"), beforeE7.ledgerBalance(AED_ACCOUNT))
        assertTrue(beforeE7.feeEntries().isEmpty())

        // (a) Right after E9 the 620.00 is back and nothing else is: three fees stand, the balance is 75.00 short.
        val ledger = streamUpTo("E9")
        assertEquals(aed("390.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(listOf(2, 4, 5), ledger.daysWithFeeStanding())

        // (b) The net figures come back only because the Day 6 end-of-day run writes three more entries.
        //     That is a decision of this design (see AMBIGUITIES.md), not something E9 does.
        ledger.closeDay()
        assertTrue(ledger.daysWithFeeStanding().isEmpty())
        assertEquals(
            (1..4).map { beforeE7.closingBalance(AED_ACCOUNT, it) },
            (1..4).map { ledger.closingBalance(AED_ACCOUNT, it) },
        )
        assertEquals(aed("465.00"), ledger.closingBalance(AED_ACCOUNT, 5))

        // (c) And "return" is still the wrong word. Nothing was undone: the record only grew.
        assertEquals(beforeE7.entries, ledger.entries.take(beforeE7.entries.size), "every pre-E7 entry is still there, unchanged")
        assertEquals(6, ledger.feeEntries().size, "three fees and three reversals, where there were none")
        assertNotEquals(beforeE7.entries.size, ledger.entries.size)
        //     The Day 5 run reported -230.00 and three fees; that report stands as issued.
        assertEquals(aed("-230.00"), ledger.reports.single { it.day == 5 }.accounts.single { it.accountId == AED_ACCOUNT }.closing)
        //     Auth-B was declined because of E7 and stays declined.
        assertEquals(AuthState.DECLINED, ledger.authState("Auth-B"))
    }

    // 7. "The three BHD instalments in E10 must each be BHD 3.334."
    @Test
    fun `criterion 7 REFUSED - three instalments of 3,334 would credit 10,002, so they are 3,333 and 3,333 and 3,334`() {
        assertEquals(bhd("10.002"), listOf(bhd("3.334"), bhd("3.334"), bhd("3.334")).total(Currency.BHD), "2 fils from nowhere")

        val ledger = replay(Assignment.accounts, Assignment.events)
        val instalments = ledger.entries.filter { it.sourceEventId == "E10" }.map { it.amount }

        assertEquals(listOf(bhd("3.333"), bhd("3.333"), bhd("3.334")), instalments)
        assertEquals(bhd("10.000"), instalments.total(Currency.BHD), "exactly the amount E10 asked to credit")
    }

    // 8. "If the rounded daily interest accruals do not sum to the capitalized total, the remainder is
    //     discarded."
    @Test
    fun `criterion 8 REFUSED - no remainder is discarded, the accruals sum exactly to the capitalised credit`() {
        val ledger = replay(Assignment.accounts, Assignment.events)

        for (account in Assignment.accounts) {
            val accruals = ledger.interestSchedule(account.id, 6)
            val capitalised = ledger.entries.single { it.accountId == account.id && it.kind == EntryKind.INTEREST }.amount
            assertEquals(capitalised, accruals.total(account.currency), account.id)
        }
        // The remainder the criterion would throw away is real in this very stream: the exact interest
        // on ACC-001 is 1.018, six independently rounded days add up to 1.03. It is carried from day
        // to day instead, so the days add up to 1.02 and there is nothing left over.
        assertEquals(
            listOf("0.10", "0.10", "0.26", "0.19", "0.18", "0.19"),
            ledger.interestSchedule(AED_ACCOUNT, 6).map { it.format() },
        )
    }
}
