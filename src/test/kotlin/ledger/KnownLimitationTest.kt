package ledger

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * THE ONE TEST THAT FAILS ON PURPOSE.
 *
 * It states something a customer would reasonably expect and that this design does not deliver.
 * It is tagged `known-failing`; `./mvnw test -DexcludedGroups=known-failing` runs everything else.
 */
class KnownLimitationTest {

    @Test
    @Tag("known-failing")
    fun `a debit the bank takes back in full should leave no trace on what the customer was allowed to do`() {
        // E7 is a debit that arrives on Day 5 and is valued back to Day 2. E9 takes all of it back the
        // next day with the same value date: the bank's way of saying "this should never have happened".
        val asItHappened = replay(Assignment.accounts, Assignment.events)
        val hadE7NeverHappened = replay(Assignment.accounts, Assignment.events.filterNot { it.id == "E7" || it.id == "E9" })

        fun Ledger.authB(): AuthState = authorizations().single { it.authId == "Auth-B" }.state

        // The money is repaired. Both ledgers end Day 6 on 466.02, so this assertion passes.
        assertEquals(hadE7NeverHappened.closingBalance(AED_ACCOUNT, 6), asItHappened.closingBalance(AED_ACCOUNT, 6))

        // THIS ASSERTION FAILS: expected APPROVED, actual DECLINED.
        //
        // What it reveals about the design:
        //
        //  1. The ledger restates what it *derives* (closing balances, overdraft fees, interest) but
        //     not what it *decides in real time*. Auth-B was asked for on Day 5, while E7 had the
        //     available balance at -155.00, and was declined. The reversal arrives a day later. By
        //     then the merchant has its answer and the customer has been turned away at the till.
        //     No entry posted afterwards can change that.
        //
        //  2. So criterion 6 ("after E9 all balances and fees return to their pre-E7 values") misses
        //     the point even where the numbers do come back: the damage of E7 is not a number in the
        //     ledger, and nothing in the ledger shows it.
        //
        //  3. The design does not even notice. After a back-valued correction nothing lists the
        //     decisions that were taken on the balance that has just been withdrawn. A production
        //     system needs that list and someone to act on it, and needs a control on back-valued
        //     debits before they can starve live authorizations (see task2/ARCHITECTURE.md).
        //
        // Making this pass by re-approving Auth-B after the fact would be worse than leaving it red:
        // an approval the merchant never received is worth nothing, and the log would then claim a
        // decision that was never communicated. The test stays as a statement of a limit of the model.
        assertEquals(
            hadE7NeverHappened.authB(),
            asItHappened.authB(),
            "KNOWN LIMITATION, fails by design: Auth-B was decided on a balance the bank later withdrew",
        )
    }
}
