package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReversalTest {

    /**
     * Day 5 is open and holds a debit back-valued to Day 2. The reversals below arrive on the same
     * day, before any end-of-day run, so these tests see the reversal alone; what the fee run does
     * with an overdraft that survives the night is covered in FeeRunTest.
     */
    private fun ledgerWithBackValuedDebit(): Ledger {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1200.00"))
        ledger.submit(debit("E2", day = 1, amount = "950.00"))
        ledger.submit(debit("E7", day = 5, amount = "620.00", valueDate = 2))
        return ledger
    }

    @Test
    fun `a reversal posts the opposite entry and keeps the original`() {
        val ledger = ledgerWithBackValuedDebit()
        val record = ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 2))

        assertEquals(Outcome.POSTED, record.outcome)
        val original = ledger.entries.single { it.sourceEventId == "E7" }
        val compensating = ledger.entries.single { it.sourceEventId == "E9" }
        assertEquals(aed("-620.00"), original.amount)
        assertEquals(aed("620.00"), compensating.amount)
        assertEquals(EntryKind.REVERSAL, compensating.kind)
        assertEquals(original.seq, compensating.reversesSeq)
        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 2))
    }

    @Test
    fun `a reversal counts from its own value date`() {
        val ledger = ledgerWithBackValuedDebit()
        ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 5))

        assertEquals(aed("-370.00"), ledger.closingBalance(AED_ACCOUNT, 2), "days before the reversal's value date stay overdrawn")
        assertEquals(aed("-370.00"), ledger.closingBalance(AED_ACCOUNT, 4))
        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 5))
    }

    @Test
    fun `a reversal cannot be valued before the entry it reverses`() {
        // A debit valued Day 5, "reversed" with value Day 2, would add 620.00 to Days 2, 3 and 4:
        // money that was never in the account, earning interest.
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1200.00"))
        ledger.submit(debit("E7", day = 5, amount = "620.00", valueDate = 5))
        val entriesBefore = ledger.entries.size
        val record = ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 2))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertTrue("before the entry it reverses, which is valued Day 5" in record.detail, record.detail)
        assertEquals(entriesBefore, ledger.entries.size)
        assertEquals(aed("1200.00"), ledger.closingBalance(AED_ACCOUNT, 4))

        // Same value date, as in the brief's stream, is fine.
        assertEquals(Outcome.POSTED, ledger.submit(reversal("E10", day = 5, of = "E7", valueDate = 5)).outcome)
    }

    @Test
    fun `an event can be reversed only once`() {
        val ledger = ledgerWithBackValuedDebit()
        ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 2))
        val again = ledger.submit(reversal("E11", day = 5, of = "E7", valueDate = 2))

        assertEquals(Outcome.REJECTED, again.outcome)
        assertTrue("already been reversed" in again.detail)
        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 5))
    }

    @Test
    fun `there is nothing to reverse for an unknown or a rejected event`() {
        val ledger = newLedger()
        ledger.submit(credit("BAD", day = 1, amount = "0.00"))

        val unknown = ledger.submit(reversal("R1", day = 1, of = "E404"))
        val rejected = ledger.submit(reversal("R2", day = 1, of = "BAD"))

        assertEquals(Outcome.REJECTED, unknown.outcome)
        assertTrue("no event E404 to reverse" in unknown.detail)
        assertEquals(Outcome.REJECTED, rejected.outcome)
        assertTrue("nothing to reverse" in rejected.detail)
        assertTrue(ledger.entries.isEmpty())
    }

    @Test
    fun `a reversal cannot itself be reversed`() {
        val ledger = ledgerWithBackValuedDebit()
        ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 2))
        val record = ledger.submit(reversal("R2", day = 5, of = "E9"))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertTrue("only a credit or a debit can be reversed" in record.detail)
    }

    @Test
    fun `a reversal must name an event of its own account`() {
        val ledger = ledgerWithBackValuedDebit()
        val record = ledger.submit(Reversal("R1", 5, BHD_ACCOUNT, "E7", 5))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertTrue("belongs to another account" in record.detail)
    }

    @Test
    fun `reversing a credit posted in instalments mirrors every instalment`() {
        val ledger = newLedger()
        ledger.submit(Credit("E10", 5, BHD_ACCOUNT, bhd("10.000"), 5, instalments = 3))
        ledger.submit(Reversal("R1", 6, BHD_ACCOUNT, "E10", 5))

        assertEquals(6, ledger.entries.size)
        assertEquals(
            listOf(bhd("-3.333"), bhd("-3.333"), bhd("-3.334")),
            ledger.entries.filter { it.kind == EntryKind.REVERSAL }.map { it.amount },
        )
        assertEquals(bhd("0.000"), ledger.closingBalance(BHD_ACCOUNT, 5))
    }
}
