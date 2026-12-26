package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterestTest {

    private fun List<Money>.formatted(): List<String> = map { it.format() }

    @Test
    fun `the stream accrues interest on the restated balances and capitalises it once`() {
        val ledger = newLedger()
        ledger.submitAll(aedEvents())
        ledger.closeRemainingDays()

        val accruals = ledger.interestSchedule(AED_ACCOUNT, 6)
        assertEquals(listOf("0.10", "0.10", "0.26", "0.19", "0.18", "0.19"), accruals.formatted())

        val credit = ledger.entries.single { it.kind == EntryKind.INTEREST }
        assertEquals(aed("1.02"), credit.amount)
        assertEquals(accruals.total(Currency.AED), credit.amount, "the rounded daily accruals sum exactly to the capitalised total")
        assertEquals(6, credit.valueDate)
        assertEquals(6, credit.postedOn)
        assertEquals(aed("466.02"), ledger.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `rounding every day on its own would pay more than a fils too much`() {
        val ledger = newLedger()
        ledger.submitAll(aedEvents())
        ledger.closeRemainingDays()
        val credited = ledger.entries.single { it.kind == EntryKind.INTEREST }.amount.minor

        // What each day earns, in ten-thousandths of a fils, read off the ledger's own closing balances.
        val earned = (1..6).map { day ->
            val closing = ledger.closingBalance(AED_ACCOUNT, day).minor - if (day == 6) credited else 0
            if (closing > 0) closing * 4 else 0
        }
        assertEquals(listOf(100_000L, 100_000L, 260_000L, 186_000L, 186_000L, 186_000L), earned)
        assertEquals(1_018_000L, earned.sum(), "the exact interest: 101.8 fils")

        val roundedOneByOne = earned.sumOf { divideRoundHalfEven(it, 10_000) }
        assertEquals(103, roundedOneByOne, "three days each round 18.6 up to 19: 1.03 for 1.018 of interest")
        assertEquals(102, credited, "carried from day to day instead, it is 101.8 rounded once")
    }

    @Test
    fun `a day with a negative or zero closing balance earns nothing`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1000.00"))
        ledger.submit(debit("E2", day = 2, amount = "1000.00"))     // Day 2 closes at zero
        ledger.submit(debit("E3", day = 3, amount = "50.00"))       // Days 3 to 6 are overdrawn
        ledger.closeRemainingDays()

        assertEquals(listOf("0.40", "0.00", "0.00", "0.00", "0.00", "0.00"), ledger.interestSchedule(AED_ACCOUNT, 6).formatted())
        assertEquals(aed("0.40"), ledger.entries.single { it.kind == EntryKind.INTEREST }.amount)
    }

    @Test
    fun `accruals are restated when a back-valued entry changes the balances they were based on`() {
        val ledger = newLedger()
        ledger.submitAll(aedEvents())                      // E9 closes Day 5; Day 6 is still open
        val asKnownOnDayFive = ledger.reports.single { it.day == 5 }.accounts.single { it.accountId == AED_ACCOUNT }
        val asKnownOnDaySix = ledger.closeDay().accounts.single { it.accountId == AED_ACCOUNT }

        assertEquals(listOf("0.10", "0.00", "0.00", "0.00", "0.00"), asKnownOnDayFive.accruals.formatted())
        assertNull(asKnownOnDayFive.capitalised, "interest is capitalised only at the end of the window")
        assertEquals(listOf("0.10", "0.10", "0.26", "0.19", "0.18", "0.19"), asKnownOnDaySix.accruals.formatted())
        assertNotNull(asKnownOnDaySix.capitalised)
        assertEquals(aed("465.00"), asKnownOnDaySix.closingAfterFees)
        assertEquals(aed("466.02"), asKnownOnDaySix.closing)
    }

    @Test
    fun `BHD interest is computed and stored to three decimals`() {
        val ledger = newLedger()
        ledger.submit(Credit("E10", 5, BHD_ACCOUNT, bhd("10.000"), 5, instalments = 3))
        ledger.closeRemainingDays()

        assertEquals(
            listOf("0.000", "0.000", "0.000", "0.000", "0.004", "0.004"),
            ledger.interestSchedule(BHD_ACCOUNT, 6).formatted(),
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
        val ledger = newLedger()
        ledger.submitAll(aedEvents())
        ledger.closeRemainingDays()

        // Asked again after the credit of 1.02 is in the ledger, the schedule is unchanged.
        assertEquals(aed("1.02"), ledger.interestSchedule(AED_ACCOUNT, 6).total(Currency.AED))

        // 1.02 is too small to show the difference either way. Here the credit is 3,000.00, and a
        // Day 6 that earned on it would accrue 501.20 instead of 500.00.
        val large = newLedger()
        large.submit(credit("E1", day = 1, amount = "1250000.00"))
        large.closeRemainingDays()
        assertEquals(List(6) { aed("500.00") }, large.interestSchedule(AED_ACCOUNT, 6))
        assertEquals(aed("1253000.00"), large.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `an exact half fils goes to the even neighbour and is never lost`() {
        // AED 12.50 earns exactly half a fils a day: running total 0.5, 1.0, 1.5, 2.0, 2.5, 3.0 fils.
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "12.50"))
        ledger.closeRemainingDays()

        val accruals = ledger.interestSchedule(AED_ACCOUNT, 6)
        assertEquals(listOf("0.00", "0.01", "0.01", "0.00", "0.00", "0.01"), accruals.formatted())
        assertEquals(aed("0.03"), accruals.total(Currency.AED), "six halves make exactly three fils")
    }

    @Test
    fun `whatever the balances, the accruals sum to the capitalised credit and stay within half a fils of the exact interest`() {
        var seed = 20261226L
        fun nextAmount(): String {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            val fils = Math.floorMod(seed ushr 20, 500_000L) + 1
            return Money(fils, Currency.AED).format()
        }
        repeat(200) { run ->
            val ledger = newLedger()
            for (day in 1..6) {
                ledger.submit(credit("C$day", day = day, amount = nextAmount()))
                if (day % 2 == 0) ledger.submit(debit("D$day", day = day, amount = nextAmount()))
            }
            ledger.closeRemainingDays()

            val accruals = ledger.interestSchedule(AED_ACCOUNT, 6)
            val credited = ledger.entries.singleOrNull { it.kind == EntryKind.INTEREST }?.amount ?: aed("0.00")
            assertEquals(credited, accruals.total(Currency.AED), "run $run")
            assertTrue(accruals.none { it.isNegative }, "run $run: an accrual is never negative")

            val exactFils = (1..6).sumOf { day ->
                val closing = ledger.closingBalance(AED_ACCOUNT, day).minor - if (day == 6) credited.minor else 0
                if (closing > 0) closing * 4 / 10_000.0 else 0.0
            }
            assertTrue(Math.abs(credited.minor - exactFils) <= 0.5 + 1e-6, "run $run: $credited against $exactFils fils")
        }
    }
}
