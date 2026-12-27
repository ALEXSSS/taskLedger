# REJECTED

Part 1: the acceptance criteria I refuse. Part 2: the approaches I dropped along the way.

## Part 1 — Acceptance criteria

Four of the eight criteria are wrong: 2, 6, 7 and 8. Each criterion, accepted or refused, has a test named
`criterion N …` in [`AcceptanceCriteriaTest`](src/test/kotlin/ledger/AcceptanceCriteriaTest.kt).

| # | Criterion, shortened | Verdict | In one line |
|---|---|---|---|
| 1 | Day 2 closes at −370.00 when evaluated at the end of Day 5, before fees | Accepted | 1,200.00 − 950.00 − 620.00; a hold is not a ledger entry |
| 2 | E7 causes exactly one overdraft fee, on Day 2 | **Refused** | It causes three: for Days 2, 4 and 5 |
| 3 | The Day 4 settlement of Auth-A must be accepted | Accepted | An approved hold of 200.00 is settled for 185.00 |
| 4 | A settlement naming an unknown authorization is rejected; funds stay | Accepted, with a note | No hold, so nothing to settle |
| 5 | If Auth-B is approved, its hold lowers available but not ledger balance | Accepted, never triggered | True as a rule; in this stream Auth-B is declined |
| 6 | After E9, all balances and fees return to their pre-E7 values | **Refused** | E9 itself returns 620.00; the fees come back only by later entries, and nothing is undone |
| 7 | The three BHD instalments must each be 3.334 | **Refused** | 3 × 3.334 = 10.002, not 10.000 |
| 8 | A remainder between the accruals and the capitalised total is discarded | **Refused** | Contradicts the rule that they sum exactly |

### Criterion 2 — refused

> E7 causes exactly one overdraft fee to be assessed, on Day 2.

E7 arrives on Day 5 and is valued Day 2, so that evening Days 2 to 4 are checked again, and Day 5 for
the first time:

| Day | Closing before that day's fee | Fee | Closing after |
|---|---|---|---|
| 2 | 250.00 − 620.00 = −370.00 | 25.00 | −395.00 |
| 3 | −395.00 + 400.00 = 5.00 | none | 5.00 |
| 4 | 5.00 − 185.00 = −180.00 | 25.00 | −205.00 |
| 5 | −205.00 | 25.00 | −230.00 |

Three fees, not one.

- Day 3 just escapes: it closes at 5.00.
- Days 4 and 5 would be overdrawn even without the Day 2 fee: they stand at −155.00.
- Without E7 there would be no fee at all, so all three are caused by E7.
- If each day were assessed only once, at its own close, there would be one fee, but for Day 5, not Day 2.
  The criterion is wrong then too.

**One reading makes it true**, and I do not accept it: "once per day per account" as one fee per
*end-of-day run*. Day 5's run would charge only Day 2, and E9 would arrive before the next one. But the
rule counts "*that day's* closing ledger balance", so the day that matters is the overdrawn day, and
Days 4 and 5 are overdrawn too. Under that reading they would only be charged later, and "exactly one"
would depend on when E9 happens to arrive. (`tools/alternatives.py` runs this case.)

### Criterion 6 — refused

> After E9, all balances and fees return to their pre-E7 values.

"Pre-E7" is the state just before E7: Day 4 closed at 465.00, no fees, no open holds.

E9 is one entry of +620.00. It does not touch the three fees. The brief says when a fee is assessed, not
when it is given back, so what happens to them is a decision. I compare three:

| Decision | Right after E9 | After Day 6's fee run | Criterion |
|---|---|---|---|
| Fees are final | 390.00 | 390.00; the account stays 75.10 short (the fees and 0.10 of interest) | false |
| Fees follow the balance, that evening (**as built**, B5 and B6) | 390.00, three fees standing | 465.00, no fee standing | true of the net figures, from the evening |
| Fees follow the balance, at once | 465.00, no fee standing | the same | true of the net figures, at once |

I refuse it for three reasons.

- **The brief's rules do not make it true.** They never give a fee back; a ledger that adds nothing to them
  ends 75.10 short. Here the figures return because of two decisions of mine: a fee follows the
  restated balance (B5), and a give-back counts from the day of the fee it undoes (B6). The 390.00 in
  between is also my choice, so I do not hold it against the criterion.
- **Nothing "returns" in an append-only ledger.** E7, E9, the three fees and their three reversals all stay in
  the journal, and the Day 5 report still shows −230.00 and three fees. The values are restored by
  compensation.
- **Auth-B stays declined.** That is neither a balance nor a fee, but it is what reached the customer. The
  failing test is about this.

**The best argument for it:** E9 carries E7's value date, and the fee rule uses value-dated balances, so the
rule itself already gives the fees back. I do not think it goes that far: it says nothing about a fee
already in the journal. Whoever reads it that way will find that the values in this ledger agree with
them by the end of Day 6. We then differ only on the words "all" and "return".

**What this ledger does guarantee:** after the fee run of Day 6, Days 1 to 5 close where they would have
without E7, and no fee stands. Every entry E7 caused is still in the journal, and decisions made in the
meantime are not revisited.

### Criterion 7 — refused

> The three BHD instalments in E10 must each be BHD 3.334.

3 × 3.334 = 10.002. E10 credits 10.000, so 0.002 BHD would come from nowhere. 10.000 does not divide into
three equal amounts of three decimals. The ledger posts 3.333 + 3.333 + 3.334 = 10.000.

### Criterion 8 — refused

> If the rounded daily interest accruals do not sum to the capitalized total, the remainder is
> discarded.

The brief also says that the rounded accruals *must sum exactly* to the total. If a remainder is thrown
away, they do not.

And there is a remainder. On ACC-001 the six days earn 10, 10, 26, 18.6, 18.6 and 18.6 fils, 101.8 in all,
so 1.02 is due. Rounded day by day they come to 103 fils. A ledger that works this way either pays 1.03,
or pays 1.02 while its own daily records say 1.03.

This ledger carries the remainder into the next day: 0.10, 0.10, 0.26, 0.19, 0.18, 0.19 = 1.02. There is
nothing left to discard.

### Notes on the criteria I accept

- **Criterion 1.** True only if the hold of Auth-A is not a ledger entry and the Day 3 credit does not count
  on Day 2. Both follow from the brief's definition.
- **Criterion 3.** The settlement is below the hold, so the whole hold is released and 15.00 becomes
  available again (AMBIGUITIES.md, D4).
- **Criterion 4.** The rules are silent here and the criterion prescribes a behaviour, so a ledger can simply
  adopt it. (Criterion 6 is different: it claims a result that the rules do not produce.) Two notes. I read
  "not present in the ledger" as "no approved authorization of this account on record", so a declined or
  settled one, or one of another account, is refused too. And in real card schemes a merchant may present
  a transaction that was never authorized: the issuer normally has to pay, with a limited right to
  dispute it. Then Day 4 would close at 285.00.
- **Criterion 5.** True as a rule, and tested without E7: the ledger balance stays 465.00 and the available
  balance drops to 375.00. In the stream as given, E7 arrives first, the available balance is −155.00 and
  Auth-B is declined.

## Part 2 — Approaches abandoned

Times are from WORKLOG.md. Items are in the order they were dropped, except 8 to 11, which were set
aside before any code was written. The reviewers were fresh sessions of the AI assistant that had not
seen the work.

**While planning and building**

1. **Rounding each day's interest and adding it up (dropped 19:03).** It gives 1.03 for an exact 1.018.
   Replaced by carrying the remainder forward.
2. **My first argument against criterion 6 (dropped 19:03).** I said the available balance "should" be
   375.00 and not 465.00, because without E7 Auth-B would have been approved. But the criterion speaks
   of the state before E7, when it was also 465.00.
3. **`BigDecimal` for money (dropped 19:36).** It treats 1.0 and 1.00 as different and accepts any number
   of decimals. Whole fils in a `Long` do neither. It is still used to read and print amounts, and for the
   exact interest, which has fractions of a fils.
4. **A stored table of authorization states (dropped 19:40).** A second copy can disagree with the event
   log. The state is read from the log instead.
5. **Tests that stayed overdrawn overnight (dropped 19:43).** When fees were added, four older tests failed
   because a fee now appeared. The code was right, so I kept those tests within one day.
6. **A journal of daily accruals (dropped 19:44).** Same numbers, one more list to keep consistent, and
   the brief asks for a single credit (AMBIGUITIES.md, C4).
7. **Checking the final Day 6 balance in fee tests (dropped 19:44).** Interest changed it (466.02 for
   465.00, 390.26 for 390.00). The tests now read the balance after fees.
8. **"A fee is final" (not built).** The customer would lose 75.00 in fees for a debit the bank took back.
   ACC-001 would end at 390.92.
9. **"A day is assessed only once" (not built).** A late debit would avoid the fee. It also fits badly
   with criterion 1 (AMBIGUITIES.md, B2).
10. **Paying the settlement that has no authorization (not built).** See criterion 4 above.
11. **Sorting the stream by booked day (not built).** It hides that E10 is late. The final numbers are the
    same (tested).
12. **A failing test on "a reported balance never changes" (dropped 19:50).** It fails for the same reason
    as the test I kept, but shows less.
13. **A reversal valued before its original (dropped 20:14).** It put 620.00 into days where the money had
    never been, with 0.74 of interest. Item 21 closes the other direction.

**After an independent review (20:37)**

14. **Letting any event move the clock.** A stray "Day 7" event closed all six days before it was
    rejected. Form is now checked first.
15. **Accepting future value dates.** An authorization could not see a debit already booked for later. Now
    refused.
16. **A settlement valued before its authorization.** It overdrew days on which nothing had been spent. Now
    refused.
17. **Not looking at fees again after interest.** An account at −0.50 that earned 2.00 kept a fee for a day
    it closed at +1.50. First solved with a second look at the fee; item 37 replaced that.
18. **The first failing test.** It asked for Auth-B to become approved, which must never happen. The test
    now asks for something that should be built: a flag on the decision.
19. **Two tests that only did arithmetic.** They checked numbers, not the ledger. Removed.
20. **"Three decisions move the final balance."** Seven did by that evening's count, and later reviews
    found more (the limit in A6 at 00:30, then items 29, 31 and 43). `tools/alternatives.py` now computes
    each one. One figure was also wrong: 0.84 should have been 0.83.

**After a second reviewer, playing the examiner (20:45)**

21. **A reversal valued after its original.** E9 valued Day 6 would have left all three fees standing. A
    reversal must now carry the original's value date.
22. **Naming the slow part without measuring it.** I had blamed the fee run. Measured, rebuilding the
    authorizations took about a hundred times longer. Item 35 fixes it.
23. **A report that never showed −370.00.** The figure of criterion 1 appeared only in a test. Each fee
    line now shows the balance it was decided on.

**After publication (2026-12-27, 00:30)**

24. **"Criterion 6 fails whichever way fees are decided."** Too strong: if fees were given back at once, the
    figures would return at once. The verdict stands on the reasons given above.
25. **Recognising a repeated message by its text.** An overdrawn BHD account could be reported twice for
    one day, or not at all when the overdraft came back. The report now compares each day's balance with
    what it was the evening before.
26. **Dropping every comma from an amount.** `1,5` was read as 15.00. A comma is now refused.
27. **Timings with no program behind them.** The program was not in the repository. `ScaleProbe.kt` now is.
28. **"Hand-calculated" expected numbers.** The assistant worked them out before the code. The text now
    says so.

**Later the same night (03:01 and 03:37)**

29. **"Eight alternatives move the final balance."** A ninth: interest taken before the fees of the earlier
    days are given back gives 465.92 (B10).
30. **A guess written as a measurement.** NUMBERS.md said that at half the widths "half of the lines" of the
    report would be too long. Counted, it is 73 of 242.
31. **"Nine alternatives, and no tenth."** I had checked the list of decisions, but one was only in the
    code: the day a give-back counts from (B6, 465.95). Checking the code gave one more: rounding the
    interest down (C3, 466.01). The documents no longer give a count.

**From six days to a real ledger (15:06 and 15:24)**

32. **Checking every day for fees, every evening.** For six days that is fine; with years of history it is
    not. The run now starts at the earliest new value date. Two shortcuts would be wrong. Checking
    only that one day misses the days after it: E9 would give back the fee for Day 2 and leave those for
    Days 4 and 5. Checking only after a reversal misses late debits, and E7 is one.
33. **Interest credited once and never corrected.** In a ledger that runs on, a late entry would leave it
    wrong for good. The difference is now posted (AMBIGUITIES.md, C8).
34. **Six days built into the core.** The window is now a setting of the replay.
35. **Searching the whole log for each authorization.** A few passes for all of them give the same answer. At
    400 accounts one authorization went from 12 ms to about 0.2 ms.

**Making the code shorter (17:20)**

36. **Separate passes for past days, corrections and the last day.** One walk over the days does all of it.
37. **Looking at the fee twice on the last day** (item 17). When the interest lifted that day out of
    overdraft, a fee was written and taken back the same evening. Now the interest is credited before the fee of that day, and
    the fee is decided once.
38. **Keeping the report of every evening.** Each repeated the figures of all earlier days. With forty accounts
    they filled 512 MB by Day 842. A past evening is now computed from the two lists and comes out the same.
39. **"The failing test needs figures that the ledger does not keep."** Wrong: the two lists have them all. The
    ledger just never looks back at a decision, and the test now says so.
40. **My own code for rounding and for reading amounts.** The standard `BigDecimal` does both. Amounts are still
    stored as whole fils.
41. **Exceptions for refused events.** A check that failed threw one and `submit` caught it. A check is now a
    line "condition → reason", and nothing is thrown.
42. **Eleven tests that repeated others.** Without them the suite still catches all 109 deliberate mistakes I
    tried.
43. **Two more alternatives that stood in the text and not in the table:** a hold that reduces the interest
    (C1, 465.86) and a settlement valued on the day of its authorization (D11, 465.87).
