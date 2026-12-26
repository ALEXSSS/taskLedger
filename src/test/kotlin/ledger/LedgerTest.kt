package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LedgerTest {

    @Test
    fun `a closing balance counts every entry valued on or before that day`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1200.00"))
        ledger.submit(debit("E2", day = 1, amount = "950.00"))
        ledger.submit(credit("E4", day = 3, amount = "400.00"))

        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 1))
        assertEquals(aed("250.00"), ledger.closingBalance(AED_ACCOUNT, 2))
        assertEquals(aed("650.00"), ledger.closingBalance(AED_ACCOUNT, 3))
        assertEquals(bhd("0.000"), ledger.closingBalance(BHD_ACCOUNT, 3))
    }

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

        val entry = ledger.entries.last()
        assertEquals(5, entry.postedOn, "written on the day it arrived")
        assertEquals(2, entry.valueDate, "but counted from its value date")
    }

    @Test
    fun `an event cannot be valued after the day it is booked`() {
        val ledger = newLedger()
        val record = ledger.submit(credit("E1", day = 1, amount = "100.00", valueDate = 3))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertTrue("forward value dates are not supported" in record.detail)
        assertTrue(ledger.entries.isEmpty())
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
        assertEquals(listOf("late arrival: booked Day 5, received on Day 6"), late.warnings)
        assertEquals(6, ledger.entries.last().postedOn)
        assertEquals(aed("5.00"), ledger.closingBalance(AED_ACCOUNT, 5))
    }

    @Test
    fun `an invalid event is recorded as rejected and writes nothing`() {
        val invalid = listOf(
            Credit("X1", 1, "ACC-404", aed("1.00"), 1) to "unknown account",
            Credit("X2", 1, AED_ACCOUNT, bhd("1.000"), 1) to "BHD amount on a AED account",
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
        assertTrue(ledger.entries.isEmpty(), "and none of them posted anything")
        assertEquals(1, ledger.today, "a malformed event does not move the clock, whatever day it claims")
        assertTrue(ledger.reports.isEmpty(), "so no day was closed behind anybody's back")
    }

    @Test
    fun `a well-formed event that the books refuse still moves the clock to its day`() {
        // A settlement for an unknown authorization is a real event of Day 4: time has moved on.
        val ledger = newLedger()
        val record = ledger.submit(Settlement("E6", 4, AED_ACCOUNT, "Auth-Z", aed("180.00"), 4))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertEquals(4, ledger.today)
        assertEquals(4, record.receivedOn)
    }

    @Test
    fun `an event id is accepted only once`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))
        val again = ledger.submit(credit("E1", day = 1, amount = "10.00"))

        assertEquals(Outcome.REJECTED, again.outcome)
        assertTrue("duplicate event id E1" in again.detail)
        assertEquals(aed("10.00"), ledger.ledgerBalance(AED_ACCOUNT))

        // A rejected event uses up its id as well: the log keeps every event, and its ids stay unique.
        // A corrected event has to come under a new id.
        val refused = ledger.submit(debit("E2", day = 1, amount = "0.00"))
        val resent = ledger.submit(debit("E2", day = 1, amount = "5.00"))
        assertEquals(Outcome.REJECTED, refused.outcome)
        assertEquals(Outcome.REJECTED, resent.outcome)
        assertTrue("duplicate event id E2" in resent.detail)
        assertEquals(aed("10.00"), ledger.ledgerBalance(AED_ACCOUNT))
    }

    @Test
    fun `nothing is accepted once the window is closed`() {
        val ledger = newLedger()
        ledger.closeRemainingDays()
        val record = ledger.submit(credit("E1", day = 6, amount = "10.00"))

        assertEquals(Outcome.REJECTED, record.outcome)
        assertTrue("window is closed" in record.detail)
        assertEquals(7, record.receivedOn)
        assertTrue(ledger.entries.isEmpty())
        // It belongs to no day's block, so the summary lists it.
        val summary = renderSummary(ledger)
        assertTrue("Received after the window closed - in no day's block, so listed here" in summary.lines())
        assertTrue("  E1 rejected: the Day 1..6 window is closed" in summary.lines())
    }

    @Test
    fun `a stray event stamped with a day beyond the window cannot close the window`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1200.00"))
        val stray = ledger.submit(credit("E99", day = 7, amount = "5.00", valueDate = 6))
        val next = ledger.submit(debit("E2", day = 1, amount = "950.00"))

        assertEquals(Outcome.REJECTED, stray.outcome)
        assertEquals(1, ledger.today, "Day 1 is still open")
        assertTrue(ledger.reports.isEmpty())
        assertEquals(Outcome.POSTED, next.outcome, "and the stream carries on as if the stray event had not come")
        assertEquals(aed("250.00"), ledger.ledgerBalance(AED_ACCOUNT))
    }

    @Test
    fun `a credit in instalments posts one entry per instalment and loses nothing`() {
        val ledger = newLedger()
        val record = ledger.submit(Credit("E10", 5, BHD_ACCOUNT, bhd("10.000"), 5, instalments = 3))

        assertEquals(Outcome.POSTED, record.outcome)
        assertEquals(listOf(bhd("3.333"), bhd("3.333"), bhd("3.334")), ledger.entries.map { it.amount })
        assertEquals(bhd("10.000"), ledger.closingBalance(BHD_ACCOUNT, 5))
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
            assertEquals(eventsBefore, ledger.events.take(eventsBefore.size), "earlier event records are untouched")
            assertEquals(entriesBefore, ledger.entries.take(entriesBefore.size), "earlier entries are untouched")
            assertEquals(eventsBefore.size + 1, ledger.events.size, "exactly one record per event, rejected or not")
            eventsBefore = ledger.events.toList()
            entriesBefore = ledger.entries.toList()
        }
        assertEquals((1..ledger.entries.size).toList(), ledger.entries.map { it.seq }, "no gaps in the journal")
    }

    @Test
    fun `callers cannot alter the event log or the journal`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))

        @Suppress("UNCHECKED_CAST")
        val entries = ledger.entries as MutableList<Entry>
        @Suppress("UNCHECKED_CAST")
        val events = ledger.events as MutableList<EventRecord>
        assertFailsWith<UnsupportedOperationException> { entries.clear() }
        assertFailsWith<UnsupportedOperationException> { entries.removeAt(0) }
        assertFailsWith<UnsupportedOperationException> { events.clear() }
        assertEquals(1, ledger.entries.size)
    }

    @Test
    fun `the lists inside a record or a day report cannot be altered either`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 2, amount = "10.00"))
        val late = ledger.submit(credit("E2", day = 1, amount = "5.00"))
        val report = ledger.closeDay()

        @Suppress("UNCHECKED_CAST")
        fun <T> List<T>.forced() = this as MutableList<T>
        assertFailsWith<UnsupportedOperationException> { late.warnings.forced().clear() }
        assertFailsWith<UnsupportedOperationException> { report.events.forced().clear() }
        assertFailsWith<UnsupportedOperationException> { report.errors.forced().add("x") }
        assertFailsWith<UnsupportedOperationException> { report.accounts.forced().clear() }
        assertFailsWith<UnsupportedOperationException> { report.accounts.first().closings.forced().clear() }
        assertFailsWith<UnsupportedOperationException> { report.accounts.first().uncharged.forced().add(1) }
        assertFailsWith<UnsupportedOperationException> { ledger.accounts.forced().clear() }
        assertEquals(listOf("late arrival: booked Day 1, received on Day 2"), late.warnings)

        // The ledger keeps its own copy of the accounts it was given.
        val given = mutableListOf(Account("ACC-009", Currency.AED))
        val own = Ledger(given)
        given.clear()
        assertEquals(1, own.accounts.size)
    }

    @Test
    fun `two accounts cannot share an id`() {
        assertFailsWith<IllegalArgumentException> {
            Ledger(listOf(Account("ACC-001", Currency.AED), Account("ACC-001", Currency.BHD)))
        }
    }

    @Test
    fun `a configuration the ledger could not apply is refused`() {
        // A fee of zero would be written again at every run; a fee in another currency cannot be posted.
        assertFailsWith<IllegalArgumentException> { LedgerConfig(overdraftFee = mapOf(Currency.AED to aed("0.00"))) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(overdraftFee = mapOf(Currency.BHD to aed("25.00"))) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(overdraftFee = mapOf(Currency.AED to aed("-25.00"))) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(lastDay = 0) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(dailyRateNumerator = -1) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(dailyRateDenominator = 0) }
        assertFailsWith<IllegalArgumentException> { LedgerConfig(dailyRateDenominator = -10_000) }

        // Checked once, so it keeps its own copy: a caller cannot slip a zero fee in afterwards.
        val given = mutableMapOf(Currency.AED to aed("25.00"))
        val config = LedgerConfig(overdraftFee = given)
        given[Currency.AED] = aed("0.00")
        assertEquals(aed("25.00"), config.overdraftFee[Currency.AED])
    }
}
