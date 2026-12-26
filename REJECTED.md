# REJECTED

Two parts: the acceptance criteria I refuse, and the approaches I started with and dropped.

## Part 1 — Acceptance criteria

The brief says some of its eight criteria are wrong. Four are. Every criterion, accepted or refused,
has a test named `criterion N …` in
[`AcceptanceCriteriaTest`](src/test/kotlin/ledger/AcceptanceCriteriaTest.kt).

| # | Criterion, shortened | Verdict | In one line |
|---|---|---|---|
| 1 | Day 2 closes at −370.00 when evaluated at the end of Day 5, before fees | Accepted | 1,200.00 − 950.00 − 620.00; a hold is not a ledger entry |
| 2 | E7 causes exactly one overdraft fee, on Day 2 | **Refused** | It causes three: for Days 2, 4 and 5 |
| 3 | The Day 4 settlement of Auth-A must be accepted | Accepted | An approved hold of 200.00 is settled for 185.00 |
| 4 | A settlement naming an unknown authorization is rejected; funds stay | Accepted, with a note | No hold, so nothing to settle |
| 5 | If Auth-B is approved, its hold lowers available but not ledger balance | Accepted, never triggered | True as a rule; in this stream Auth-B is declined |
| 6 | After E9, all balances and fees return to their pre-E7 values | **Refused** | E9 returns 620.00 and nothing else |
| 7 | The three BHD instalments must each be 3.334 | **Refused** | 3 × 3.334 = 10.002, not 10.000 |
| 8 | A remainder between the accruals and the capitalised total is discarded | **Refused** | Contradicts the rule that they sum exactly |

### Criterion 2 — refused

> E7 causes exactly one overdraft fee to be assessed, on Day 2.

E7 is a debit of 620.00 that arrives on Day 5 and is valued Day 2. At the end of Day 5 every day it
reaches is looked at again:

| Day | Closing before that day's fee | Fee | Closing after |
|---|---|---|---|
| 2 | 250.00 − 620.00 = −370.00 | 25.00 | −395.00 |
| 3 | −395.00 + 400.00 = 5.00 | none | 5.00 |
| 4 | 5.00 − 185.00 = −180.00 | 25.00 | −205.00 |
| 5 | −205.00 | 25.00 | −230.00 |

Three fees, not one.

- Day 3 is a near miss: 30.00 before the Day 2 fee is counted, 5.00 after. Still not negative.
- Days 4 and 5 are not overdrawn because of the Day 2 fee. On principal alone they stand at
  −155.00 (1,200.00 − 950.00 − 620.00 + 400.00 − 185.00). The settlement of Auth-A on Day 4 takes
  the account back below zero and nothing brings it up again.
- Without E7 the stream produces no fee at all, so all three are E7's.
- If a day were only ever assessed once, at its own close, E7 would cause one fee, but for Day 5
  and not for Day 2. The criterion is wrong under that reading too.

There is one reading under which the criterion comes out true, and I do not think it holds. Read
"once per day per account" as a cap of one fee per account per *end-of-day run*, oldest day
first. The Day 5 run then charges Day 2 only, and E9 arrives before the next run can charge
Day 4. But the rule goes on "when *that day's* closing ledger balance is negative": the day that
is counted once is the overdrawn day, and Days 4 and 5 are overdrawn days. Under the cap they
would simply be charged a day late, and "exactly one" would be an accident of E9's timing, not
something E7 causes. (`tools/alternatives.py` runs this reading: one fee, for Day 2.)

The ledger posts three `FEE` entries on Day 5, value-dated Day 2, Day 4 and Day 5.

### Criterion 6 — refused

> After E9, all balances and fees return to their pre-E7 values.

"Pre-E7" is the state just before E7 arrived: Day 4 closed at 465.00, no fee had ever been
assessed, no hold was open.

E9 is one entry: +620.00 valued Day 2. The three fees E7 caused are separate entries, and E9 does
not touch them. What happens to them is the one thing the brief leaves open: its rule says when a
fee is assessed and nothing about undoing one. The criterion fails whichever way that is decided.

- **If an assessed fee is final,** the account ends 75.10 short for good: the three fees, and
  0.10 of interest they cost. Balances do not return.
- **If a fee follows the restated balance,** which is what I built (AMBIGUITIES.md, B5), the
  figures do come back, but not by E9 and not "after E9". Right after E9 the balance is 390.00
  with three fees standing. They are compensated by three more entries that the end-of-day run
  writes that evening. Until then an authorization would be decided on 390.00.

And two things hold under either choice:

- **Nothing "returns" in an append-only ledger.** The journal now holds E7's debit, E9's credit,
  three fees and three reversals; before E7 it held none of them. The Day 5 report (−230.00,
  three fees assessed) was issued and stands as issued. A ledger that satisfied the criterion
  literally, with the fees gone, would have had to delete entries.
- **Auth-B stays declined.** It was refused on Day 5 because E7 had the available balance below
  zero. It is not a "balance" or a "fee", so it sits outside the criterion's wording, but it is
  the part of E7 that reached the customer. The failing test in the suite is about this.

The strongest argument for the criterion: E9 carries E7's own value date, the fee rule is defined
on value-dated balances, so a correct ledger must bring the fees to zero, and then every balance
and fee *value* is back. I agree about the values, and by the end of Day 6 that is what this
ledger shows. I still refuse the criterion as written, because "all … return … after E9" is false
at the moment it names, and reads as "undone" where the truth is "compensated".

What I can stand behind instead: *after the end-of-day run of Day 6, the value-dated closing
balances of Days 1 to 5 equal what they would have been without E7 and no fee stands against the
account; every entry E7 caused is still in the journal, and decisions taken in the meantime are
not revisited.*

### Criterion 7 — refused

> The three BHD instalments in E10 must each be BHD 3.334.

3 × 3.334 = 10.002. E10 credits 10.000, so this would create 0.002 BHD that nobody paid in.
Three *equal* instalments do not exist: 10.000 / 3 = 3.3333…, and BHD has three decimals. The
ledger posts 3.333 + 3.333 + 3.334 = 10.000, exactly the amount of E10.

### Criterion 8 — refused

> If the rounded daily interest accruals do not sum to the capitalized total, the remainder is
> discarded.

The brief's own rule says the rounded daily accruals *must sum exactly* to the capitalised total.
A remainder that is thrown away is a sum that does not match.

The remainder is not hypothetical. On ACC-001 the six days earn 10, 10, 26, 18.6, 18.6 and 18.6
fils: 101.8 in total, so the interest is 1.02. Rounded one day at a time they are 10, 10, 26, 19,
19, 19 = 103 fils. A ledger that rounds each day on its own and capitalises the rounded total has
a 0.01 difference to "discard", either by paying 1.03 for 1.018 of interest, or by paying 1.02
while its own daily records say 1.03.

The ledger carries the rounding remainder from each day into the next instead: 0.10, 0.10, 0.26,
0.19, 0.18, 0.19 = 1.02. Each accrual is a whole number of fils, they add up to the capitalised
credit, and there is no remainder.

### Notes on the criteria I accept

- **Criterion 1.** −370.00 only if the Auth-A hold is kept out of the ledger balance and the Day 3
  credit is kept out of Day 2. Both follow from the brief's definition of a closing balance.
- **Criterion 3.** The settlement is for less than the hold. The whole 200.00 hold is released,
  so 15.00 goes back to the available balance (AMBIGUITIES.md, D4).
- **Criterion 4.** Accepted as a rule of *this* ledger: the brief defines no way for money to
  leave an account on a card transaction without an approved hold, and nothing in its rules
  contradicts the criterion. Two caveats. First, its wording: a hold is never "in the ledger", so
  I read it as "no approved authorization on record"; the ledger is stricter than the criterion
  and also refuses to settle an authorization that was declined or is already settled. Second,
  the real world: card schemes do let a merchant present a transaction that was never authorized
  online, and the issuer normally has to pay it, with only a limited right to dispute it
  afterwards. Had the brief meant that, E6 would take 180.00 and Day 4 would close at 285.00.
- **Criterion 5.** Correct as a rule and tested on a stream without E7, where Auth-B is approved:
  the ledger balance stays 465.00 and the available balance drops to 375.00. In the stream as
  given the "if" is false. E7 arrives first on Day 5, the available balance is −155.00, and
  Auth-B is declined.

## Part 2 — Approaches abandoned

Grouped by when they were dropped; times are from WORKLOG.md. Items 8 to 11 were considered and
set aside at the plan review, before any code was written.

1. **Summing six independently rounded daily accruals (plan, dropped 19:03).** The first plan had
   interest at 1.03. Computing the exact figure (1.018) showed that this overstates by more than
   a fils and is exactly the remainder criterion 8 talks about. Replaced by carrying the
   remainder forward.
2. **My first argument against criterion 6 (plan, dropped 19:03).** I had written that at the end
   the available balance is 465.00 where it "should" be 375.00, because without E7 Auth-B would
   have been approved. That compares with a world in which E7 never happened. The criterion talks
   about the state before E7, where the available balance was also 465.00. The argument proved
   nothing and was replaced.
3. **`BigDecimal` for money (plan, dropped 19:36 before any code).** `BigDecimal` equality depends
   on scale, so 1.0 and 1.00 are different values. Whole fils in a `Long` cannot be stored at the
   wrong precision and need no rounding mode for addition.
4. **A mutable table of authorization states (dropped 19:40).** The first design kept an
   "authorization book" updated on every event. A second copy of state can disagree with the log
   it came from. The state is now read off the event log each time it is needed.
5. **Tests that let an overdraft survive a night (dropped 19:43).** When the fee run went in, four
   older tests of reversals and settlements failed: their scenarios crossed a day boundary while
   overdrawn and a fee appeared that the expectations did not have. The code was right. I moved
   those scenarios inside one day so they test only what their names say.
6. **An append-only accrual journal (dropped 19:44).** I considered booking one accrual record per
   day, plus correction records every time a back-valued entry changed a past balance. It
   produces the same numbers with a second journal to keep consistent, and the brief asks for a
   single interest credit. The schedule is derived from the balances instead. The price is that
   the figure shown for a day on its own evening is provisional (AMBIGUITIES.md, C4).
7. **Reading the Day 6 balance in fee tests (dropped 19:44).** Two fee tests asserted the final
   Day 6 balance and broke when capitalisation was added (466.02 instead of 465.00). They now
   read the balance after fees from the end-of-day report.
8. **"A fee, once assessed, is final" (considered during plan review, not built).** Simpler: no
   compensating entries. It leaves the customer 75.00 of fees out of pocket for a debit the bank took
   back in full, and leaves fees standing against days that are no longer overdrawn. Final
   balance would be 390.92 instead of 466.02.
9. **"A day is assessed once, at its own close" (considered during plan review, not built).** No
   retroactive fees at all: E7 would cost one fee, for Day 5. It does not fit criterion 1, which
   I accept and which evaluates Day 2 again at the end of Day 5, "before any fee is assessed".
10. **Posting the orphan settlement as a forced debit (considered during plan review, not
    built).** See the note on criterion 4.
11. **Sorting the stream by booked day before replaying it (considered, not built).** It would
    hide the late arrival of E10. The brief says to replay in the order given. A test shows the
    final numbers are the same either way.
12. **A failing test on "a reported closing balance never changes" (dropped 19:50).** It fails
    against this design too, but it is a weaker statement of the same root cause as the test I
    kept, so it went into the architecture note instead.
13. **Letting a reversal carry any value date (dropped 20:14).** While trying variations of the
    stream I valued E7 on Day 5 and left its reversal on Day 2. The ledger accepted it and showed
    620.00 in Days 2 to 4 that had never been there, with 0.74 of interest on top. From then on a
    reversal valued before its original was refused; item 21 closes the other direction.

The rest came out of an independent review of the finished code (20:37).

14. **Letting any event move the clock.** The day advanced before the event was validated, so one
    stray event stamped "Day 7" closed all six days and capitalised interest, and was only then
    rejected. An event is now checked for form first, and a malformed one changes nothing.
15. **Forward value dates.** I had accepted an entry valued after its booked day. The review
    showed the hole: a debit booked today and valued in two days is invisible to an authorization
    in between. The brief has no such event, so they are now refused rather than half supported.
16. **A settlement valued before its authorization.** The same mistake as item 13, in another
    handler: it overdrew days before the customer had spent anything. Now refused.
17. **Fees before interest, and no second look.** On the last day the fee run came before the
    interest credit and never saw it, so an account at −0.50 that earned 2.00 kept a fee for a
    day it closed at +1.50. The fees are now looked at once more after the credit.
18. **The first version of the failing test.** It asserted that Auth-B should end up approved,
    and its own comment said that this must never be made true. A test that cannot be passed
    without doing something wrong tests nothing about the design. It now asserts the part that
    is missing and could be built: the report should flag a decision taken on a balance that was
    later withdrawn.
19. **Two "executable" checks that only did arithmetic.** `NumbersTest` asserted that E7 reaches
    back three days and E9 four, and called it evidence about a back-value limit the ledger does
    not have. Removed; NUMBERS.md states the arithmetic as arithmetic.
20. **"Three decisions move the final balance."** Seven do. AMBIGUITIES.md now lists all of them,
    and `tools/alternatives.py`, a second model that shares no code with the ledger, reproduces
    each figure. One figure was also wrong: interest frozen at each evening's balance is 0.83,
    not 0.84.

And from a second reader who played the examiner (20:45):

21. **A reversal valued later than its original.** Item 13 closed one direction only. The other,
    still allowed, was the one that costs the customer: E9 valued Day 6 would have left all three
    fees standing. A reversal must now carry the original's value date; money given back from a
    later date is a new credit.
22. **Claiming the slow part without measuring it.** The architecture note blamed the fee run for
    the end-of-day cost. Measured, rebuilding the authorization states is the larger term by two
    orders of magnitude. The note now carries the measurements.
23. **A report that never printed −370.00.** The figure of criterion 1 existed only in a test.
    Each fee line now shows the closing balance the fee was decided on.
