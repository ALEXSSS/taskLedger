package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeeRunTest {

    @Test
    fun `a negative closing balance is charged one fee, value-dated to that day`() {
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "10.00"))
        ledger.submit(debit("E2", day = 1, amount = "30.00"))
        assertTrue(ledger.feeEntries().isEmpty(), "fees are assessed at the end of the day, not before")

        val report = ledger.closeDay()

        val fee = ledger.feeEntries().single()
        assertEquals(EntryKind.FEE, fee.kind)
        assertEquals(aed("-25.00"), fee.amount)
        assertEquals(1, fee.valueDate)
        assertEquals(1, fee.postedOn)
        val account = report.accounts.single { it.accountId == AED_ACCOUNT }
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
        ledger.submit(debit("E3", day = 1, amount = "100.00"))   // ledger 150.00, available -50.00
        ledger.closeDay()

        assertEquals(aed("150.00"), ledger.closingBalance(AED_ACCOUNT, 1))
        assertEquals(aed("-50.00"), ledger.availableBalance(AED_ACCOUNT))
        assertTrue(ledger.feeEntries().isEmpty(), "the day closed above zero, whatever is on hold")
    }

    @Test
    fun `a fee is given back when the day comes back to exactly zero`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))
        ledger.closeDay()                                                        // Day 1: -10.00, charged
        ledger.submit(credit("E2", day = 2, amount = "10.00", valueDate = 1))
        ledger.closeDay()                                                        // Day 1: 0.00 leaving its fee aside

        assertEquals(listOf(EntryKind.FEE, EntryKind.FEE_REVERSAL), ledger.feeEntries().map { it.kind })
        assertTrue(ledger.netFee(AED_ACCOUNT, 1).isZero, "zero is not overdrawn, so the fee does not stand")
        assertEquals(aed("0.00"), ledger.closingBalance(AED_ACCOUNT, 2))
    }

    @Test
    fun `each overdrawn day is charged exactly once however often it is looked at again`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))
        ledger.closeRemainingDays()   // Day 1 is re-evaluated at the end of each of the six days

        assertEquals(listOf(1, 2, 3, 4, 5, 6), ledger.feeEntries().map { it.valueDate })
        assertTrue(ledger.feeEntries().all { it.kind == EntryKind.FEE })
        assertEquals(aed("-160.00"), ledger.closingBalance(AED_ACCOUNT, 6))
    }

    @Test
    fun `a fee counts in the following day's closing balance and can itself keep the account overdrawn`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))      // Day 1: -10.00, fee -> -35.00
        ledger.submit(credit("E2", day = 2, amount = "20.00"))     // Day 2: -15.00, overdrawn only because of the Day 1 fee
        ledger.closeRemainingDays()

        assertEquals(aed("-35.00"), ledger.closingBalance(AED_ACCOUNT, 1))
        assertEquals(1, ledger.feeEntries().count { it.valueDate == 2 }, "the brief's rule, read literally, charges Day 2 as well")
    }

    @Test
    fun `a back-valued debit is charged for the past days it overdraws, at the next end of day`() {
        val ledger = newLedger()
        ledger.submitAll(aedEvents().take(8))   // E1..E8: Days 1 to 4 are closed, Day 5 is open
        assertEquals(5, ledger.today)
        assertTrue(ledger.feeEntries().isEmpty(), "nothing was overdrawn when Days 1 to 4 were closed")

        val report = ledger.closeDay()

        val fees = ledger.feeEntries()
        assertEquals(listOf(2, 4, 5), fees.map { it.valueDate }, "Day 3 stays at +5.00 after the Day 2 fee")
        assertTrue(fees.all { it.postedOn == 5 && it.kind == EntryKind.FEE })
        assertEquals(
            listOf("250.00", "-395.00", "5.00", "-205.00", "-230.00"),
            (1..5).map { ledger.closingBalance(AED_ACCOUNT, it).format() },
        )
        val account = report.accounts.single { it.accountId == AED_ACCOUNT }
        assertEquals(aed("-155.00"), account.closingBeforeFees)
        assertEquals(aed("-230.00"), account.closingAfterFees)
        // What each fee was decided on: the day's closing balance leaving its own fee aside.
        assertEquals(listOf("-370.00", "-180.00", "-205.00"), account.feeBasis.map { it.format() })
    }

    @Test
    fun `when the reason for a fee disappears the fee is compensated, never deleted`() {
        val ledger = newLedger()
        ledger.submitAll(aedEvents())           // E9 reverses E7 with value Day 2; Day 6 is still open
        val assessed = ledger.feeEntries()
        assertEquals(listOf(2, 4, 5), assessed.map { it.valueDate })

        val report = ledger.closeDay()          // end of Day 6

        val reversals = ledger.feeEntries().filter { it.kind == EntryKind.FEE_REVERSAL }
        assertEquals(listOf(2, 4, 5), reversals.map { it.valueDate })
        assertEquals(assessed.map { it.seq }, reversals.map { it.reversesSeq }, "each reversal points at the fee it compensates")
        assertTrue(reversals.all { it.amount == aed("25.00") && it.postedOn == 6 })
        assertEquals(assessed, ledger.feeEntries().filter { it.kind == EntryKind.FEE }, "the assessed fees are still on record")
        assertTrue((1..6).all { ledger.netFee(AED_ACCOUNT, it).isZero })
        assertEquals(
            listOf("250.00", "250.00", "650.00", "465.00", "465.00"),
            (1..5).map { ledger.closingBalance(AED_ACCOUNT, it).format() },
        )
        assertEquals(aed("465.00"), report.accounts.single { it.accountId == AED_ACCOUNT }.closingAfterFees)
    }

    @Test
    fun `money that comes back valued later leaves the fees of the earlier days standing`() {
        // Not a reversal of E7 but a fresh credit of the same amount, valued the day it arrives.
        val ledger = newLedger()
        ledger.submitAll(aedEvents().take(8))
        ledger.submit(credit("C9", day = 6, amount = "620.00"))
        val report = ledger.closeDay()

        assertEquals(listOf(2, 4, 5), ledger.feeEntries().map { it.valueDate })
        assertTrue(ledger.feeEntries().none { it.kind == EntryKind.FEE_REVERSAL })
        assertEquals(
            aed("390.00"),
            report.accounts.single { it.accountId == AED_ACCOUNT }.closingAfterFees,
            "465.00 less three fees",
        )
    }

    @Test
    fun `a fee that was compensated can be assessed again if the day is overdrawn again`() {
        val ledger = newLedger()
        ledger.submit(debit("E1", day = 1, amount = "10.00"))
        ledger.closeDay()                                                    // fee for Day 1
        ledger.submit(credit("E2", day = 2, amount = "50.00", valueDate = 1))
        ledger.closeDay()                                                    // Day 1 restated to +40.00: fee reversed
        ledger.submit(debit("E3", day = 3, amount = "60.00", valueDate = 1))
        ledger.closeDay()                                                    // Day 1 restated to -20.00: fee again

        val forDayOne = ledger.feeEntries().filter { it.valueDate == 1 }
        assertEquals(listOf(EntryKind.FEE, EntryKind.FEE_REVERSAL, EntryKind.FEE), forDayOne.map { it.kind })
        assertEquals(aed("-25.00"), ledger.netFee(AED_ACCOUNT, 1), "one fee stands, never two")
    }

    @Test
    fun `fees that exist only because of an earlier fee are unwound together with it`() {
        // With 375.00 instead of 400.00 on Day 3, Day 3 is at +5.00 before the Day 2 fee and at -20.00
        // after it: overdrawn by the fee alone, so it is charged too.
        val ledger = newLedger()
        ledger.submitAll(aedEvents().map { if (it.id == "E4") credit("E4", day = 3, amount = "375.00") else it })
        val dayFive = ledger.reports.single { it.day == 5 }.accounts.single { it.accountId == AED_ACCOUNT }
        assertEquals(listOf(2, 3, 4, 5), dayFive.feeEntries.map { it.valueDate })
        assertEquals(aed("-280.00"), dayFive.closingAfterFees)

        val daySix = ledger.closeDay().accounts.single { it.accountId == AED_ACCOUNT }

        assertEquals(listOf(2, 3, 4, 5), daySix.feeEntries.map { it.valueDate })
        assertTrue(daySix.feeEntries.all { it.kind == EntryKind.FEE_REVERSAL })
        assertTrue((1..6).all { ledger.netFee(AED_ACCOUNT, it).isZero }, "one run is enough: no fee is left standing")
        assertEquals(aed("440.00"), daySix.closingAfterFees)
    }

    @Test
    fun `a last-day fee does not stand if the interest credited that day lifts the day out of overdraft`() {
        // Day 6 closes at -0.50 and is charged. Five days at 1,000.00 then earn 2.00, credited on Day 6
        // and so part of the Day 6 closing balance: leaving the fee aside the day is at +1.50, not overdrawn.
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 1, amount = "1000.00"))
        ledger.submit(debit("E2", day = 6, amount = "1000.50"))
        val daySix = ledger.closeDay()
        val report = daySix.accounts.single { it.accountId == AED_ACCOUNT }

        assertEquals(aed("-0.50"), report.closingBeforeFees)
        assertEquals(listOf(EntryKind.FEE), report.feeEntries.map { it.kind })
        assertEquals(listOf(aed("-0.50")), report.feeBasis, "the fee was decided on the balance before the interest")
        assertEquals(aed("-25.50"), report.closingAfterFees)
        assertEquals(aed("2.00"), report.capitalised?.amount)
        assertEquals(listOf(EntryKind.FEE_REVERSAL), report.feesAfterInterest.map { it.kind })
        assertEquals(aed("1.50"), report.closing)
        assertTrue(ledger.netFee(AED_ACCOUNT, 6).isZero)
        assertEquals(
            listOf(EntryKind.FEE, EntryKind.INTEREST, EntryKind.FEE_REVERSAL),
            ledger.entries.filter { it.postedOn == 6 && it.sourceEventId == null }.map { it.kind },
        )
        assertTrue(
            renderDay(daySix).lines().any {
                it.trim().startsWith("Fees looked at again after interest") &&
                    it.endsWith("Day 6  +25.00  fee reversed (entry #5 compensates #3)")
            },
            "the report says so in a line of its own",
        )
    }

    @Test
    fun `the report for a currency with no fee follows the day - its final figure, and again if the overdraft returns`() {
        // The last day. 1,000.000 earns 0.400 a day for five days; the debit leaves Day 6 at -3.000
        // before the interest credit of 2.000 and at -1.000 after it. One line, with the figure the
        // day ends on.
        val lastDay = newLedger()
        lastDay.submit(Credit("B1", 1, BHD_ACCOUNT, bhd("1000.000"), 1))
        lastDay.submit(Debit("B2", 6, BHD_ACCOUNT, bhd("1003.000"), 6))
        assertEquals(
            listOf("ACC-002: Day 6 closes at -1.000 but no overdraft fee is defined for BHD; none assessed"),
            lastDay.closeDay().errors,
        )

        // Overdrawn, corrected, overdrawn again: the day is reported again, as a fee would be assessed again.
        val ledger = newLedger()
        ledger.submit(Debit("B1", 1, BHD_ACCOUNT, bhd("1.000"), 1))
        assertEquals(1, ledger.closeDay().errors.size)
        ledger.submit(Credit("B2", 2, BHD_ACCOUNT, bhd("1.000"), 1))
        assertTrue(ledger.closeDay().errors.isEmpty(), "no day is overdrawn any more")
        ledger.submit(Debit("B3", 3, BHD_ACCOUNT, bhd("1.000"), 1))
        assertEquals(
            (1..3).map { "ACC-002: Day $it closes at -1.000 but no overdraft fee is defined for BHD; none assessed" },
            ledger.closeDay().errors,
        )
        assertTrue(ledger.feeEntries(BHD_ACCOUNT).isEmpty())
    }

    @Test
    fun `an overdrawn account in a currency with no defined fee is reported once per day, not charged`() {
        val ledger = newLedger()
        ledger.submit(Debit("E1", 1, BHD_ACCOUNT, bhd("1.000"), 1))
        val dayOne = ledger.closeDay()
        val dayTwo = ledger.closeDay()

        assertTrue(ledger.feeEntries(BHD_ACCOUNT).isEmpty())
        assertEquals(
            listOf("ACC-002: Day 1 closes at -1.000 but no overdraft fee is defined for BHD; none assessed"),
            dayOne.errors,
        )
        assertEquals(
            listOf("ACC-002: Day 2 closes at -1.000 but no overdraft fee is defined for BHD; none assessed"),
            dayTwo.errors,
            "Day 1 is not reported a second time",
        )
    }
}
