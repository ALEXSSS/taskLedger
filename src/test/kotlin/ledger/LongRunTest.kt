package ledger

import java.math.BigDecimal
import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A ledger that runs past Day 6, and entries that arrive after the interest of their period was credited. */
class LongRunTest {

    private fun openEnded(): Ledger = newLedger(LedgerConfig(lastDay = null))

    /** Value date and amount of each entry of this kind. */
    private fun Ledger.interest(kind: EntryKind): List<Pair<Int, String>> =
        entries.filter { it.kind == kind }.map { it.valueDate to it.amount.format() }

    @Test
    fun `a ledger with no last day credits interest once per period, and the credit earns from the next day`() {
        val ledger = openEnded()
        ledger.submit(credit("E1", day = 1, amount = "100000.00"))
        ledger.closeThrough(20)

        // 40.00 a day on 100,000.00, then 40.096 on 100,240.00, then 40.192 on 100,480.58.
        assertEquals(listOf(6 to "240.00", 12 to "240.58", 18 to "241.15"), ledger.interest(EntryKind.INTEREST))
        assertTrue(ledger.interest(EntryKind.INTEREST_CORRECTION).isEmpty())
        assertEquals(aed("100721.73"), ledger.closingBalance(AED_ACCOUNT, 20), "Days 19 and 20 are not credited yet")
        assertEquals(Outcome.POSTED, ledger.submit(credit("E2", day = 400, amount = "1.00")).outcome)
    }

    @Test
    fun `a fraction of a fils is carried into the next interest period`() {
        // 12.50 earns half a fils a day. With a period of one day, dropping the half every evening would pay nothing.
        val ledger = newLedger(LedgerConfig(interestPeriodDays = 1))
        ledger.submit(credit("E1", day = 1, amount = "12.50"))
        ledger.closeThrough(4)

        assertEquals(listOf(2 to "0.01", 3 to "0.01"), ledger.interest(EntryKind.INTEREST))
    }

    @Test
    fun `a malformed event closes no days in a ledger with no last day either`() {
        val events = listOf(credit("E1", day = 1, amount = "10.00"), Credit("BAD", 1000, "ACC-404", aed("1.00"), 1000))

        assertEquals(2, replay(Assignment.accounts, events, LedgerConfig(lastDay = null)).today)
    }

    @Test
    fun `an error found on Day 20 is undone in full, interest already credited included`() {
        val ledger = streamUpTo("E8", LedgerConfig(lastDay = null))
        ledger.closeThrough(6)
        assertEquals(aed("-254.90"), ledger.closingBalance(AED_ACCOUNT, 6))
        assertEquals(listOf(6 to "0.10"), ledger.interest(EntryKind.INTEREST))

        ledger.submit(reversal("E9", day = 20, of = "E7", valueDate = 2))
        val evening = ledger.closeAndReport().aedAccount()

        assertEquals(listOf(6 to "0.10"), ledger.interest(EntryKind.INTEREST), "the credit itself stays as written")
        // Due on Day 6: 1.02, credited 0.10. On Days 12 and 18 nothing had been credited.
        assertEquals(listOf(6 to "0.92", 12 to "1.12", 18 to "1.12"), ledger.interest(EntryKind.INTEREST_CORRECTION))
        assertEquals(listOf(20, 20, 20), evening.interestCorrections.map { it.postedOn })
        assertTrue((1..20).all { ledger.netFee(AED_ACCOUNT, it).isZero }, "every fee is given back")
        assertEquals(aed("466.02"), ledger.closingBalance(AED_ACCOUNT, 6), "as in the brief's stream")
        assertEquals(aed("468.26"), evening.closing)
    }

    @Test
    fun `a payment cancelled on Day 20 gets the missing interest of every period already credited`() {
        // The example in task2/ARCHITECTURE.md, section 2.
        val ledger = openEnded()
        ledger.submit(credit("E1", day = 1, amount = "1000.00"))
        ledger.submit(debit("E2", day = 4, amount = "500.00"))
        ledger.closeThrough(19)
        assertEquals(listOf(6 to "1.80", 12 to "1.20", 18 to "1.21"), ledger.interest(EntryKind.INTEREST))
        assertEquals(aed("504.21"), ledger.closingBalance(AED_ACCOUNT, 19))

        ledger.submit(reversal("E3", day = 20, of = "E2", valueDate = 4))
        ledger.closeDay()

        assertEquals(listOf(6 to "0.60", 12 to "1.21", 18 to "1.20"), ledger.interest(EntryKind.INTEREST_CORRECTION))
        assertEquals(aed("1007.22"), ledger.closingBalance(AED_ACCOUNT, 20))

        val neverDebited = openEnded()
        neverDebited.submit(credit("E1", day = 1, amount = "1000.00"))
        neverDebited.closeThrough(20)
        assertEquals(listOf(6 to "2.40", 12 to "2.41", 18 to "2.41"), neverDebited.interest(EntryKind.INTEREST))
        assertEquals(neverDebited.closingBalances(AED_ACCOUNT, 20), ledger.closingBalances(AED_ACCOUNT, 20))
    }

    @Test
    fun `a late debit takes back interest already credited, and its reversal gives it again`() {
        val ledger = openEnded()
        ledger.submit(credit("E1", day = 1, amount = "1000.00"))
        ledger.closeThrough(8)
        ledger.submit(debit("E2", day = 9, amount = "500.00", valueDate = 4))
        ledger.closeDay()
        ledger.submit(credit("E3", day = 10, amount = "10.00"))
        ledger.closeDay()
        ledger.submit(reversal("E4", day = 11, of = "E2", valueDate = 4))
        ledger.closeDay()

        // 2.40 was credited for six days at 1,000.00. E2 leaves three of them at 500.00, so 1.80 is due. E4 undoes E2.
        assertEquals(listOf(6 to "-0.60", 6 to "0.60"), ledger.interest(EntryKind.INTEREST_CORRECTION))
        assertEquals(aed("1002.40"), ledger.closingBalance(AED_ACCOUNT, 9))
    }

    @Test
    fun `however late the entries arrive, every day ends where it would have if they had been on time`() {
        val random = Random(20261227)
        var corrections = 0
        repeat(300) { run ->
            // Half of the runs earn 4 % a day, so that interest can decide whether a day is overdrawn.
            val rate = if (run % 2 == 0) "0.0004" else "0.04"
            val config = LedgerConfig(lastDay = 40, interestPeriodDays = random.nextInt(1, 11), dailyRate = BigDecimal(rate))
            val onTimeEvents = List(random.nextInt(4, 25)) { n ->
                val account = if (random.nextInt(4) == 0) Assignment.accounts[1] else Assignment.accounts[0]
                val amount = Money(random.nextLong(1, 30_000), account.currency)
                val day = random.nextInt(1, 41)
                if (random.nextBoolean()) Credit("R$n", day, account.id, amount, day) else Debit("R$n", day, account.id, amount, day)
            }
            val lateEvents = onTimeEvents.map {
                val bookedDay = if (random.nextBoolean()) it.valueDate else random.nextInt(it.valueDate, 41)
                if (it is Credit) it.copy(bookedDay = bookedDay) else (it as Debit).copy(bookedDay = bookedDay)
            }
            val onTime = replay(Assignment.accounts, onTimeEvents.sortedBy { it.bookedDay }, config)
            val late = replay(Assignment.accounts, lateEvents.sortedBy { it.bookedDay }, config)

            for (account in Assignment.accounts) {
                assertEquals(onTime.closingBalances(account.id, 40), late.closingBalances(account.id, 40), "run $run")
                assertEquals(onTime.dailyAccruals(account.id, 40), late.dailyAccruals(account.id, 40), "run $run")
                assertEquals((1..40).map { onTime.netFee(account.id, it) }, (1..40).map { late.netFee(account.id, it) }, "run $run")
            }
            assertTrue(onTime.entries.none { it.kind == EntryKind.INTEREST_CORRECTION }, "run $run")
            corrections += late.entries.count { it.kind == EntryKind.INTEREST_CORRECTION }
        }
        assertTrue(corrections > 300, "the late entries must reach periods already credited: $corrections")
    }

    @Test
    fun `the report shows the correction and a run longer than one line of days`() {
        val ledger = openEnded()
        ledger.submit(credit("E1", day = 1, amount = "1000.00"))
        ledger.closeThrough(8)
        ledger.submit(debit("E2", day = 9, amount = "500.00", valueDate = 4))
        val day = renderDay(ledger.closeAndReport()).lines()
        val summary = renderSummary(ledger).lines()

        assertTrue("  Credited interest corrected             Day 6  -0.60  (entry #4)" in day)
        assertTrue("  Interest accrued to date                0.60  = 0.20 + 0.20 + 0.20" in day, "only the current period")
        assertEquals(2, summary.count { it.trim().startsWith("Day 7 ") }, "the table goes on below Days 1 to 6")
        assertEquals(
            listOf("  ACC-001 final accruals add up to 1.80; capitalised 1.80 (equal); 0.60 accrued since, not credited yet"),
            summary.filter { "ACC-001 final accruals" in it },
        )
        assertTrue(
            "  4    Day 9   Day 6   ACC-001  INTEREST_CORRECTION         -0.60  " +
                "end of day, corrects the interest credited on Day 6" in summary,
        )

        ledger.submit(debit("E3", day = 10, amount = "100.00", valueDate = 4))
        val whileDayTenIsOpen = renderSummary(ledger).lines()
        assertEquals(summary.filter { " final " in it }, whileDayTenIsOpen.filter { " final " in it }, "Day 10 is left out")

        // Millions, a long authorization id and Day 100 are wider than their columns. They still get a space.
        ledger.submit(credit("E4", day = 10, amount = "2000000.00"))
        ledger.submit(authorization("E5", day = 100, authId = "Auth-00001", amount = "1.00"))
        ledger.closeDay()
        val wide = renderSummary(ledger).lines()
        assertTrue(wide.any { "  Auth-00001 APPROVED " in it })
        assertTrue(wide.any { " received Day 100 APPROVED " in it })
        val balanceRows = wide.filter { it.startsWith("  ACC-001 final  ") }
        assertTrue(balanceRows.any { "2,0" in it } && balanceRows.none { Regex("""\.\d{3}""").containsMatchIn(it) }, "$balanceRows")
    }
}
