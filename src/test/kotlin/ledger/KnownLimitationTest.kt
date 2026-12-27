package ledger

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * THE ONE TEST THAT FAILS ON PURPOSE. It asks for something a bank needs and this ledger does not do.
 * `./mvnw test -DexcludedGroups=known-failing` runs all the others.
 */
class KnownLimitationTest {

    @Test
    @Tag("known-failing")
    fun `after a correction the report lists the authorizations that were decided on the wrong balance`() {
        // E7 took 620.00 and E9 gave it back the next day. In between, Auth-B was declined.
        val ledger = replay(Assignment.accounts, Assignment.events)
        val withoutE7 = replay(Assignment.accounts, Assignment.events.filterNot { it.id == "E7" || it.id == "E9" })

        // The balance is corrected: the account ends where it would have ended without E7.
        assertEquals(withoutE7.closingBalance(AED_ACCOUNT, 6), ledger.closingBalance(AED_ACCOUNT, 6))

        // The decision is not: without E7, Auth-B would have been approved. It has to stay declined, because the
        // merchant already has the answer. Approving it a day later would record a decision nobody received.
        assertEquals(AuthState.APPROVED, withoutE7.authorization("Auth-B").state)
        assertEquals(AuthState.DECLINED, ledger.authorization("Auth-B").state)

        // THIS FAILS: on the day of the correction, the report should say that Auth-B was declined on a wrong
        // balance. It says nothing.
        //
        // What this reveals about the design:
        //  - The ledger goes back to what it calculated (balances, fees, interest) and corrects it. It never goes
        //    back to what it decided.
        //  - Nothing is missing for that. The two lists show what the balance was at the moment of each decision
        //    and what it is now. The end of the day simply does not ask.
        //  - So nobody finds out that a customer was refused because of a debit that should not have been there,
        //    and a bank has to tell the customer what its error caused.
        //
        // The fix is not to change the decision. It is one more step every evening: work out each earlier answer
        // again on the corrected balances and list those that would now be different.
        val dayOfTheCorrection = ledger.report(6)
        assertTrue(
            dayOfTheCorrection.errors.any { "Auth-B" in it },
            "KNOWN LIMITATION, fails by design: Auth-B was declined on a wrong balance, " +
                "and the Day 6 report does not say so. Its warnings were: ${dayOfTheCorrection.errors}",
        )
    }
}
