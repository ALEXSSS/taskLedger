package ledger

import java.math.BigDecimal
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LedgerTest {

    @Test
    fun `a back-valued debit changes the closing balance of every day it reaches`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1200.00"))
        ledger.submit(debit("E2", day = 1, amount = "950.00"))
        ledger.submit(credit("E4", day = 3, amount = "400.00"))
        val record = ledger.submit(debit("E7", day = 5, amount = "620.00", valueDate = 2))

        assertEquals(Outcome.POSTED, record.outcome)
        assertTrue("back-valued to Day 2" in record.detail)
        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 1))
        assertEquals(aed("-370.00"), ledger.closingBalance(AED_ACCOUNT, 2))
        assertEquals(aed("30.00"), ledger.closingBalance(AED_ACCOUNT, 3))
        assertEquals(aed("30.00"), ledger.closingBalance(AED_ACCOUNT, 5))

        assertEquals(5, ledger.entries.last().postedOn)
        assertEquals(2, ledger.entries.last().valueDate)
    }

    @Test
    fun `submitting an event for a later day closes the days in between`() {
        val ledger = newLedger()
        assertEquals(1, ledger.today)
        ledger.submit(credit("E1", day = 4, amount = "10.00"))
        assertEquals(4, ledger.today)
        ledger.closeRemainingDays()
        assertEquals(7, ledger.today)
    }

    @Test
    fun `an event booked on an earlier day is taken, with a late-arrival warning`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 6, amount = "10.00"))
        val late = ledger.submit(credit("E2", day = 5, amount = "5.00"))

        assertEquals(Outcome.POSTED, late.outcome)
        assertEquals(6, late.receivedOn)
        assertEquals("late arrival: booked Day 5, received on Day 6", late.warning)
        assertEquals(6, ledger.entries.last().postedOn)
        assertEquals(aed("5.00"), ledger.closingBalance(AED_ACCOUNT, 5))
    }

    @Test
    fun `an invalid event is recorded as rejected and writes nothing`() {
        val invalid = listOf(
            Credit("X1", 1, "ACC-404", aed("1.00"), 1) to "unknown account",
            Credit("X2", 1, AED_ACCOUNT, bhd("1.000"), 1) to "the amount is in BHD, the account in AED",
            credit("X3", day = 1, amount = "0.00") to "must be positive",
            credit("X4", day = 1, amount = "1.00", valueDate = 0) to "outside the Day 1..6 window",
            credit("X5", day = 1, amount = "1.00", valueDate = 7) to "forward value dates are not supported",
            Credit("X6", 1, BHD_ACCOUNT, bhd("0.002"), 1, instalments = 3) to "too small to split",
            credit("X7", day = 0, amount = "1.00", valueDate = 1) to "booked day 0 is outside the Day 1..6 window",
            credit("X8", day = 7, amount = "1.00", valueDate = 6) to "booked day 7 is outside the Day 1..6 window",
            Credit("X9", 6, "ACC-404", aed("1.00"), 6) to "unknown account",
            credit("X10", day = 6, amount = "0.00") to "must be positive",
            Credit("X11", 1, AED_ACCOUNT, aed("1.00"), 1, instalments = 0) to "at least one instalment",
        )
        val ledger = newLedger()
        for ((event, reason) in invalid) {
            val record = ledger.submit(event)
            assertEquals(Outcome.REJECTED, record.outcome, event.id)
            assertTrue(reason in record.detail, "${event.id}: ${record.detail}")
            assertEquals(1, record.receivedOn, event.id)
        }
        assertEquals(invalid.size, ledger.events.size, "every attempt is on record")
        assertTrue(ledger.entries.isEmpty())
        assertEquals(1, ledger.today, "a malformed event closes no day")
    }

    @Test
    fun `a settlement with no authorization is rejected but still closes the days before it`() {
        val ledger = newLedger()
        val record = ledger.submit(settlement("E6", day = 4, authId = "Auth-Z", amount = "180.00"))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertEquals(4, ledger.today)
        assertEquals(4, record.receivedOn)
    }

    @Test
    fun `an event id is accepted only once`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))
        val again = ledger.submit(credit("E1", day = 1, amount = "10.00"))

        assertRejected(again, "duplicate event id E1")
        assertEquals(aed("10.00"), ledger.ledgerBalance(AED_ACCOUNT))

        // A rejected event uses up its id too: the corrected one needs a new id.
        val refused = ledger.submit(debit("E2", day = 1, amount = "0.00"))
        val resent = ledger.submit(debit("E2", day = 1, amount = "5.00"))
        assertEquals(Outcome.REJECTED, refused.outcome)
        assertRejected(resent, "duplicate event id E2")
        assertEquals(aed("10.00"), ledger.ledgerBalance(AED_ACCOUNT))
    }

    @Test
    fun `nothing is accepted once the window is closed`() {
        val ledger = newLedger()
        ledger.closeRemainingDays()
        val record = ledger.submit(credit("E1", day = 6, amount = "10.00"))

        assertRejected(record, "window is closed")
        assertEquals(7, record.receivedOn)
        assertTrue(ledger.entries.isEmpty())
        val summary = renderSummary(ledger)
        assertTrue("Received after the window closed - in no day's block, so listed here" in summary.lines())
        assertTrue("  E1 rejected: the Day 1..6 window is closed" in summary.lines())
    }

    @Test
    fun `the event log and the journal only ever grow`() {
        val ledger = newLedger()
        val stream = listOf(
            credit("E1", day = 1, amount = "1200.00"),
            debit("E2", day = 1, amount = "950.00"),
            credit("BAD", day = 2, amount = "0.00"),
            debit("E7", day = 5, amount = "620.00", valueDate = 2),
            reversal("E9", day = 6, of = "E7", valueDate = 2),
        )
        var eventsBefore = emptyList<EventRecord>()
        var entriesBefore = emptyList<Entry>()
        for (event in stream) {
            ledger.submit(event)
            assertEquals(eventsBefore, ledger.events.dropLast(1), "one record more, and the earlier ones unchanged")
            assertEquals(entriesBefore, ledger.entries.take(entriesBefore.size))
            eventsBefore = ledger.events.toList()
            entriesBefore = ledger.entries.toList()
        }
        assertEquals((1..ledger.events.size).toList(), ledger.events.map { it.seq }, "no gaps in the event log")
        assertEquals((1..ledger.entries.size).toList(), ledger.entries.map { it.seq }, "no gaps in the journal")
    }

    @Test
    fun `callers cannot alter the event log or the journal`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))

        assertFailsWith<UnsupportedOperationException> { (ledger.entries as MutableList<Entry>).clear() }
        assertFailsWith<UnsupportedOperationException> { (ledger.events as MutableList<EventRecord>).clear() }
    }

    @Test
    fun `two accounts in the same currency do not affect each other`() {
        val ledger = Ledger(listOf(Account("A", Currency.AED), Account("B", Currency.AED)))
        ledger.submit(Debit("E1", 1, "A", aed("10.00"), 1))
        ledger.submit(Debit("E2", 1, "B", aed("10.00"), 1))
        ledger.closeDay()                                                      // a fee for each
        ledger.submit(Credit("E3", 2, "A", aed("1000.00"), 1))
        ledger.submit(Authorization("E4", 2, "A", "Auth-A", aed("900.00"), 2))
        ledger.closeDay()                                                      // only A gets it back

        assertEquals(listOf("990.00", "990.00"), ledger.closingBalances("A", 2).formatted())
        assertEquals(listOf("-35.00", "-60.00"), ledger.closingBalances("B", 2).formatted())
        assertEquals(aed("90.00"), ledger.availableBalance("A"))
        assertEquals(aed("-60.00"), ledger.availableBalance("B"))
        assertEquals(listOf(1, 1), ledger.report(1).accounts.map { it.feeEntries.size })
        assertEquals(
            ledger.feeEntries("A").first().seq,
            ledger.feeEntries("A").single { it.kind == EntryKind.FEE_REVERSAL }.reversesSeq,
        )
    }

    @Test
    fun `the ledger keeps its own copy of the accounts and the fees it is given`() {
        val accounts = mutableListOf(Account("A", Currency.AED))
        val fees = mutableMapOf(Currency.AED to aed("25.00"))
        val ledger = Ledger(accounts, LedgerConfig(overdraftFee = fees))
        accounts += Account("B", Currency.AED)
        fees[Currency.AED] = aed("-5.00")

        assertEquals(listOf("A"), ledger.accounts.map { it.id })
        assertEquals(aed("25.00"), ledger.config.overdraftFee[Currency.AED])
    }

    @Test
    fun `an account id is used once, so an account has only one currency`() {
        assertFailsWith<IllegalArgumentException> {
            Ledger(listOf(Account("ACC-001", Currency.AED), Account("ACC-001", Currency.BHD)))
        }
    }

    @Test
    fun `a configuration the ledger could not apply is refused`() {
        for (fee in listOf(aed("0.00"), aed("-25.00"), bhd("25.000"))) {
            assertFailsWith<IllegalArgumentException> { LedgerConfig(overdraftFee = mapOf(Currency.AED to fee)) }
        }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(lastDay = 0) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(interestPeriodDays = 0) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(dailyRate = BigDecimal("-0.0004")) }
    }
}
