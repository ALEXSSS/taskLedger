package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReversalTest {

    /** Day 5 is still open, so no fee has been assessed yet. */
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
    fun `a reversal must carry the value date of the entry it reverses`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1200.00"))
        ledger.submit(debit("E7", day = 5, amount = "620.00", valueDate = 3))
        val entriesBefore = ledger.entries.size

        // One day earlier, Day 2 would have 620.00 that was never there. Later, Days 3 and 4 would stay short.
        val earlier = ledger.submit(reversal("R1", day = 5, of = "E7", valueDate = 2))
        val later = ledger.submit(reversal("R2", day = 5, of = "E7", valueDate = 5))

        for (record in listOf(earlier, later)) {
            assertEquals(Outcome.REJECTED, record.outcome)
            assertTrue("must carry the value date of the entry it reverses, Day 3" in record.detail, record.detail)
        }
        assertEquals(entriesBefore, ledger.entries.size)
        assertEquals(Outcome.POSTED, ledger.submit(reversal("R3", day = 5, of = "E7", valueDate = 3)).outcome)
        assertEquals(aed("1200.00"), ledger.closingBalance(AED_ACCOUNT, 3))
    }

    @Test
    fun `an event can be reversed only once`() {
        val ledger = ledgerWithBackValuedDebit()
        ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 2))
        val again = ledger.submit(reversal("E11", day = 5, of = "E7", valueDate = 2))

        assertRejected(again, "already been reversed")
        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 5))
    }

    @Test
    fun `there is nothing to reverse for an unknown or a rejected event`() {
        val ledger = newLedger()
        ledger.submit(credit("BAD", day = 1, amount = "0.00"))

        val unknown = ledger.submit(reversal("R1", day = 1, of = "E404"))
        val rejected = ledger.submit(reversal("R2", day = 1, of = "BAD"))

        assertRejected(unknown, "no event E404 to reverse")
        assertRejected(rejected, "nothing to reverse")
        assertTrue(ledger.entries.isEmpty())
    }

    @Test
    fun `a reversal cannot itself be reversed`() {
        val ledger = ledgerWithBackValuedDebit()
        ledger.submit(reversal("E9", day = 5, of = "E7", valueDate = 2))
        val record = ledger.submit(reversal("R2", day = 5, of = "E9", valueDate = 2))

        assertRejected(record, "only a credit or a debit can be reversed")
    }

    @Test
    fun `a reversal must name an event of its own account`() {
        val ledger = ledgerWithBackValuedDebit()
        val record = ledger.submit(Reversal("R1", 5, BHD_ACCOUNT, "E7", 2))

        assertRejected(record, "belongs to another account")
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
