# Architecture notes

Part 2 of the submission. Everything here follows from the ledger in this repository; function
names refer to [`Ledger.kt`](../src/main/kotlin/ledger/Ledger.kt).

The design in one paragraph: the ledger keeps two append-only lists, an event log and a journal of
postings, and computes everything else from them on demand: balances, the fees that stand,
interest, the state of an authorization. Besides those lists it holds only the day it is on and
the end-of-day reports it has issued. No balance and no authorization state is stored, so none can
drift from the record. That is why the six-day replay is easy to trust, and it is exactly the
property that does not survive growth.

## 1. Append-only at scale

**What breaks first.** At a hundred times the brief's volume, a thousand events, nothing: the
whole replay still takes well under a second. What matters is the curve, and I measured it. One
credit, one authorization and one settlement per account per day for six days, single runs on a
laptop:

| Accounts | Events | One authorization | Taking the events in | Six end-of-day runs |
|---|---|---|---|---|
| 100 | 1,800 | 0.7 ms | 0.3 s | 0.4 s |
| 200 | 3,600 | 3.1 ms | 2.5 s | 3.1 s |
| 400 | 7,200 | 13.6 ms | 21 s | 27 s |

Twice the volume makes one decision four times slower and a day eight times slower. Storage is
not the problem; a posting is a few dozen bytes. Time is, and one function causes most of it:
`authorizations()`. The state of an authorization is not stored, so it is rebuilt on every call
by searching the whole event log once for every authorization ever requested.

1. *The authorization path breaks first,* because it is the only code with a deadline. `authorize`
   calls `ledgerBalance`, a pass over the journal of every account, and `activeHolds`, which is
   that rebuild. A merchant is waiting for the answer.
2. *The end-of-day run breaks next.* `closeDay` asks for the holds and the available balance of
   every account, so it pays for the rebuild twice per account. `runFees` adds its own scans, every
   day since Day 1 for every account, but they are the smaller term: the same 400 accounts with
   credits only close their six days in 0.13 s.

**Where state accumulates without bound.**

- The journal and the event log. Intended: they are the record. Rejected and duplicate events
  grow the log as well, and a hold that is never settled never leaves the set of open holds.
- The end-of-day snapshots (`DayReport`). Each carries the closing balance and accrual of every
  day so far, so together they grow with the square of the number of days.
- The one that matters is not bytes. It is the *open horizon*: any day can be restated by a
  back-valued entry, so no prefix of the journal is ever closed and every computation has to
  start at Day 1. The whole history stays in the working set for ever.

**The cheapest structural change: a period close with a checkpoint.** At a cut-off, append one
record per account holding what the scans would otherwise recompute: the closing balance of day
P, whether a fee stands against it, the exact interest numerator carried forward (the integer
`interestSchedule` already keeps) and the open holds. Add one validation in `wellFormed`, where
events are checked before they can change anything: an entry valued on or before P is refused, or
sent down a controlled correction path. Every scan then starts at the checkpoint, the open holds
are read instead of rebuilt, and everything before P can go to cold storage.

It costs one record type and one rule. No existing record changes shape, and the checkpoint is
itself appended and can be verified by replay. Two things it must not forget: the duplicate
checks search the whole log for an event id or an authorization id, so the checkpoint has to
carry the ids it closes over; and reversing an event from before P means reading the archive,
which belongs on the correction path. It defers the problem without solving it: inside the open
period everything is still a scan. Keying the journal by account and keeping running balances
comes next. I would not start there, because an index bounds nothing; it only makes an unbounded
scan cheaper.

## 2. Value-dated entries in production

**What the replay already shows.** One debit valued three days back changed three closed days,
produced three fees and cancelled the interest accrued on those days. Its correction reached four
days back, needed three more compensating entries, and left an authorization decision of the day
before standing on a balance the books now say was never there. Every figure the ledger had given
out for those days was wrong after the fact, twice.

**Operational surface.**

- *Two truths per day:* what was reported at the close, and what the day looks like now
  (`reported` and `final` in the summary). Statements, fee advices and the positions handed to
  finance and treasury were built from the first. Somebody has to own the rule for reissuing a
  figure that has already gone out.
- *Recalculation.* Each back-valued entry re-runs fees and interest for every day it reaches.
  The customer hears about a fee for a day long past, and then perhaps about its refund.
- *Calendar.* A value date is a business date and the ledger counts integers. A real one needs a
  business calendar (in the UAE, Monday to Friday, with holidays that follow the Hijri calendar
  and are announced as they come), the cut-off of each payment rail, and one more calendar per
  foreign currency.
- *Privilege.* Back-valuing is the textbook way to hide an overdraft, earn interest never due or
  avoid a fee. Here anyone who can submit an event can do it, and the fee run gives a fee back
  after any back-valued credit, whoever asked for it and why.
- *Monitoring.* Limits and transaction monitoring keyed on value date can be sidestepped. They
  have to key on the day the entry was actually posted (`postedOn`).

**Regulatory surface.** I did not find a Central Bank of the UAE rule on the value dating of
customer accounts as such. The exposure is indirect.

- *Conduct.* The Consumer Protection Regulation and its Standards require every fee to be
  disclosed and a monthly statement that breaks down fees and interest; a fee that appears on
  Day 5 "for Day 2" and is given back on Day 6 has to make sense there. They also forbid a bank
  to benefit from its own errors: what the error cost the customer goes back at once, without a
  claim, and the customer is told the cause and the impact. Where the back-valued debit was the
  bank's mistake, that is one reason the fee run gives the fees back by itself. It is also where
  the model falls short: it cannot state the impact, because it does not know Auth-B was
  declined on a balance that was later withdrawn. A complaint gets a final answer within 30
  business days and can then go to the ombudsman unit, Sanadak.
- *Records.* Kept for at least five years, so that a single transaction can be reconstructed:
  the original, the correction, who and why. Append-only gives the first half. The events carry
  no user and no reason.
- *Control.* Dual control ("four eyes") is an explicit expectation of the internal-control
  rules. An entry that rewrites closed days is an obvious candidate, and here it has none.
- *Reporting.* The regulatory returns (Banking Return Forms) and the IFRS accounts are cut from
  closing balances. An entry valued before a reporting date restates a number that may already
  be filed.

**The one control: a back-value limit with dual control beyond it.** No entry may carry a value
date before the last closed period (the checkpoint of section 1), and none earlier than the limit
without a second person approving it, with a reason code and an impact report listing the days,
fees, interest and authorization decisions it would change. The limit itself is policy. I would
start at zero: nothing valued before the current business day without a second approver, relaxed
only for named feeds that are late by design. Under that rule E7 would have met a second pair of
eyes. Under a three-day limit it would not, and only its correction would. A reversal is always
allowed to carry its original's value date. This control does not stop a wrong debit; it makes
rewriting the past a rare, approved and explained event, and it is the same boundary that makes
the checkpoint possible, which is why I would build it first.

## 3. Authorization lifecycle

An authorization in the model is `APPROVED`, `DECLINED` or `SETTLED`, read off the event log. Only
a matching settlement moves it from approved to settled: the first one, on the same account, for
no more than the hold. One settlement closes it even if it is for less; the rest of the hold is
released. These are all the other ways it can end.

| How it ends in the model | The real-world case | Behaviour I would mandate |
|---|---|---|
| **Declined at request.** The hold would take the available balance below zero. No hold, no entry, and the decision is final. | Insufficient funds at the till. | Final, never re-decided, recorded with its arithmetic (done). In addition: when a later correction shows the balance was wrong, as with Auth-B, list the decline for follow-up. The model does not. |
| **Rejected before any decision.** Malformed (unknown account, wrong currency, amount not positive, a day outside the window, a duplicate event id) or reusing an authorization id. It never becomes an authorization. | A network retry or replay; a malformed message. | A duplicate must receive the *original* answer, not an error. The model returns an error. |
| **Approved, and nothing ever arrives.** The hold stays for ever; at the end of the window it is simply still open. The same happens if its settlement arrived first and was refused as unmatched. | An abandoned purchase; a hotel or car-hire pre-authorization; a merchant that never ships; messages delivered out of order. | Expire the hold after a period set by transaction type, by appending a release record. A settlement that arrives after expiry is still posted, and flagged. |
| **Approved, a settlement arrives and is refused.** It is above the hold, names another account, or is valued before the authorization. The settlement is rejected, the authorization stays approved and the hold is stranded. | A tip or fuel adjustment; a currency conversion difference; a clearing record routed to the wrong account. | Do not strand the hold. Accept within a defined tolerance, or post and dispute the excess, and release the hold either way. |

Two things the model cannot express at all. A hold cannot be *cancelled*: there is no event by
which a merchant voids a sale, or the bank releases the holds on a blocked card or a closing
account. And the mirror case, a settlement with no authorization, is rejected with nothing
posted, where a card issuer normally has to pay the merchant's claim and has only a limited right
to dispute it afterwards.

## 4. What I cut and why

| Cut | Why | Production risk it defers |
|---|---|---|
| In memory, single-threaded intake. | The brief excludes persistence. | A crash loses the ledger. Two concurrent authorizations on one account can both pass the balance check. |
| Scans and rebuilt state instead of indexes, running balances or stored holds. | No second copy of state to keep in step; easy to verify. | Authorization latency and batch duration (section 1). |
| No period close and no back-value limit. | The stream needs four days of reach. | Unlimited restatement of the past (section 2). |
| Days are integers, and nothing can be valued after the day it is booked. | The brief counts days and has no forward-valued event. | No time zones, cut-offs or business calendar; value dates on non-business days; no post-dated entries. |
| Decisions are neither revisited nor *flagged* when the balance behind them is restated. | Revisiting is wrong. Flagging needs each decision to keep the figures it was taken on. | Harm to a customer that nobody sees. This is the failing test. |
| No hold expiry, no cancellation, no tolerance; an unmatched settlement is rejected. | No such events in the stream, and each needs an invented number. | Stranded holds, merchant claims left unposted, non-compliance with scheme rules. |
| Single-sided postings: a fee has no income leg, interest no expense leg. | The brief asks for account balances. | The books cannot be shown to balance; nothing to reconcile with a general ledger. |
| Interest is a derived schedule: one rate, simple, capitalised once, never restated after that. | The brief. | A back-valued entry after capitalisation leaves the credited interest wrong. No accrual postings for the accounts, and each evening's figure is provisional. No tiers, no tax. |
| Fees are flat and in AED only; a fee can keep an account overdrawn; no cap, grace or waiver. | The rule as given, and no exchange rate was given. | Conduct risk. An overdrawn BHD account is reported and not charged. |
| No user, approval or reason code on an event; the reason for a decision is free text. | The brief has no actors. | Nobody is accountable for a back-valued entry; the fee run cannot tell the bank's correction from a favour. |
| A duplicate is rejected, not answered idempotently; a late arrival only raises a warning; gaps in the upstream sequence go unnoticed. | One stream, replayed once. | Retries produce errors in place of the original answer. A lost event is not detected. |
| A reversal undoes a whole credit or debit, once, from the original's own value date. | That is what the stream does. | No partial reversal, refund or chargeback. |
| End-of-day snapshots stay in memory. | They are what "reported against final" is printed from. | Quadratic growth (section 1). |
