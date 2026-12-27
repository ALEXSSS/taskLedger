# AMBIGUITIES

Every ambiguity I found in the brief: what I chose, and why. Other documents refer to the points by
label (A1, B5, …). The points E1 to E8 of this list are not the events E1 to E8 of the brief.

Most decisions do not change the final balance of ACC-001. These alternatives do, each taken alone:

| If decided the other way | ACC-001 after Day 6 |
|---|---|
| As built | **466.02** |
| A6: a back-value limit of three days, which lets E7 in and refuses E9 | −254.90 |
| B1: fees and their give-backs are valued on the day the run writes them, not the day they are for | 465.99 |
| B2: a day is assessed only at its own close, never again | 441.00 |
| B5: an assessed fee is final, never given back | 390.92 |
| B6: only the give-backs are valued on the day they are written | 465.95 |
| B10: on Day 6 the interest is taken before the fees of the earlier days are put right, not after | 465.92 |
| C1: interest on each evening's balance as it stood then | 465.83 |
| C1: a hold reduces the balance that earns interest | 465.86 |
| C2: each day's interest rounded on its own, then summed | 466.03 |
| C3: the interest total is rounded down, not to the nearest fils | 466.01 |
| C5: the last day earns no interest | 465.83 |
| D7: the settlement with no authorization is posted as a forced debit | 285.80 |
| D11: the settlement is valued on the day of the authorization, not on its own | 465.87 |

These are the ones found so far; reviews have added to the table more than once (REJECTED.md, Part 2,
items 20, 29, 31 and 43), so I do not claim it is complete. `tools/alternatives.py`, a separate model that
shares no code with the ledger, recomputes every figure.

B7 does not change the final balance, but it changes the answer to criterion 2 (Day 5 would have
closed at −180.00, not −230.00).

## A. Days, order and value dates

**A1. E10 is booked on Day 5 but listed after E9, which is Day 6.**
*Decision:* replay in the order given and accept E10 with a late-arrival warning. It is posted on Day 6
and valued Day 5, so Day 5 of ACC-002 changes from 0.000 to 10.000 and earns interest. *Why:* the
brief says "replayed in this order". Sorting gives the same final numbers (tested) but hides that the
stream is out of order.

**A2. What a "closing balance" is once back-valued entries exist.**
*Decision:* the brief's definition everywhere: all entries valued on or before the day. *Effect:* the
figure can move. Day 2 closed at 250.00, was −395.00 seen from Day 5, and is 250.00 again from Day 6.
The report shows both: `reported` (what was known that evening) and `final` (how it stands now).

**A3. When a day ends.**
There are no timestamps. *Decision:* a day ends when the first well-formed event of a later day arrives,
or when the stream ends. A malformed event does not move the clock; otherwise a stray "Day 7" would
close the whole window. A well-formed event that the books refuse does move it: booked days are the
only clock there is.

**A4. A value date later than the booked day.**
Not in the stream. *Decision:* refused. *Why:* the brief does not say whether an authorization should
see a debit that is booked but not yet valued.

**A5. A booked day or value date outside Day 1..6, or an event after Day 6 has closed.**
*Decision:* refused and logged. An event after the close belongs to no day, so the summary lists it. The
window is a setting of this replay; a ledger with no last day keeps taking events.

**A6. How far back a value date may reach.**
E7 reaches back three days and E9 four; the brief sets no limit. *Decision:* no limit. With a limit of
three, E7 gets in and its correction does not: four fees stand and ACC-001 ends at −254.90. In
production a limit is the first control I would add (task2/ARCHITECTURE.md, section 2).

**A7. The value date of an authorization.**
E3 and E8 carry one, but a hold is not an entry and has nothing to value. *Decision:* checked like any
other value date, then not used.

## B. Overdraft fee

**B1. "Booked with value_date equal to the day assessed."**
The day the fee is *for*, or the day it is *charged*? *Decision:* the day it is for. The Day 2 fee is
posted on Day 5 and valued Day 2. *Why:* criterion 1, which I accept, gives the Day 2 balance "before
any fee is assessed". Those words matter only if the fee then lands on Day 2. The other way, all three
fees land on Day 5 and ACC-001 ends at 465.99.

**B2. Are closed days assessed again when a back-valued entry changes them?**
*Decision:* yes, at the next end of day, from the entry's value date up to today. Earlier days cannot
have changed. *Why:* otherwise a debit avoids the fee by being late. Criterion 1 also looks at Day 2
again at the end of Day 5.

**B3. Does a day's own fee count when deciding whether that day is overdrawn?**
*Decision:* no. *Why:* otherwise the fee itself could keep the day overdrawn and never be given back. A
day at −10.00 that later receives 20.00 would stay at −15.00 only because of the fee.

**B4. Does a fee count in the closing balance of the following days?**
*Decision:* yes; the definition says "all entries". That is why Day 3 closes at 5.00. *Cost:* a fee can
keep an account overdrawn and cause the next fee. That is harsh, and I would raise it with the product
owner. When the cause goes away, the whole chain is given back in one run (tested).

**B5. When a back-valued credit removes the overdraft, is the fee given back?**
The brief says when a fee is assessed, not when it is undone. *Decision:* yes. The end-of-day run posts a
`FEE_REVERSAL`. *Why:* the fee depends on the balance, and a correction should leave the customer as
if the error had not happened. If the error was the bank's, the Central Bank of the UAE's Consumer
Protection Standards (5.1.1.38 to 5.1.1.40) require it. If fees were final, ACC-001 would end at 390.92.
*Cost:* the run cannot tell a correction from any other back-valued credit, so a deposit back-valued as
a favour gets the fees back too. The answer to that is a limit on how far back an entry may be valued,
with a second approver beyond it (A6; task2/ARCHITECTURE.md, section 2).

**B6. When is the fee given back, and from which day does the give-back count?**
*Decision, when:* at the end of the day, like every fee decision. *Cost:* between E9 and that evening the
balance is 390.00, and an authorization in between is decided on that. *Decision, from which day:* the
day of the fee it undoes, so the two cancel on every day. Valued on Day 6 instead, it would leave Days 2
to 5 short by 25.00 to 75.00; interest would be 0.95 and ACC-001 would end at 465.95.

**B7. "Once per day per account."**
Per *overdrawn day*, or per *end-of-day run*? *Decision:* per overdrawn day. One run can charge several
days, but a day never has two fees standing. If it is corrected and overdrawn again, the fee comes back.
As a limit per run, Day 5 would charge only Day 2 and criterion 2 would hold; REJECTED.md says why I do
not read it that way.

**B8. Is a balance of exactly zero overdrawn?**
*Decision:* no. "Negative" means below zero.

**B9. The fee is given in AED; ACC-002 is in BHD.**
*Decision:* a BHD account is not charged; each overdrawn day is reported as an error. *Why:* charging
AED 25.00 needs an exchange rate, and the brief gives none. ACC-002 never goes negative.

**B10. At the end of Day 6, which comes first: the fees or the interest?**
Each depends on the other. *Decision:* day by day. The fees of the earlier days are put right first, then the
interest is credited, then the fee of Day 6 is decided. *Why:* interest first would be earned on balances
still reduced by the three fees: 0.92, and ACC-001 would end at 465.92. The fee of Day 6 comes last
because the interest is valued Day 6, so it belongs to that day's closing balance and may keep the day
out of overdraft.

**B11. Is the fee about the ledger balance or the available balance?**
*Decision:* the ledger balance, as the brief says. Holds never cause a fee.

## C. Interest

**C1. Interest on which balance?**
As known that evening, or as it stands when interest is credited? *Decision:* as it stands then, after
fees. *Why:* interest should follow corrections, just as fees do. On the evening balances it would be
0.83, because Day 5 was overdrawn that evening.

A hold does not reduce the interest: the money is reserved but still in the account. While Auth-A holds
200.00, Days 2 and 3 earn on the full 250.00 and 650.00. The balance changes only when 185.00 is
settled on Day 4.

**C2. "The rounded daily accruals must sum exactly to the capitalized total": which side gives?**
The exact interest is 1.018. Six days rounded one by one give 1.03. *Decision:* round the total once
(1.02) and carry each day's remainder into the next: 0.10, 0.10, 0.26, 0.19, 0.18, 0.19. *Why:* the error
stays within half a fils however long the ledger runs; rounding each day alone can add half a fils *per
day*. *Cost:* Day 5 shows 0.18 where a calculator says 0.19.

**C3. How is a fraction of a fils rounded?**
The brief says "rounded", not how. *Decision:* to the nearest fils; an exact half to the even neighbour,
so that rounding favours nobody. No exact half occurs in this stream (tested). Rounding down would pay
1.01, and ACC-001 would end at 466.01.

**C4. Are daily accruals ledger entries?**
*Decision:* no. They are calculated from the balances; the only entry is the credit at the end of Day 6.
*Why:* the brief asks for "a single credit". *Cost:* the figure printed each evening is provisional. The
six evening figures are 0.10, 0.10, 0.26, 0.19, 0.00, 0.19 and add up to 0.84; the final six add up to
1.02. The report shows both. (This 0.84 is not the 0.83 of C1. The 0.83 is one calculation over the six
evening balances, rounded once; the 0.84 adds six figures that were each printed on a different evening.)
I decided against a second journal for accruals (REJECTED.md, Part 2, item 6).

**C5. Does Day 6 itself earn interest, and does the credit earn interest?**
*Decision:* Day 6 earns on its balance before the credit; the credit does not earn on its own day.
Without Day 6 the total would be 0.83. The credit is valued Day 6, because the brief puts it at the end of
that day.

**C6. Overdrawn or empty days.**
*Decision:* they earn nothing, and the brief has no interest on debts. An account that earned nothing
gets no entry.

**C7. Compounding inside the window.**
*Decision:* none until interest is credited. From the next day it is money like any other and earns.

**C8. What if a back-valued entry reaches a period whose interest has already been credited?**
It cannot happen in the brief's six days; in a ledger that runs on, it will. *Decision:* compensate. The
difference between what was due and what was credited is posted as a new entry, up or down, valued on
the day of that credit. *Why:* every day then ends where it would have if the entry had been on time,
unless an authorization was decided in between: that decision stays (D3).

## D. Authorizations and settlements

**D1. Which "ledger balance" does an authorization see?**
*Decision:* today's balance as known at that moment. It includes back-valued entries already received (E7
counts against Auth-B) but not the fees that come that evening.

**D2. A hold that leaves the available balance at exactly zero.**
*Decision:* approved; the rule says "at or above zero".

**D3. Is a decision revisited when the balance is restated?**
Auth-A was approved on a balance that E7 later made negative; Auth-B was declined on one that E9 later
restored. *Decision:* never. The merchant already has the answer. The ledger should at least flag such a
decision, and does not: that is the failing test.

**D4. A settlement for less than the hold (185.00 against 200.00).**
*Decision:* it closes the authorization and releases the whole hold. The 15.00 is not kept for a second
settlement.

**D5. A settlement for more than the hold.**
*Decision:* refused in full. The excess was never authorized, and the brief gives no tolerance.

**D6. Is a settlement checked against the balance?**
*Decision:* no. The money was reserved at approval, so it is paid even if the account has since gone
negative.

**D7. A settlement that names an authorization the ledger has never seen (E6, Auth-Z).**
*Decision:* refused, as criterion 4 says. I read "not present in the ledger" as "no approved
authorization of this account on record", so a declined or settled one, or one of another account, is
refused too. A card issuer would normally have to pay: Day 4 would close at 285.00 and ACC-001 would end
at 285.80. *Cost:* if a settlement arrives before its own authorization, it is refused and the hold
stays open.

**D8. Does Auth-Z have a "state"?**
It was never an authorization. *Decision:* the report lists it as `NOT ON RECORD` from Day 4 on, so that
a reader finds it.

**D9. How long does a hold live?**
*Decision:* until it is settled. The brief gives no expiry, and I did not invent one.

**D10. The same authorization id twice.**
*Decision:* the second is refused, whether the first was approved or declined. A malformed request was
never answered, so it does not use up the id.

**D11. The value date of a settlement.**
*Decision:* the one it carries, but not before the day of the approval. E5 is valued Day 4, the day the
money leaves, not Day 2, when it was only reserved. *Why:* valued earlier, the money would be missing on
days when it was still in the account. That costs interest (0.87 instead of 1.02 here) and can even
overdraw a day on which nothing had been spent. *Cost:* if an authorization and its settlement both
arrive late, the settlement may be refused. It must then come again as a new event, booked and valued
on the day of the approval or later.

## E. Credits, debits and reversals

**E1. A debit that takes the account below zero.**
*Decision:* posted. Only authorizations are checked against the balance; the fee exists because accounts
can go negative.

**E2. "Three equal instalments" of 10.000.**
They cannot be equal. *Decision:* 3.333, 3.333, 3.334, all valued Day 5, with the extra fils on the last.
An amount with fewer fils than instalments is refused, since one part would be nothing.

**E3. The value date of a reversal.**
May it differ from the original's? *Decision:* no. *Why:* a reversal says "this should never have
happened", so it counts from the same day. If the reversal of a debit were valued earlier, it would
create money on days when the debit had not yet taken it. Valued later, it would leave the overdraft
and its fees standing in between. Money returned from a later date is a new credit.

**E4. What can be reversed.**
*Decision:* a posted credit or debit of the same account, once. Not a settlement, an authorization, a
rejected event or another reversal.

**E5. An amount with more decimals than its currency has (AED 10.005).**
*Decision:* refused, not rounded. The ledger rounds only amounts it calculates itself. `Money.of` refuses
it before an event exists, so the event log has no trace of it.

**E6. Opening balances.**
Both are zero. *Decision:* no opening entry.

**E7. The same event id twice.**
*Decision:* the second is refused, because reversals refer to events by id. A rejected event has used its
id too; a corrected version needs a new one.

**E8. An amount in another currency than the account's.**
*Decision:* refused. An account has exactly one currency. Converting the amount would need an exchange
rate, and the brief gives none.

## F. Output and wording

**F1. What "per day" means in the report.**
*Decision:* each day's block shows what was known that evening, whatever came later. Later changes appear
in later blocks as "earlier days restated".

**F2. Is a declined authorization an error?**
*Decision:* no, it is a state. "Errors and warnings" holds rejected events, late arrivals and end-of-day
problems.

**F3. "Pre-E7 values" and "after E9" in criterion 6.**
*Decision:* "pre-E7" is the state just before E7 arrived, not a world without E7 (REJECTED.md, Part 2,
item 2). "After E9" can mean that moment (390.00) or later (465.00 after the evening's fee run, 466.02
after interest). REJECTED.md answers for both.

**F4. "Closing ledger balance" on a day with a fee.**
*Decision:* both are printed, before and after fees. Criterion 1 makes the same distinction.
