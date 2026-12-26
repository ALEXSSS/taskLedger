package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Executable evidence for NUMBERS.md: what moves when a constant is halved, and what does not. */
class NumbersTest {

    private fun endOfDayFive(config: LedgerConfig): Ledger {
        val ledger = newLedger(config)
        ledger.submitAll(aedEvents().take(8))   // E1..E8
        ledger.closeDay()
        return ledger
    }

    @Test
    fun `half the overdraft fee moves the overdrawn balances but not which days are overdrawn`() {
        val halfFee = LedgerConfig(overdraftFee = mapOf(Currency.AED to aed("12.50")))

        val ledger = endOfDayFive(halfFee)
        assertEquals(listOf(2, 4, 5), ledger.feeEntries().map { it.valueDate }, "the same three days are charged")
        assertEquals(
            listOf("250.00", "-382.50", "17.50", "-180.00", "-192.50"),
            (1..5).map { ledger.closingBalance(AED_ACCOUNT, it).format() },
        )

        // Every fee is compensated on Day 6 whatever its size, so the final balance does not depend on it.
        val final = replay(Assignment.accounts, Assignment.events, halfFee)
        assertEquals(aed("466.02"), final.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `half the daily rate halves the interest as closely as whole fils allow`() {
        val halfRate = LedgerConfig(dailyRateNumerator = 2)
        val ledger = replay(Assignment.accounts, Assignment.events, halfRate)

        val accruals = ledger.interestSchedule(AED_ACCOUNT, 6)
        assertEquals(listOf("0.05", "0.05", "0.13", "0.09", "0.10", "0.09"), accruals.map { it.format() })
        assertEquals(aed("0.51"), accruals.total(Currency.AED), "exact 0.509, against 1.018 at the full rate")
    }

    @Test
    fun `the stream never produces an exact half fils, so the tie-breaking rule decides nothing here`() {
        val ledger = replay(Assignment.accounts, Assignment.events)
        for (account in Assignment.accounts) {
            var numerator = 0L   // running exact interest, in ten-thousandths of a fils
            for (day in 1..6) {
                val creditedToday = ledger.entries
                    .filter { it.accountId == account.id && it.kind == EntryKind.INTEREST && it.valueDate == day }
                    .sumOf { it.amount.minor }
                val base = ledger.closingBalance(account.id, day).minor - creditedToday
                if (base > 0) numerator += base * 4
                assertNotEquals(5_000L, numerator % 10_000, "${account.id} Day $day")
            }
        }
    }

    @Test
    fun `a back-value limit of half the window would admit the error and refuse its correction`() {
        val e7 = Assignment.events.single { it.id == "E7" }
        val e9 = Assignment.events.single { it.id == "E9" }
        val halfWindow = LedgerConfig().lastDay / 2

        assertEquals(3, e7.bookedDay - e7.valueDate, "E7 reaches back three days")
        assertEquals(4, e9.bookedDay - e9.valueDate, "its reversal reaches back four")
        assertTrue(e7.bookedDay - e7.valueDate <= halfWindow)
        assertTrue(e9.bookedDay - e9.valueDate > halfWindow)
    }

    @Test
    fun `a fee look-back of half the window would never see Day 2`() {
        val halfWindow = LedgerConfig().lastDay / 2
        val ledger = newLedger()
        ledger.submitAll(aedEvents().take(8))   // Day 5 is open, nothing assessed yet

        assertTrue(ledger.closingBalance(AED_ACCOUNT, 2).isNegative, "Day 2 is overdrawn")
        val oldestDaySeenOnDayFive = 5 - halfWindow + 1
        assertEquals(3, oldestDaySeenOnDayFive)
        assertTrue(2 < oldestDaySeenOnDayFive, "and a three-day look-back on Day 5 starts at Day 3")
    }
}
