# AMBIGUITIES

Every place where the brief can be read more than one way, what I chose and what the choice
changes. Grouped by topic; the labels (A1, B5, …) are used from the other documents.

Seven of these decisions move the final balance of ACC-001. `tools/alternatives.py`, a second
model of the six days that shares no code with the ledger, recomputes each one:

| If decided the other way | ACC-001 after Day 6 |
|---|---|
| As built | **466.02** |
| B1: a fee is valued on the day the run happens, not the day it is for | 465.99 |
| B2: a day is assessed only at its own close, never again | 441.00 |
| B5: an assessed fee is final, never given back | 390.92 |
| C1: interest on each evening's balance as it stood then | 465.83 |
| C2: each day's interest rounded on its own, then summed | 466.03 |
| C5: the last day earns no interest | 465.83 |
| D7: the settlement with no authorization is posted as a forced debit | 285.80 |

B7 changes no balance but changes the answer to criterion 2.

## A. Days, order and value dates

**A1. E10 is booked on Day 5 but listed after E9, which is Day 6.**
The brief says "replayed in this order". Options: sort by booked day; refuse E10 as out of order;
take it as a late arrival. *Decision:* replay literally and accept it with a warning. It is posted
on Day 6 with value date Day 5, so Day 5 of ACC-002 is restated from 0.000 to 10.000 and earns
interest for Days 5 and 6. Sorting gives the same final numbers (a test checks it) but would hide
the fact that the stream is out of order.

**A2. What a "closing balance" is once back-valued entries exist.**
The brief defines it as all entries with value date on or before the day. That makes it a moving
figure: Day 2 closed at 250.00 on Day 2, at −395.00 when looked at from Day 5, and at 250.00 again
from Day 6. *Decision:* use the brief's definition everywhere and print both views: each day's
block shows what was known at that close, the summary shows `reported` against `final`.

**A3. When a day ends.**
There are no timestamps. *Decision:* a day ends when the first well-formed event booked on a later
day arrives, or when the stream ends. Days with no events (none here) are still closed in turn.
A malformed event does not move the clock, whatever day it claims: otherwise one stray event
stamped "Day 7" would close the whole window.

**A4. A value date later than the booked day.**
Not in the stream. *Decision:* rejected. Supporting it raises a question the brief does not
answer: whether an authorization should see a debit that is booked but not yet valued. Refusing
is safer than half supporting it.

**A5. A booked day or value date outside Day 1..6, or an event after Day 6 has closed.**
*Decision:* rejected and logged. The window is all the ledger knows. An event that arrives after
the window has closed belongs to no day's block, so the summary lists it.

**A6. How far back a value date may reach.**
The brief sets no limit; E7 reaches back three days and E9 four. *Decision:* no limit inside the
window. A limit of three would let E7 in and keep its correction out. In production this is the
first control I would add (task2/ARCHITECTURE.md).

**A7. The value date of an authorization.**
E3 and E8 carry one. A hold is not a ledger entry, so it has nothing to value. *Decision:*
checked like any other value date (inside the window, not after the booked day) and otherwise
used for nothing.

## B. Overdraft fee

**B1. "Booked with value_date equal to the day assessed."**
The day the fee is *for*, or the day the assessment *runs*? *Decision:* the day it is for. The
Day 2 fee is posted on Day 5 with value date Day 2. Criterion 1, which I accept, speaks of the
Day 2 balance evaluated at the end of Day 5 "before any fee is assessed": the fee assessed that
evening changes the Day 2 balance, so it is valued Day 2. Valued on the run day instead, all
three fees would land on Day 5 and the final balance would be 465.99.

**B2. Are closed days assessed again when a back-valued entry changes them?**
*Decision:* yes, at the next end of day, for every day from Day 1. Otherwise a debit could avoid
the fee by being late. Criterion 1 presupposes it.

**B3. Does a day's own fee count when deciding whether that day is overdrawn?**
*Decision:* no. The test is on the closing balance leaving that day's fee aside. If the fee
counted, a day at −10.00 that later receives +20.00 would stay "overdrawn" at −15.00 because of
the fee itself, and the fee could never be given back.

**B4. Does a fee count in the closing balance of the following days?**
The definition says "all entries". *Decision:* yes. This is why Day 3 closes at 5.00, and in
general a fee can keep an account overdrawn the next day and attract another fee. That is harsh
and I would raise it with whoever owns the product; it is what the rule says. Such a chain is
unwound in one run when its cause goes away (a test checks it).

**B5. When a back-valued credit removes the overdraft, is the fee given back?**
The brief says when a fee is assessed, never when it is undone. Options: an assessed fee is
final; or the fee follows the restated balance. *Decision:* the fee follows the balance. The
end-of-day run posts a `FEE_REVERSAL` for a day that is no longer negative. Fees are derived from
value-dated balances, and a back-valued correction exists precisely so that the customer is
treated as if the error had not happened. Where the reversed debit was the bank's own mistake it
is also what the Central Bank of the UAE's Consumer Protection Standards (5.1.1.38 to 5.1.1.40)
require: what the error cost the customer goes back immediately, without the customer having to
claim it. Under "final" ACC-001 ends at 390.92. The fee run cannot tell the bank's correction
from any other back-valued credit, so a customer whose late deposit is back-valued gets the fees
back too. Whether that is wanted is a question about who may back-value (A6), not about the fee
run.

**B6. When is the fee given back?**
*Decision:* at the end of the day, like every fee decision, not at the moment the correcting
entry arrives. Between E9 and the end of Day 6 the balance is 390.00. The cost of this choice: an
authorization arriving in that gap is decided on 390.00, although 465.00 is restored the same
evening.

**B7. "Once per day per account."**
Once per *overdrawn day*, or once per *end-of-day run*? *Decision:* per overdrawn day: at most
one fee stands against an account for a day, and one run may charge several days. Fee, reversal,
fee again is possible if a day is overdrawn, corrected and overdrawn again; there are never two
at once. Read as a cap per run, the Day 5 run would charge Day 2 only and criterion 2 would hold;
REJECTED.md says why I do not read it that way.

**B8. Is a balance of exactly zero overdrawn?**
*Decision:* no. "Negative" means below zero.

**B9. The fee is given in AED; ACC-002 is in BHD.**
Charging "AED 25.00" to a BHD account needs an exchange rate, and the brief gives none.
*Decision:* no rate is invented. An overdrawn account in a currency with no defined fee is not
charged and the end-of-day run reports it as an error. ACC-002 never goes negative.

**B10. Does interest credited at the end of Day 6 count for the Day 6 fee?**
The credit is valued Day 6, so by the brief's definition it is part of the Day 6 closing balance.
But the interest itself depends on the balances the fee run leaves. *Decision:* fees first, then
interest, then one more look at the fees. Only the Day 6 fee can be affected, and only one way:
an account that closed slightly negative and is lifted to zero or above by its interest gets that
fee back. The interest does not change as a result, because the day was negative before the
credit either way.

**B11. Is the fee about the ledger balance or the available balance?**
*Decision:* the ledger balance, as the brief says. Holds never cause a fee.

## C. Interest

**C1. Interest on which balance?**
The closing balance as it was known that evening, or as it stands when interest is capitalised?
*Decision:* as it stands at capitalisation, after fees. Interest follows the restated balances
just as fees do. Taken from each evening's balance it would be 0.83: Day 5 would earn nothing
because the account was overdrawn that evening, although E9 later says it never was.

**C2. "The rounded daily accruals must sum exactly to the capitalised total": which side gives?**
The exact interest is 1.018. Options: capitalise the sum of six independently rounded days (1.03);
or round the true total once (1.02) and make the days add up to it. *Decision:* the second, by
carrying each day's rounding remainder into the next day: 0.10, 0.10, 0.26, 0.19, 0.18, 0.19.
The total is then never more than half a fils from the truth however long the period, while
independent rounding drifts by up to half a fils *per day*. The price is that Day 5 shows 0.18
where a calculator says 0.19.

**C3. Which way does an exact half round?**
*Decision:* to the even neighbour, so rounding has no direction. The stream never produces an
exact half (there is a test for that), so this choice does not move a fils here.

**C4. Are daily accruals ledger entries?**
The brief asks for "a single credit". *Decision:* accruals are a schedule derived from the
balances; the only interest entry is the credit at the end of Day 6. The consequence should be
said plainly. The figure printed for a day on its own evening is provisional: the six evening
figures are 0.10, 0.10, 0.26, 0.19, 0.00, 0.19 and add up to 0.84. The accruals that are
capitalised are the six of the final schedule, which add up to 1.02. The report shows both rows
and every restatement in between. Booking each accrual and each correction as a record would
give the same total with a full trail; I judged it not worth a second journal here
(REJECTED.md, Part 2, item 6).

**C5. Does Day 6 itself earn interest, and does the credit earn interest?**
*Decision:* Day 6 accrues on its closing balance before the credit; the credited interest does
not earn interest on the day it is credited. Without Day 6 the total would be 0.83.

**C6. Overdrawn or empty days.**
*Decision:* earn nothing. There is no debit interest in the brief, and an account that earned
nothing gets no interest entry.

**C7. Compounding inside the window.**
*Decision:* none. Interest is simple, day by day, until it is capitalised.

## D. Authorizations and settlements

**D1. Which "ledger balance" does an authorization see?**
*Decision:* the closing balance of the day being processed, as known at that moment. It includes
back-valued entries already received (E7 counts against Auth-B) and excludes fees not yet
assessed, which come at the end of the day.

**D2. A hold that leaves the available balance at exactly zero.**
*Decision:* approved; the rule says "at or above zero".

**D3. Is a decision revisited when the balance is restated?**
With hindsight Auth-A was approved on a Day 2 balance that E7 later made negative, and Auth-B was
declined on a balance that E9 later restored. *Decision:* never revisited. The answer has left
the building. What the ledger should do, and does not, is flag such a decision; that is the
failing test.

**D4. A settlement for less than the hold (185.00 against 200.00).**
Keep 15.00 on hold for a possible second clearing, or release it? *Decision:* one settlement
closes the authorization and releases the whole hold.

**D5. A settlement for more than the hold.**
*Decision:* rejected in full. The excess was never authorized, and the brief gives no tolerance.

**D6. Is a settlement checked against the balance?**
*Decision:* no. The funds were reserved when the authorization was approved, and the settlement
is honoured even if the account has gone negative since.

**D7. A settlement that names an authorization the ledger has never seen (E6, Auth-Z).**
Reject it, or post it as a forced debit, as a card issuer normally has to? *Decision:* reject,
as criterion 4 says; nothing is posted. "Not present in the ledger" is read as "no approved
authorization on record", so a declined or already settled authorization cannot be settled
either. A forced debit would put Day 4 at 285.00 and ACC-001 at 285.80 after Day 6. A known
consequence: if an authorization arrived *after* its own settlement, the settlement would already
have been refused and the hold would stay open.

**D8. Does Auth-Z have a "state"?**
It was never an authorization. *Decision:* the report lists it under authorization states as
`NOT ON RECORD` from Day 4 on, so a reader looking for it finds it.

**D9. How long does a hold live?**
The brief says Auth-B is never settled inside the window and gives no expiry. *Decision:* a hold
stays until it is settled. No expiry period is invented.

**D10. The same authorization id twice.**
*Decision:* the second is rejected.

**D11. The value date of a settlement.**
*Decision:* the one the event carries, but not earlier than the day the authorization was
approved. Valued before that, the debit would overdraw days on which the customer had not spent
anything.

## E. Credits, debits and reversals

**E1. A debit that takes the account below zero.**
*Decision:* posted. Only authorizations are checked against the balance; the overdraft fee
exists because accounts can go negative.

**E2. "Three equal instalments" of 10.000.**
They cannot be equal. *Decision:* as equal as fils allow, 3.333, 3.333, 3.334, with the leftover
fils on the last instalment, all three valued Day 5.

**E3. The value date of a reversal.**
The event carries one; E9 says Day 2, the same as E7. May it differ from the original's?
*Decision:* no. A reversal says "this should never have happened", so it counts from the day the
original counted. Valued earlier it would put the money into days on which the original had not
yet taken it out, and pay interest on it. Valued later it would leave the days in between
overdrawn and their fees standing, which is the one direction that costs the customer. Money
given back from a later date is a new credit, not a reversal.

**E4. What can be reversed.**
*Decision:* a posted credit or debit, once. A settlement, an authorization, a rejected event or
another reversal cannot.

**E5. An amount with more decimals than its currency has (AED 10.005).**
"Stored and rounded to their own precision." *Decision:* refused, not rounded. The ledger rounds
only amounts it computes itself (interest, instalments). The refusal happens where the amount is
read (`Money.of` throws), before an event exists, so such an attempt is not in the event log.

**E6. Opening balances.**
Both are zero. *Decision:* no opening entry is written.

**E7. The same event id twice.**
*Decision:* the second is rejected. Reversals refer to events by id, so ids must be unique.

## F. Output and wording

**F1. What "per day" means in the report.**
*Decision:* each day's block is a snapshot taken at that day's close and never rewritten; later
restatements appear in later blocks as "earlier days restated".

**F2. Is a declined authorization an error?**
*Decision:* no, it is a state. "Errors and warnings" holds rejected events, late arrivals and
end-of-day problems.

**F3. "Pre-E7 values" in criterion 6.**
*Decision:* the state just before E7 arrived, not a world in which E7 never happened. The
difference matters: see REJECTED.md, Part 2, item 2.

**F4. "Closing ledger balance" on a day with a fee.**
*Decision:* both are printed, before fees and after fees. Criterion 1 itself distinguishes them.
