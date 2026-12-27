package ledger

import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeeRunTest {

    @Test
    fun `a negative closing balance is charged one fee, value-dated to that day`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))
        ledger.submit(debit("E2", day = 1, amount = "30.00"))
        assertTrue(ledger.feeEntries().isEmpty(), "fees are assessed at the end of the day, not before")

        val account = ledger.closeAndReport().aedAccount()

        val fee = ledger.feeEntries().single()
        assertEquals(EntryKind.FEE, fee.kind)
        assertEquals(aed("-25.00"), fee.amount)
        assertEquals(1, fee.valueDate)
        assertEquals(1, fee.postedOn)
        assertEquals(aed("-20.00"), fee.closingWithoutFee)
        assertEquals(aed("-20.00"), account.closingBeforeFees)
        assertEquals(listOf(fee), account.feeEntries)
        assertEquals(aed("-45.00"), account.closingAfterFees)
    }

    @Test
    fun `a balance of exactly zero is not overdrawn`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))
        ledger.submit(debit("E2", day = 1, amount = "10.00"))
        ledger.closeRemainingDays()

        assertTrue(ledger.feeEntries().isEmpty())
    }

    @Test
    fun `one fils below zero is overdrawn`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))
        ledger.submit(debit("E2", day = 1, amount = "10.01"))
        ledger.closeDay()

        assertEquals(listOf(1), ledger.feeEntries().map { it.valueDate })
    }

    @Test
    fun `a hold never causes a fee - the fee looks at the ledger balance, not the available balance`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "250.00"))
        ledger.submit(authorization("E2", day = 1, authId = "Auth-A", amount = "200.00"))
        ledger.submit(debit("E3", day = 1, amount = "100.00"))
        ledger.closeDay()

        assertEquals(aed("150.00"), ledger.closingBalance(AED_ACCOUNT, 1))
        assertEquals(aed("-50.00"), ledger.availableBalance(AED_ACCOUNT))
        assertTrue(ledger.feeEntries().isEmpty())
    }

    @Test
    fun `a fee is given back when the day comes back to exactly zero`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))
        ledger.closeDay()
        ledger.submit(credit("E2", day = 2, amount = "10.00", valueDate = 1))
        ledger.closeDay()

        assertEquals(listOf(EntryKind.FEE, EntryKind.FEE_REVERSAL), ledger.feeEntries().map { it.kind })
        assertEquals(aed("0.00"), ledger.closingBalance(AED_ACCOUNT, 2))
    }

    @Test
    fun `each overdrawn day is charged exactly once however often it is looked at again`() {
        val ledger = newLedger()
        // A debit valued Day 1 every day, so that every run looks at all days again.
        (1..6).forEach { ledger.submit(debit("E$it", day = it, amount = "10.00", valueDate = 1)) }
        ledger.closeRemainingDays()

        assertEquals(listOf(1, 2, 3, 4, 5, 6), ledger.feeEntries().map { it.valueDate })
        assertTrue(ledger.feeEntries().all { it.kind == EntryKind.FEE })
        assertEquals(aed("-210.00"), ledger.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `the run starts at the earliest value date that arrived, whatever the order of arrival`() {
        for (valueDates in listOf(listOf(1, 3), listOf(3, 1))) {
            val ledger = newLedger()
            ledger.submit(credit("E1", day = 1, amount = "10.00"))
            ledger.submit(credit("E2", day = 2, amount = "500.00"))
            ledger.closeThrough(3)
            valueDates.forEach { ledger.submit(debit("D$it", day = 4, amount = "20.00", valueDate = it)) }
            ledger.closeDay()

            // Only Day 1 is overdrawn: 10.00 - 20.00. From Day 2 on there is another 500.00.
            assertEquals(listOf(1), ledger.feeEntries().map { it.valueDate }, "arrival order $valueDates")
        }
    }

    @Test
    fun `after every end of day exactly the overdrawn days are charged`() {
        val random = Random(20261227)
        var givenBack = 0
        repeat(300) { stream ->
            val ledger = newLedger()
            for (day in 1..6) {
                repeat(random.nextInt(4)) { n ->
                    val id = "S$stream-$day-$n"
                    val amount = Money(random.nextLong(1, 20_000), Currency.AED)
                    val valueDate = random.nextInt(1, day + 1)
                    ledger.submit(
                        if (random.nextBoolean()) Credit(id, day, AED_ACCOUNT, amount, valueDate)
                        else Debit(id, day, AED_ACCOUNT, amount, valueDate),
                    )
                }
                ledger.closeDay()
                for (past in 1..day) {
                    val fee = ledger.netFee(AED_ACCOUNT, past)
                    val overdrawn = (ledger.closingBalance(AED_ACCOUNT, past) - fee).isNegative
                    assertEquals(if (overdrawn) aed("-25.00") else aed("0.00"), fee, "stream $stream, Day $past after Day $day")
                }
            }
            givenBack += ledger.feeEntries().count { it.kind == EntryKind.FEE_REVERSAL }
        }
        assertTrue(givenBack > 100, "the streams must also give fees back")
    }

    @Test
    fun `a fee counts in the following day's closing balance and can itself keep the account overdrawn`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))      // Day 1: -10.00, with the fee -35.00
        ledger.submit(credit("E2", day = 2, amount = "20.00"))     // Day 2: -15.00, only because of that fee
        ledger.closeRemainingDays()

        assertEquals(aed("-35.00"), ledger.closingBalance(AED_ACCOUNT, 1))
        assertEquals(aed("-25.00"), ledger.netFee(AED_ACCOUNT, 2))
    }

    @Test
    fun `a new credit does not give back the fees of earlier days`() {
        // Not a reversal of E7 but a new credit of the same amount, valued the day it arrives.
        val ledger = streamUpTo("E8")
        ledger.submit(credit("C9", day = 6, amount = "620.00"))
        val account = ledger.closeAndReport().aedAccount()

        assertEquals(listOf(2, 4, 5), ledger.feeEntries().map { it.valueDate })
        assertTrue(ledger.feeEntries().none { it.kind == EntryKind.FEE_REVERSAL })
        assertEquals(aed("390.00"), account.closingAfterFees, "465.00 less three fees")
    }

    @Test
    fun `a fee that was given back is charged again if the day is overdrawn again`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))
        ledger.closeDay()
        ledger.submit(credit("E2", day = 2, amount = "50.00", valueDate = 1))
        ledger.closeDay()
        ledger.submit(debit("E3", day = 3, amount = "60.00", valueDate = 1))
        ledger.closeDay()
        ledger.submit(credit("E4", day = 4, amount = "60.00", valueDate = 1))
        ledger.closeDay()

        val forDayOne = ledger.feeEntries().filter { it.valueDate == 1 }
        assertEquals(
            listOf(EntryKind.FEE, EntryKind.FEE_REVERSAL, EntryKind.FEE, EntryKind.FEE_REVERSAL),
            forDayOne.map { it.kind },
        )
        assertEquals(listOf(forDayOne[0].seq, forDayOne[2].seq), listOf(forDayOne[1].reversesSeq, forDayOne[3].reversesSeq))
    }

    @Test
    fun `a fee caused only by an earlier fee is given back together with it`() {
        // With 375.00 on Day 3 instead of 400.00, Day 3 is overdrawn only because of the Day 2 fee.
        val ledger = newLedger()
        ledger.submitAll(Assignment.events.map { if (it.id == "E4") credit("E4", day = 3, amount = "375.00") else it })
        val dayFive = ledger.report(5).aedAccount()
        assertEquals(listOf(2, 3, 4, 5), dayFive.feeEntries.map { it.valueDate })
        assertEquals(aed("-280.00"), dayFive.closingAfterFees)

        val daySix = ledger.closeAndReport().aedAccount()

        assertEquals(listOf(2, 3, 4, 5), daySix.feeEntries.map { it.valueDate })
        assertTrue(daySix.feeEntries.all { it.kind == EntryKind.FEE_REVERSAL })
        assertEquals(aed("440.00"), daySix.closingAfterFees)
    }

    @Test
    fun `interest credited on a day counts before the fee of that day is decided`() {
        // Five days at 1,000.00 earn 2.00, credited on Day 6. A day at -0.50 then closes at +1.50, one at -3.00 at -1.00.
        for ((debited, closing, fee) in listOf(Triple("1000.50", "1.50", null), Triple("1003.00", "-26.00", "-1.00"))) {
            val ledger = newLedger()
            ledger.submit(credit("E1", day = 1, amount = "1000.00"))
            ledger.submit(debit("E2", day = 6, amount = debited))
            val account = ledger.closeAndReport().aedAccount()

            assertEquals(aed("2.00"), account.interestCredit?.amount)
            assertEquals(aed(closing), account.closing)
            assertEquals(listOfNotNull(fee), account.feeEntries.map { it.closingWithoutFee?.format() })
        }
    }

    @Test
    fun `an overdrawn account in a currency with no defined fee is reported once per day, not charged`() {
        val ledger = newLedger()
        ledger.submit(Debit("E1", 1, BHD_ACCOUNT, bhd("1.000"), 1))
        val dayOne = ledger.closeAndReport()
        ledger.submit(Debit("E2", 2, BHD_ACCOUNT, bhd("1.000"), 1))   // Day 1 goes from -1.000 to -2.000
        val dayTwo = ledger.closeAndReport()

        assertTrue(ledger.feeEntries(BHD_ACCOUNT).isEmpty())
        assertEquals(
            listOf("ACC-002: Day 1 closes at -1.000 but no overdraft fee is defined for BHD; none assessed"),
            dayOne.errors,
        )
        assertEquals(
            listOf("ACC-002: Day 2 closes at -2.000 but no overdraft fee is defined for BHD; none assessed"),
            dayTwo.errors,
            "Day 1 is not reported a second time",
        )
    }

    @Test
    fun `an overdrawn day in a currency with no fee is reported with its balance after the interest`() {
        // Day 6 closes at -3.000 before the interest of 2.000 and at -1.000 after it.
        val ledger = newLedger()
        ledger.submit(Credit("B1", 1, BHD_ACCOUNT, bhd("1000.000"), 1))
        ledger.submit(Debit("B2", 6, BHD_ACCOUNT, bhd("1003.000"), 6))
        assertEquals(
            listOf("ACC-002: Day 6 closes at -1.000 but no overdraft fee is defined for BHD; none assessed"),
            ledger.closeAndReport().errors,
        )
    }

    @Test
    fun `a day in a currency with no fee is reported again if it is overdrawn again`() {
        val ledger = newLedger()
        ledger.submit(Debit("B1", 1, BHD_ACCOUNT, bhd("1.000"), 1))
        ledger.closeDay()
        ledger.submit(Credit("B2", 2, BHD_ACCOUNT, bhd("1.000"), 1))
        assertTrue(ledger.closeAndReport().errors.isEmpty())
        ledger.submit(Debit("B3", 3, BHD_ACCOUNT, bhd("1.000"), 1))
        assertEquals(
            (1..3).map { "ACC-002: Day $it closes at -1.000 but no overdraft fee is defined for BHD; none assessed" },
            ledger.closeAndReport().errors,
        )
    }
}
