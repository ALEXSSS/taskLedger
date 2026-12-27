# Architecture notes

Part 2 of the submission. Function names refer to
[`Ledger.kt`](../src/main/kotlin/ledger/Ledger.kt).

**The design.** The ledger keeps two append-only lists: an event log (what arrived and what was
decided) and a journal (the postings). Everything else is computed from them when asked for, even the
report of a past evening. Besides the lists it keeps only the current day, the accounts and the
settings. A fee entry also notes the balance it was decided on; nothing is computed from that note.

| Decision | Why | What it costs |
|---|---|---|
| Nothing is updated or deleted; a correction is a new entry. | The record stays complete. | The lists only grow. |
| Balances, holds, authorization states and past reports are computed, not stored. | There is no second copy that can disagree with the record. | Every question reads the history (section 1). |
| Every entry has a value date and a posting date. | The first says which days it counts for, the second when we knew. So any past evening can be shown as it was. | Each day has two figures: as reported and as it stands now. |
| Fees and interest follow the restated balance. | A corrected error should not cost the customer anything. | Closed days can change (section 2). |
| An authorization is decided once. | The merchant already has the answer. | A decision can turn out to rest on a wrong balance. The failing test shows this. |
| Six days are a setting of the brief's replay (`Assignment.config`), not a limit of the ledger. | A real ledger does not stop on Day 6. | More code than six days need. |

For six days and ten events simpler code gives the same figures. Where it would have tied the core to
that size, I chose what a real ledger needs.

## 1. Append-only at scale

**What breaks first.** At a hundred times the volume, a thousand events, nothing does: the replay
takes about a tenth of a second. So I measured how the time grows, with one credit, one
authorization and one settlement per account per day:

| Accounts | Days | Events | One authorization (last day) | Taking all events in | All end-of-day runs | The last one | Its report |
|---|---|---|---|---|---|---|---|
| 400 | 6 | 7,200 | 0.23 ms | 0.8 s | 0.05 s | 22 ms | 0.09 s |
| 800 | 6 | 14,400 | 0.48 ms | 3.0 s | 0.20 s | 98 ms | 0.35 s |
| 1,600 | 6 | 28,800 | 0.98 ms | 12.0 s | 0.81 s | 391 ms | 1.4 s |
| 40 | 60 | 7,200 | 0.26 ms | 0.8 s | 0.05 s | 3 ms | 0.01 s |
| 40 | 120 | 14,400 | 0.51 ms | 2.9 s | 0.17 s | 5 ms | 0.02 s |
| 40 | 240 | 28,800 | 1.05 ms | 11.8 s | 0.70 s | 11 ms | 0.04 s |

Each row is one run on a laptop, so read the growth, not the absolute times. To repeat it:
`./mvnw -q test-compile exec:java@scale`
([`ScaleProbe.kt`](../src/test/kotlin/ledger/ScaleProbe.kt)).

1. *Authorizations break first,* because a merchant is waiting. Each decision reads both lists in
   full: all accounts, from the first day. Twice the history or twice the accounts, twice as slow.
2. *The end-of-day run is next.* For every account it reads the journal again, and once more for every
   earlier day it has to go back over. With nothing back-valued, as in the table, twice the history makes
   a close twice as slow; twice the accounts, four times.
3. *A report* is not part of the close. It is computed when asked for and slows down in the same way.

Memory is not the problem: a posting is a few dozen bytes.

**What I already changed.** The first version was fine for six days but slowed down much faster than
the data grew. The results are the same.

- *Authorizations.* Before: search the whole log for each one. Now: a few passes over the log for all.
- *Balances and interest.* Before: add up each day from the start. Now: one running total, in a report and
  in the interest schedule. The fee walk still adds up each day it looks at.
- *Fees.* Before: check every day from Day 1, every evening. For six days that works well. Now: start
  at the earliest value date that arrived since the last close and go up to today. Earlier days
  cannot have changed; later ones can.
- *Reports.* Before: every evening's report was kept, each with the figures of all earlier days. With
  forty accounts and hardly any events they filled 512 MB by Day 842. Now: computed when asked for.

At 400 accounts and six days one authorization went from 12 ms to about 0.2 ms and the six closes from
29 s to 0.05 s (compared with commit 49f9334 on the same machine). The old close also made the day's
report. That is now separate; the report of the last day takes 0.09 s.

**What grows without bound.**

- *The two lists.* That is intended. Rejected and duplicate events are kept too.
- *The period that is still open.* This is the one that matters. A back-valued entry can change any
  past day, so no part of the history is ever finished with.

**The cheapest change: close the period.** At a cut-off, append one checkpoint record per account:
the closing balance, whether a fee stands, the interest carried forward and the open holds. Then
refuse any entry valued on or before that date, or send it to a separate correction process. Every
scan starts at the checkpoint, and older records can be archived.

- *Cost:* one new record type, one check in `problemWith`, and a new starting point for the functions that
  read the lists from the beginning. Existing records do not change.
- *Do not forget:* the checkpoint must also carry the event and authorization ids it covers, or
  duplicates get through. Reversing an archived event needs the archive.
- *Limit:* this defers the problem. Inside the open period everything is still a scan. Next would be an
  index by account and running balances. I would not start there: an index makes the scan cheaper
  but does not bound it.

## 2. Value-dated entries in production

**What the replay shows.** One late debit changed three closed days, added three fees and cancelled
those days' interest. Its reversal undid that with three more entries. One authorization, declined in
between, stayed declined on a balance that the books now say was never there.

**An old payment is cancelled. What happens to the interest?** Two cases:

- *Interest not credited yet.* It is only a calculation. The ledger redoes it on the corrected balances.
- *Interest already credited.* It is money in the journal and is not rewritten. The ledger works out what was
  due, subtracts what was credited, and posts the difference as a new entry, an `INTEREST_CORRECTION`.

*Example* (a test in `LongRunTest`). The account holds 1,000.00. On Day 4 it is debited 500.00. Interest is
credited every six days. On Day 20 the debit is cancelled:

1. The 500.00 comes back at once, valued Day 4, as if it had never left.
2. That evening the ledger goes day by day from Day 4 to Day 20. A day that was charged only because of the
   debit gets its fee back (none here).
3. When it reaches the last day of a period already credited (Days 6, 12 and 18), it posts the difference:

| Period | Credited | Due | Correction |
|---|---|---|---|
| Days 1 to 6 | 1.80 | 2.40 | +0.60 |
| Days 7 to 12 | 1.20 | 2.41 | +1.21 |
| Days 13 to 18 | 1.21 | 2.41 | +1.20 |

504.21 + 500.00 + 3.01 = 1,007.22, exactly what the account would hold if the debit had never happened. Days 19
and 20 are not credited yet, so they are only recalculated.

- *Why each correction is valued on the day of the credit it corrects,* and not on Day 20: the missing
  interest would itself have earned interest since then. This way every day's balance ends where it would have
  if the entry had been on time, unless an authorization was decided in between: that decision stays. A test
  checks this for every day of 300 random streams of credits and debits.
- *It also works downwards.* If too much was credited, the difference is taken back. That can overdraw a day
  and cause a fee. The ledger gives no notice and sets no limit; a bank would need both.
- *Not covered.* Statements and tax already reported are not corrected. Once a period is closed (section 1),
  the difference should be one entry in the open period.

**Operational surface.**

- *Two figures per day.* What was reported that evening, and what the day looks like now. Statements
  and treasury reports used the first. Someone must decide when to reissue them.
- *Recalculation.* Every late entry redoes fees and interest back to its value date. A customer may
  hear about a fee for a day long past, and then about its refund.
- *Calendar.* Value dates are business days. A bank needs a calendar (in the UAE, Monday to Friday,
  with Islamic holidays confirmed only days ahead), payment cut-off times, and a calendar for each
  foreign currency. The ledger only counts days.
- *Abuse.* Back-valuing can hide an overdraft, earn undue interest or avoid a fee. Here anyone who can
  submit an event can do it, and any back-valued credit that clears an overdraft gets the fee back.
- *Monitoring.* Limits based on value date can be bypassed. They must use the posting date
  (`postedOn`).

**Regulatory surface.** I found no Central Bank of the UAE rule on value dating of customer accounts
as such. The exposure is indirect.

- *Consumer protection.* Fees must be disclosed, and a monthly statement must break down fees and
  interest. A bank may not profit from its own error: it returns the cost at once, without a claim,
  and tells the customer the cause and the impact. This is one reason fees are given back
  automatically. The ledger does not state the full impact: it never checks that Auth-B was declined on
  a wrong balance. Complaints get a final answer within 30 business days and can then go
  to Sanadak, the ombudsman unit.
- *Records.* Kept for at least five years, so that a transaction can be reconstructed. Append-only
  keeps what happened, but the events do not say who did it or why.
- *Internal control.* Two-person approval is expected. An entry that rewrites closed days needs it,
  and here it has none.
- *Reporting.* Regulatory returns and IFRS accounts use closing balances. A back-valued entry can
  change a figure that is already filed.

**The one control: a back-value limit, with a second approver beyond it.**

- *The rule.* Nothing may be valued in a closed period, except through the correction process. Within
  the open period, an entry valued earlier than the limit needs a second person, a reason code and
  an impact report: the days, fees and interest it changes, and the authorizations decided on those
  balances.
- *The number.* It is the bank's policy. I would start at zero days, with exceptions only for named
  feeds that are late by design.
- *Reversals* do not count against the limit while the original is in the open period. Otherwise a
  three-day limit would let the error in (E7) and hold back its correction (E9).
- *What it does and does not do.* It does not stop a wrong debit. It makes changing the past rare,
  approved and explained. It also sets the boundary the checkpoint needs, so I would build it first.

## 3. Authorization lifecycle

An authorization is `APPROVED`, `DECLINED` or `SETTLED`. A matching settlement takes it from approved
to settled. To match, a settlement must:

- be well formed, and arrive after the approval and before the last day (if there is one) has closed;
- name this authorization, on the same account;
- be for no more than the hold;
- be valued no earlier than the day of the approval.

The first one that matches closes the authorization. If it is for less, the rest of the hold is
released. Every other ending:

| How it ends in the model | Real-world case | What I would require |
|---|---|---|
| **Declined.** The hold would take the available balance below zero. No hold, no entry. A later settlement is refused too. | Not enough money at the till. | Final, and recorded with its arithmetic (done). If the balance later proves wrong, as with Auth-B, list the decline for follow-up (missing). |
| **Rejected before a decision.** The request is malformed (unknown account, wrong currency, amount not positive, day outside the window, value date after the booked day, duplicate event id), comes after the window has closed, or reuses an authorization id. | A network retry; a malformed message; a request after the cut-off. | A retry gets the *original* answer; the model returns an error. A request after the close should be decided in the open period. A ledger with no last day always has one; the six-day replay has none and refuses the request. Anything else is refused with a reason and holds nothing (done). |
| **Approved, and nothing arrives.** The hold stays. The same happens if its settlement came first, or named an unknown or a wrong authorization. | An abandoned purchase; a hotel or car-hire hold; a merchant that never ships; messages out of order; a wrong reference. | Expire the hold after a period set by transaction type, by appending a release record. Still post a settlement that comes after expiry, and flag it. Keep an unmatched settlement and retry it when its authorization arrives or its reference is corrected. |
| **Approved, but the settlement is refused.** It is above the hold, names another account, is valued before the approval, comes after the window has closed, or is malformed. The hold stays until a correct one comes. | A tip or fuel adjustment; a currency difference; a record sent to the wrong account, misdated, late together with its authorization, or after the close. | Never leave the hold stranded. *Above the hold:* accept within a set tolerance; beyond it, post and dispute the excess; release the hold either way. *After the close:* post in the open period. *Valued before the approval:* post, valued on the posting day. *Wrong account or malformed:* send it back, and keep the hold until it is corrected or expires. |

**Two endings are missing.** A hold cannot *expire*, and it cannot be *cancelled*: a merchant cannot
void a sale, and the bank cannot release the holds of a blocked card or a closing account.

**The mirror case** is a settlement with no open authorization: unknown, declined or already settled.
The model refuses it. A card issuer normally has to pay first and can only dispute it afterwards,
under the rules of the card scheme.

## 4. What I cut and why

| Cut | Why | Production risk it defers |
|---|---|---|
| Kept in memory; events taken one at a time. | The brief excludes persistence. | A crash loses the ledger. Two authorizations at the same moment can both pass the balance check. |
| No indexes, running balances or stored holds. | Nothing to keep in step; easy to verify. | Slow authorizations and long closes (section 1). |
| No period close and no back-value limit. | The stream needs to reach back four days. | The past can be changed without limit (section 2). |
| Days are whole numbers. No value date after the booked day. | That is all the brief uses. | No time zones, cut-offs, business calendar or post-dated entries. |
| The clock is the booked day of the events. | The brief has no other clock. | One event with a wrong later day closes the days before it, and what follows counts as late. With no last day, nothing limits how far. |
| Accounts are fixed at the start, at zero. | The brief has two accounts and no account events. | No opening, closing or blocking an account. |
| Debits and settlements are not checked against the balance; no overdraft limit. | The fee rule assumes accounts can go negative. | Unlimited credit for a flat daily fee. |
| One currency per account. | No exchange rate is given. | No foreign-currency postings. |
| An amount with too many decimals is refused before it becomes an event. No upper limit on amounts or on the number of instalments. | The amounts in the stream are small and well formed, and E10 has three instalments. | A bad amount leaves no trace in the log. A balance above about 9 × 10^16 AED stops the run. One credit can ask for millions of instalments and gets a posting for each. |
| Decisions made on a balance that later changed are not *flagged*. | Changing them would be wrong. Flagging them is one more step every evening; it is left open as the failing test. | Harm to a customer that nobody sees. |
| No hold expiry, cancellation, tolerance or second clearing. Unmatched settlements are refused. | The stream needs none, and I would have had to invent the numbers. Refusing is criterion 4, which I accept. | Stranded holds, unpaid merchant claims, breach of scheme rules. |
| Past reports are computed again, not kept. | The lists and the settings always give the same result. | What a customer was told is not on record. A change in the code or the rate would change old reports. |
| One-sided postings: no income side for fees, no expense side for interest. | The brief asks for account balances. | Nothing to reconcile with a general ledger. |
| One interest rate, simple within a period; periods are a fixed number of days. Accruals are not postings. | The brief. | No calendar months, tiers or tax. Each evening's figure is provisional. No notice of a correction. |
| A flat fee, in AED only. A fee can keep an account overdrawn. No cap or waiver. | The rule as given; no exchange rate. | Conduct risk. An overdrawn BHD account is reported but not charged. |
| No user, approver or reason code on events. | The brief has no actors. | Nobody answers for a back-valued entry. The fee run cannot tell a correction from a favour. |
| A duplicate gets an error, not the first answer. A late event only gets a warning. Missing events are not noticed. | One stream, replayed once. | Retries fail; a lost event goes unseen. |
| A reversal undoes a whole credit or debit, once, from the value date of the entry it undoes. | That is what the stream does. | No partial reversal, refund or chargeback. |
