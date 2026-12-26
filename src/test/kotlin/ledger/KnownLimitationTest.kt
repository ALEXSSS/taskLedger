package ledger

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * THE ONE TEST THAT FAILS ON PURPOSE.
 *
 * It asks for something a bank needs and this design does not have. It is tagged `known-failing`;
 * `./mvnw test -DexcludedGroups=known-failing` runs everything else.
 */
class KnownLimitationTest {

    @Test
    @Tag("known-failing")
    fun `after a back-valued correction the report flags the decisions taken on the withdrawn balance`() {
        // E7 is a debit that arrives on Day 5 and is valued back to Day 2. E9 takes all of it back the
        // next day with the same value date: the bank's way of saying "this should never have happened".
        val asItHappened = replay(Assignment.accounts, Assignment.events)
        val hadE7NeverHappened = replay(Assignment.accounts, Assignment.events.filterNot { it.id == "E7" || it.id == "E9" })

        fun Ledger.authB(): AuthState = authorizations().single { it.authId == "Auth-B" }.state

        // 1. The money is repaired. Both ledgers end Day 6 on 466.02. This passes.
        assertEquals(hadE7NeverHappened.closingBalance(AED_ACCOUNT, 6), asItHappened.closingBalance(AED_ACCOUNT, 6))

        // 2. The decision is not repaired, and must not be. Auth-B was asked for on Day 5, while E7 had
        //    the balance at -155.00, and was declined; without E7 it would have been approved. The
        //    merchant has its answer and the customer was turned away at the till. Approving it a day
        //    later would put into the log a decision nobody ever received. This passes: it is the
        //    design doing what it should.
        assertEquals(AuthState.APPROVED, hadE7NeverHappened.authB())
        assertEquals(AuthState.DECLINED, asItHappened.authB())

        // 3. THIS ASSERTION FAILS. On the day the correction arrives, the report should say that a
        //    decision was taken on the balance that has just been withdrawn. It says nothing.
        //
        // What that reveals about the design:
        //
        //  - The ledger restates what it *derives* (closing balances, fees, interest) and treats what
        //    it *decided* as final. Both are right. But it keeps no link between a decision and the
        //    balance it was taken on: the arithmetic of Auth-B exists only as text in the event log.
        //    So when E9 withdraws that balance, nothing notices.
        //
        //  - The harm E7 did to the customer is therefore invisible. Fees come back, interest comes
        //    back, and nobody is told that a payment was refused for a reason the bank has since
        //    taken back. A bank that has to tell a customer the impact of its own error cannot do it
        //    from this ledger.
        //
        //  - Passing this test does not need the decision to change. It needs the ledger to keep the
        //    figures each authorization was decided on and, at each end of day, to compare them with
        //    the restated figures for that moment and list the decisions that would now go the other
        //    way. That is the first thing I would build after a limit on back-valued entries
        //    (task2/ARCHITECTURE.md, sections 2 and 4).
        val dayOfTheCorrection = asItHappened.reports.single { it.day == 6 }
        assertTrue(
            dayOfTheCorrection.errors.any { "Auth-B" in it },
            "KNOWN LIMITATION, fails by design: Auth-B was declined on a balance the bank later withdrew, " +
                "and the Day 6 report does not say so. Its warnings were: ${dayOfTheCorrection.errors}",
        )
    }
}
