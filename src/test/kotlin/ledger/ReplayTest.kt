package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The brief's events in the brief's order, against the figures worked out before the code was written. */
class ReplayTest {

    private val ledger = replay(Assignment.accounts, Assignment.events)
    private val reports = (1..6).map { ledger.report(it) }

    private fun aedDay(day: Int): AccountDay = reports[day - 1].aedAccount()
    private fun bhdDay(day: Int): AccountDay = reports[day - 1].bhdAccount()

    @Test
    fun `replays the stream and prints the day-by-day report`() {
        val text = renderReplay(ledger)
        println(text)

        for (day in 1..6) assertTrue("DAY $day - end of day" in text)
        assertTrue("SUMMARY - after Day 6" in text)
    }

    @Test
    fun `every event of the stream is on record with the decision taken`() {
        assertEquals(
            listOf(
                "E1" to Outcome.POSTED, "E2" to Outcome.POSTED, "E3" to Outcome.APPROVED, "E4" to Outcome.POSTED,
                "E5" to Outcome.POSTED, "E6" to Outcome.REJECTED, "E7" to Outcome.POSTED, "E8" to Outcome.DECLINED,
                "E9" to Outcome.POSTED, "E10" to Outcome.POSTED,
            ),
            ledger.events.map { it.event.id to it.outcome },
        )
    }

    @Test
    fun `ACC-001 closes each day as worked out before the code`() {
        //                      before fees | after fees | after interest
        val expected = listOf(
            listOf("250.00", "250.00", "250.00"),
            listOf("250.00", "250.00", "250.00"),
            listOf("650.00", "650.00", "650.00"),
            listOf("465.00", "465.00", "465.00"),
            listOf("-155.00", "-230.00", "-230.00"),
            listOf("390.00", "465.00", "466.02"),
        )
        val actual = (1..6).map { day ->
            aedDay(day).let { listOf(it.closingBeforeFees.format(), it.closingAfterFees.format(), it.closing.format()) }
        }
        assertEquals(expected, actual)
    }

    @Test
    fun `fees - none for four days, three on Day 5, the same three compensated on Day 6`() {
        for (day in 1..4) assertTrue(aedDay(day).feeEntries.isEmpty(), "Day $day")
        assertEquals(
            listOf(Triple(EntryKind.FEE, 2, "-25.00"), Triple(EntryKind.FEE, 4, "-25.00"), Triple(EntryKind.FEE, 5, "-25.00")),
            aedDay(5).feeEntries.map { Triple(it.kind, it.valueDate, it.amount.format()) },
        )
        assertEquals(
            listOf(
                Triple(EntryKind.FEE_REVERSAL, 2, "25.00"),
                Triple(EntryKind.FEE_REVERSAL, 4, "25.00"),
                Triple(EntryKind.FEE_REVERSAL, 5, "25.00"),
            ),
            aedDay(6).feeEntries.map { Triple(it.kind, it.valueDate, it.amount.format()) },
        )
        assertTrue((1..6).all { bhdDay(it).feeEntries.isEmpty() })
    }

    @Test
    fun `earlier days are restated on Day 5 and restated back on Day 6`() {
        fun AccountDay.moves() = restated.map { "Day ${it.day}: ${it.reported.format()} -> ${it.now.format()}" }

        for (day in 1..4) assertTrue(aedDay(day).restated.isEmpty(), "Day $day")
        assertEquals(
            listOf("Day 2: 250.00 -> -395.00", "Day 3: 650.00 -> 5.00", "Day 4: 465.00 -> -205.00"),
            aedDay(5).moves(),
        )
        assertEquals(
            listOf("Day 2: -395.00 -> 250.00", "Day 3: 5.00 -> 650.00", "Day 4: -205.00 -> 465.00", "Day 5: -230.00 -> 465.00"),
            aedDay(6).moves(),
        )
    }

    @Test
    fun `authorization states day by day`() {
        fun states(day: Int) = reports[day - 1].authorizations.map { "${it.authId} ${it.state}" }

        assertEquals(emptyList(), states(1))
        assertEquals(listOf("Auth-A APPROVED"), states(2))
        assertEquals(listOf("Auth-A APPROVED"), states(3))
        assertEquals(listOf("Auth-A SETTLED"), states(4))
        assertEquals(listOf("Auth-A SETTLED", "Auth-B DECLINED"), states(5))
        assertEquals(listOf("Auth-A SETTLED", "Auth-B DECLINED"), states(6))
        // Auth-Z never became an authorization. From Day 4 on it is listed as a rejected settlement.
        assertEquals(
            listOf(0, 0, 0, 1, 1, 1),
            reports.map { report -> report.unmatchedSettlements.count { (it.event as Settlement).authId == "Auth-Z" } },
        )
    }

    @Test
    fun `holds and available balance day by day`() {
        assertEquals(
            listOf("0.00", "200.00", "200.00", "0.00", "0.00", "0.00"),
            (1..6).map { aedDay(it).activeHolds.format() },
        )
        assertEquals(
            listOf("250.00", "50.00", "450.00", "465.00", "-230.00", "466.02"),
            (1..6).map { aedDay(it).available.format() },
        )
    }

    @Test
    fun `errors and warnings day by day`() {
        assertEquals(
            listOf(
                emptyList(),
                emptyList(),
                emptyList(),
                listOf("E6 rejected: no authorization Auth-Z on record; nothing is posted and the funds stay in the account"),
                emptyList(),
                listOf("E10 warning: late arrival: booked Day 5, received on Day 6"),
            ),
            reports.map { it.errors },
        )
    }

    @Test
    fun `ACC-002 receives its credit late, is restated for Day 5 and earns two days of interest`() {
        assertEquals(bhd("0.000"), bhdDay(5).closing, "nothing had arrived yet")
        assertEquals(listOf(Restatement(5, bhd("0.000"), bhd("10.000"))), bhdDay(6).restated)
        assertEquals(bhd("10.000"), bhdDay(6).closingAfterFees)
        assertEquals(bhd("0.008"), bhdDay(6).interestCredit?.amount)
        assertEquals(bhd("10.008"), bhdDay(6).closing)
    }

    @Test
    fun `each evening's interest figure is provisional and only the final six are capitalised`() {
        val shownEachEvening = (1..6).map { aedDay(it).accruals.last().format() }
        val final = ledger.dailyAccruals(AED_ACCOUNT, 6).map { it.format() }

        assertEquals(listOf("0.10", "0.10", "0.26", "0.19", "0.00", "0.19"), shownEachEvening)
        assertEquals(listOf("0.10", "0.10", "0.26", "0.19", "0.18", "0.19"), final)
        assertEquals(listOf(2, 3, 4), aedDay(5).accrualsRestated.map { it.day })
        assertEquals(listOf(2, 3, 4, 5), aedDay(6).accrualsRestated.map { it.day })
        assertEquals(aed("1.02"), aedDay(6).interestCredit?.amount)
    }

    @Test
    fun `the report of a past evening comes out the same however much arrives later`() {
        val live = newLedger()
        val takenThatEvening = mutableListOf<DayReport>()
        for (event in Assignment.events) {
            while (live.today < event.bookedDay) takenThatEvening += live.closeAndReport()
            live.submit(event)
        }
        takenThatEvening += live.closeAndReport()

        assertEquals(takenThatEvening, (1..6).map { live.report(it) })
        assertFailsWith<IllegalArgumentException> { live.report(7) }
    }

    @Test
    fun `sorting the stream by booked day changes what Day 5 shows but none of the final numbers`() {
        val sorted = replay(Assignment.accounts, Assignment.events.sortedBy { it.bookedDay })

        assertEquals(bhd("10.000"), sorted.report(5).bhdAccount().closing)
        assertTrue((1..6).all { sorted.report(it).errors.none { error -> "late arrival" in error } })
        for (account in Assignment.accounts) {
            assertEquals(ledger.closingBalances(account.id, 6), sorted.closingBalances(account.id, 6), account.id)
            assertEquals(ledger.dailyAccruals(account.id, 6), sorted.dailyAccruals(account.id, 6), account.id)
        }
        assertEquals(ledger.authorizations(), sorted.authorizations())
        assertEquals(ledger.feeEntries().map { it.kind to it.valueDate }, sorted.feeEntries().map { it.kind to it.valueDate })
    }

    @Test
    fun `the printed report carries the lines a reader looks for`() {
        val lines = renderReplay(ledger).lines()
        val expected = listOf(
            "       -> POSTED: credited 1,200.00",
            "       -> POSTED: debited 620.00, back-valued to Day 2",
            "  Closing ledger balance before fees      -155.00",
            "  Fee assessments                         Day 2 closes at -370.00  ->  fee -25.00 (entry #6)",
            "  Fee assessments                         Day 2 closes at 250.00  ->  fee given back +25.00 (entry #13, compensates #6)",
            "                                          Day 4 closes at -180.00  ->  fee -25.00 (entry #7)",
            "                                          Day 5 closes at -205.00  ->  fee -25.00 (entry #8)",
            "  Closing ledger balance after fees       -230.00",
            "  Earlier days restated                   Day 2  250.00 -> -395.00",
            "  Interest accrued to date                1.02  = 0.10 + 0.10 + 0.26 + 0.19 + 0.18 + 0.19",
            "  Interest capitalised                    +1.02  (entry #16)",
            "  Closing ledger balance after interest   466.02",
            "  Auth-B  DECLINED       asked for AED 90.00; no hold placed",
            "  Auth-Z  NOT ON RECORD  settlement E6 rejected; nothing posted",
            "  E10 warning: late arrival: booked Day 5, received on Day 6",
            "  Earlier accruals restated               Day 2  0.10 -> 0.00",
            "  ACC-001 final accruals add up to 1.02; capitalised 1.02 (equal)",
            "  ACC-002 final accruals add up to 0.008; capitalised 0.008 (equal)",
            "  Active holds                            200.00",
            "  Available balance                       -230.00",
            "  Interest accrued for Day 6              0.19",
            "  ACC-001 final           250.00      250.00      650.00      465.00      465.00      466.02",
            "  ACC-001  fees standing now: 0.00",
        )
        assertEquals(emptyList(), expected - lines.toSet(), "missing lines")
    }
}
