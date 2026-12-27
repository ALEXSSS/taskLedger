package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthorizationTest {

    private fun ledgerWith250(): Ledger = newLedger().also { it.submit(credit("E1", day = 1, amount = "250.00")) }

    @Test
    fun `a hold that takes the available balance to exactly zero is approved, one fils more is declined`() {
        val exact = ledgerWith250().submit(authorization("E3", day = 2, authId = "Auth-A", amount = "250.00"))
        val oneFilsMore = ledgerWith250().submit(authorization("E3", day = 2, authId = "Auth-A", amount = "250.01"))

        assertEquals(Outcome.APPROVED, exact.outcome)
        assertEquals(Outcome.DECLINED, oneFilsMore.outcome)
    }

    @Test
    fun `an entry posted earlier the same day counts against an authorization`() {
        val ledger = ledgerWith250()
        ledger.submit(debit("E3", day = 2, amount = "100.00"))
        val record = ledger.submit(authorization("E4", day = 2, authId = "Auth-A", amount = "200.00"))

        assertEquals(Outcome.DECLINED, record.outcome, record.detail)
        assertTrue("ledger 150.00 - holds 0.00 - this hold 200.00 = -50.00" in record.detail)
    }

    @Test
    fun `an authorization is decided on today's balance whatever its value date`() {
        val ledger = ledgerWith250()
        ledger.submit(debit("E2", day = 2, amount = "200.00"))
        val record = ledger.submit(Authorization("E3", 3, AED_ACCOUNT, "Auth-A", aed("100.00"), valueDate = 1))

        assertEquals(Outcome.DECLINED, record.outcome, "250.00 on Day 1, but 50.00 today")
    }

    @Test
    fun `earlier holds count against a new authorization`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        val second = ledger.submit(authorization("E4", day = 2, authId = "Auth-C", amount = "60.00"))
        val third = ledger.submit(authorization("E5", day = 2, authId = "Auth-D", amount = "50.00"))

        assertEquals(Outcome.DECLINED, second.outcome, "250 - 200 - 60 is below zero")
        assertEquals(Outcome.APPROVED, third.outcome, "250 - 200 - 50 is exactly zero")
        assertEquals(aed("0.00"), ledger.availableBalance(AED_ACCOUNT))
    }

    @Test
    fun `a declined authorization places no hold and posts nothing`() {
        val ledger = ledgerWith250()
        val entriesBefore = ledger.entries.size
        val record = ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "300.00"))

        assertEquals(Outcome.DECLINED, record.outcome)
        assertTrue("below zero" in record.detail)
        assertEquals(AuthState.DECLINED, ledger.authorization("Auth-A").state)
        assertEquals(aed("0.00"), ledger.activeHolds(AED_ACCOUNT))
        assertEquals(aed("250.00"), ledger.availableBalance(AED_ACCOUNT))
        assertEquals(entriesBefore, ledger.entries.size)
    }

    @Test
    fun `a settlement cannot be valued before its authorization was approved`() {
        // Valued Day 1, the settlement would overdraw Days 1 and 2, before the customer had spent anything.
        val ledger = newLedger()
        ledger.submit(credit("E1", day = 3, amount = "500.00"))
        ledger.submit(authorization("E2", day = 4, authId = "Auth-A", amount = "100.00"))
        val entriesBefore = ledger.entries.size
        val record = ledger.submit(settlement("E3", day = 5, authId = "Auth-A", amount = "100.00", valueDate = 1))

        assertRejected(record, "before its authorization, which was approved on Day 4")
        assertEquals(entriesBefore, ledger.entries.size)
        assertEquals(AuthState.APPROVED, ledger.authorization("Auth-A").state, "the hold is still there to be settled properly")
        assertEquals(4, ledger.authorization("Auth-A").decidedOn)

        val valuedLater = ledger.submit(settlement("E4", day = 5, authId = "Auth-A", amount = "100.00", valueDate = 4))
        assertEquals(Outcome.POSTED, valuedLater.outcome)
    }

    @Test
    fun `a late authorization counts from the day it was received, a late settlement keeps its value date`() {
        val ledger = ledgerWith250()
        ledger.closeThrough(3)
        ledger.submit(authorization("E2", day = 2, authId = "Auth-A", amount = "100.00"))   // received on Day 4
        assertEquals(4, ledger.authorization("Auth-A").decidedOn)
        assertRejected(ledger.submit(settlement("E3", day = 3, authId = "Auth-A", amount = "40.00")), "approved on Day 4")

        ledger.closeDay()
        ledger.submit(settlement("E4", day = 4, authId = "Auth-A", amount = "40.00"))       // received on Day 5
        assertEquals(4, ledger.entries.last().valueDate)
        assertEquals(5, ledger.entries.last().postedOn)
    }

    @Test
    fun `an approved hold that is never settled is still in place when the window closes`() {
        // Without E7 and its reversal Auth-B is approved, and nothing ever settles it.
        val ledger = replay(Assignment.accounts, Assignment.events.filterNot { it.id == "E7" || it.id == "E9" })

        assertEquals(AuthState.APPROVED, ledger.authorization("Auth-B").state)
        assertEquals(aed("90.00"), ledger.activeHolds(AED_ACCOUNT))
        assertEquals(aed("466.02"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("376.02"), ledger.availableBalance(AED_ACCOUNT))
    }

    @Test
    fun `a settlement debits the settled amount and releases the whole hold`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        val record = ledger.submit(settlement("E5", day = 4, authId = "Auth-A", amount = "185.00"))

        assertEquals(Outcome.POSTED, record.outcome)
        assertTrue("15.00 released" in record.detail)
        assertEquals(AuthState.SETTLED, ledger.authorization("Auth-A").state)
        assertEquals(aed("185.00"), ledger.authorization("Auth-A").settled)
        assertEquals(aed("65.00"), ledger.ledgerBalance(AED_ACCOUNT))
        assertEquals(aed("0.00"), ledger.activeHolds(AED_ACCOUNT))
        assertEquals(aed("65.00"), ledger.availableBalance(AED_ACCOUNT))
        assertEquals(EntryKind.SETTLEMENT, ledger.entries.last().kind)
        assertEquals(aed("-185.00"), ledger.entries.last().amount)
    }

    @Test
    fun `a declined authorization cannot be settled`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "300.00"))
        val record = ledger.submit(settlement("E5", day = 4, authId = "Auth-A", amount = "300.00"))

        assertRejected(record, "was declined")
        assertEquals(aed("250.00"), ledger.ledgerBalance(AED_ACCOUNT))
    }

    @Test
    fun `an authorization is settled at most once`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        ledger.submit(settlement("E5", day = 4, authId = "Auth-A", amount = "100.00"))
        val again = ledger.submit(settlement("E6", day = 4, authId = "Auth-A", amount = "100.00"))

        assertRejected(again, "already settled")
        assertEquals(aed("150.00"), ledger.ledgerBalance(AED_ACCOUNT))
    }

    @Test
    fun `a settlement above the hold is rejected and the hold stays in place`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        val record = ledger.submit(settlement("E5", day = 4, authId = "Auth-A", amount = "200.01"))

        assertRejected(record, "exceeds the hold")
        assertEquals(AuthState.APPROVED, ledger.authorization("Auth-A").state)
        assertNull(ledger.authorization("Auth-A").settled)
        assertTrue(ledger.unmatchedSettlements().isEmpty(), "the authorization is on record")
        assertEquals(aed("200.00"), ledger.activeHolds(AED_ACCOUNT))
    }

    @Test
    fun `a settlement is posted even if the account has gone below zero since the authorization`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        ledger.submit(debit("E4", day = 3, amount = "400.00"))
        val record = ledger.submit(settlement("E5", day = 3, authId = "Auth-A", amount = "185.00"))

        assertEquals(Outcome.POSTED, record.outcome)
        assertEquals(aed("-335.00"), ledger.ledgerBalance(AED_ACCOUNT))
    }

    @Test
    fun `an authorization id is used only once`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "10.00"))
        val again = ledger.submit(authorization("E4", day = 2, authId = "Auth-A", amount = "10.00"))

        assertRejected(again, "already on record")
        assertEquals(aed("10.00"), ledger.activeHolds(AED_ACCOUNT))

        // A declined authorization uses up its id too.
        ledger.submit(authorization("E5", day = 2, authId = "Auth-B", amount = "999.00"))
        val afterDecline = ledger.submit(authorization("E6", day = 2, authId = "Auth-B", amount = "1.00"))
        assertEquals(AuthState.DECLINED, ledger.authorization("Auth-B").state)
        assertRejected(afterDecline, "already on record")
    }

    @Test
    fun `a settlement must come from the account that holds the authorization`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        val record = ledger.submit(Settlement("E5", 4, BHD_ACCOUNT, "Auth-A", bhd("185.000"), 4))

        assertRejected(record, "belongs to another account")
    }

    @Test
    fun `a settlement cannot be reversed`() {
        val ledger = ledgerWith250()
        ledger.submit(authorization("E3", day = 2, authId = "Auth-A", amount = "200.00"))
        ledger.submit(settlement("E5", day = 4, authId = "Auth-A", amount = "185.00"))
        val record = ledger.submit(reversal("R1", day = 5, of = "E5"))

        assertRejected(record, "only a credit or a debit can be reversed")
    }
}
