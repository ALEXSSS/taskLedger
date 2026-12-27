package ledger

import java.math.BigDecimal
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The figures in NUMBERS.md for a fee and a rate of half the size. */
class NumbersTest {

    @Test
    fun `half the overdraft fee moves the overdrawn balances but not which days are overdrawn`() {
        val halfFee = LedgerConfig(overdraftFee = mapOf(Currency.AED to aed("12.50")))

        val dayFive = streamUpTo("E8", halfFee)
        dayFive.closeDay()
        assertEquals(listOf(2, 4, 5), dayFive.feeEntries().map { it.valueDate })
        assertEquals(
            listOf("250.00", "-382.50", "17.50", "-180.00", "-192.50"),
            dayFive.closingBalances(AED_ACCOUNT, 5).formatted(),
        )

        // All fees are given back on Day 6, so the final balance does not depend on their size.
        val end = replay(Assignment.accounts, Assignment.events, halfFee)
        assertEquals(aed("466.02"), end.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `half the daily rate halves the interest as closely as whole fils allow`() {
        val ledger = replay(Assignment.accounts, Assignment.events, LedgerConfig(dailyRate = BigDecimal("0.0002")))

        val accruals = ledger.dailyAccruals(AED_ACCOUNT, 6)
        assertEquals(listOf("0.05", "0.05", "0.13", "0.09", "0.10", "0.09"), accruals.formatted())
        assertEquals(aed("0.51"), accruals.total(Currency.AED), "exactly 0.509")
    }

    @Test
    fun `the stream never produces an exact half fils, so the tie-breaking rule decides nothing here`() {
        val dailyRate = BigDecimal("0.0004")
        for (account in replay(Assignment.accounts, Assignment.events).report(6).accounts) {
            val earning = account.closings.dropLast(1) + account.closingAfterFees   // Day 6 earns before its credit
            val exactTotals = earning.runningFold(BigDecimal.ZERO) { sum, closing -> sum + BigDecimal(closing.minor) * dailyRate }
            assertTrue(exactTotals.none { it.remainder(BigDecimal.ONE).compareTo(BigDecimal("0.5")) == 0 }, "$exactTotals")
        }
    }
}
