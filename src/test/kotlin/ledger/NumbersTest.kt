package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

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

}
