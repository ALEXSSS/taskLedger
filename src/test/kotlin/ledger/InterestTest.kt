package ledger

import java.math.BigDecimal
import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InterestTest {

    @Test
    fun `a day with a negative or zero closing balance earns nothing`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1000.00"))
        ledger.submit(debit("E2", day = 2, amount = "1000.00"))
        ledger.submit(debit("E3", day = 3, amount = "50.00"))
        ledger.closeRemainingDays()

        assertEquals(
            listOf("0.40", "0.00", "0.00", "0.00", "0.00", "0.00"),
            ledger.dailyAccruals(AED_ACCOUNT, 6).formatted(),
        )
        assertEquals(aed("0.40"), ledger.entries.single { it.kind == EntryKind.INTEREST }.amount)
    }

    @Test
    fun `BHD interest is computed and stored to three decimals`() {
        val ledger = newLedger()
        ledger.submit(Credit("E10", 5, BHD_ACCOUNT, bhd("10.000"), 5, instalments = 3))
        ledger.closeRemainingDays()

        assertEquals(
            listOf("0.000", "0.000", "0.000", "0.000", "0.004", "0.004"),
            ledger.dailyAccruals(BHD_ACCOUNT, 6).formatted(),
        )
        assertEquals(bhd("0.008"), ledger.entries.single { it.kind == EntryKind.INTEREST }.amount)
        assertEquals(bhd("10.008"), ledger.closingBalance(BHD_ACCOUNT, 6))
    }

    @Test
    fun `an account that earned nothing gets no interest entry`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))
        ledger.closeRemainingDays()

        assertTrue(ledger.entries.none { it.kind == EntryKind.INTEREST })
    }

    @Test
    fun `capitalised interest does not earn interest on the day it is credited`() {
        // The credit is 3,000.00. If Day 6 earned on it, it would accrue 501.20.
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1250000.00"))
        ledger.closeRemainingDays()

        assertEquals(List(6) { aed("500.00") }, ledger.dailyAccruals(AED_ACCOUNT, 6))
        assertEquals(aed("1253000.00"), ledger.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `an exact half fils goes to the even neighbour and is never lost`() {
        // 12.50 earns half a fils a day. The total is 0.5, 1.0, 1.5, 2.0, 2.5, 3.0 fils, rounded to 0, 1, 2, 2, 2, 3.
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "12.50"))
        ledger.closeRemainingDays()

        assertEquals(
            listOf("0.00", "0.01", "0.01", "0.00", "0.00", "0.01"),
            ledger.dailyAccruals(AED_ACCOUNT, 6).formatted(),
        )
    }

    @Test
    fun `whatever the balances, the accruals sum to the capitalised credit and stay within half a fils of the exact interest`() {
        val random = Random(20261226)
        repeat(200) { run ->
            val ledger = newLedger()
            var balance = 0L
            var exact = BigDecimal.ZERO
            for (day in 1..6) {
                val credit = random.nextLong(1, 500_000)
                val debit = random.nextLong(1, 500_000)
                ledger.submit(Credit("C$day", day, AED_ACCOUNT, Money(credit, Currency.AED), day))
                balance += credit
                if (day % 2 == 0 && debit <= balance) {
                    ledger.submit(Debit("D$day", day, AED_ACCOUNT, Money(debit, Currency.AED), day))
                    balance -= debit
                }
                exact += BigDecimal(balance) * BigDecimal("0.0004")
            }
            ledger.closeRemainingDays()

            val accruals = ledger.dailyAccruals(AED_ACCOUNT, 6)
            val credited = ledger.entries.filter { it.kind == EntryKind.INTEREST }.map { it.amount }.total(Currency.AED)
            assertEquals(credited, accruals.total(Currency.AED), "run $run")
            assertTrue(accruals.none { it.isNegative }, "run $run")
            assertTrue((BigDecimal(credited.minor) - exact).abs() <= BigDecimal("0.5"), "run $run: $credited against $exact fils")
        }
    }
}
