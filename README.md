# Account ledger core

An in-memory account ledger that replays a six-day event stream for two accounts (AED and BHD) and
prints, for every day, the closing ledger balance, the overdraft fees assessed, the state of every
authorization and the errors. Kotlin, no framework, no persistence; the only dependencies are the
Kotlin standard library and, for the tests, JUnit.

## Run it

You need a JDK and nothing else. The Maven wrapper fetches Maven 3.10.3 and the dependencies on
first use (that first run needs a network connection). Verified with OpenJDK 26 and OpenJDK 27 on
macOS.

```bash
./mvnw test
```

Replays the stream, prints the report and runs all 88 tests. **It ends with `Tests run: 88,
Failures: 1` and `BUILD FAILURE`, and that is the intended result:** the one failure is
`KnownLimitationTest`, the deliberately failing test the brief asks for. Its message starts with
`KNOWN LIMITATION, fails by design`.

```bash
./mvnw test -DexcludedGroups=known-failing
```

The same suite without the deliberate failure: 87 tests, `BUILD SUCCESS`.

```bash
./mvnw -q compile exec:java
```

Prints only the day-by-day report, no test output.

On Windows use `mvnw.cmd` in place of `./mvnw`.

```bash
python3 tools/alternatives.py
```

Optional, needs Python 3. A second model of the six days that shares no code with the ledger. It
reproduces the ledger's final balance and prints what the balance would be under each alternative
reading of the brief that changes it (the figures quoted in AMBIGUITIES.md).

## Reading the output

There is one block per day, printed in the order the days are closed, then a summary. This is
Day 5, the day the back-valued debit arrives (the ACC-002 lines and the ruler lines are left out
here):

```text
DAY 5 - end of day
Events received
  E7   DEBIT ACC-001 AED 620.00, value Day 2
       -> POSTED: debited 620.00, back-valued to Day 2
  E8   AUTHORIZATION ACC-001 Auth-B hold AED 90.00, value Day 5
       -> DECLINED: ledger -155.00 - holds 0.00 - this hold 90.00 = -245.00, below zero

ACC-001 (AED)
  Closing ledger balance before fees      -155.00
  Fee assessments                         Day 2 closes at -370.00  ->  fee -25.00 (entry #6)
                                          Day 4 closes at -180.00  ->  fee -25.00 (entry #7)
                                          Day 5 closes at -205.00  ->  fee -25.00 (entry #8)
  Closing ledger balance after fees       -230.00
  Earlier days restated                   Day 2  250.00 -> -395.00
                                          Day 3  650.00 -> 5.00
                                          Day 4  465.00 -> -205.00
  Interest accrued for Day 5              0.00
  Interest accrued to date                0.10  = 0.10 + 0.00 + 0.00 + 0.00 + 0.00
  Earlier accruals restated               Day 2  0.10 -> 0.00
                                          Day 3  0.26 -> 0.00
                                          Day 4  0.19 -> 0.00
  Active holds                            0.00
  Available balance                       -230.00

Authorization states
  Auth-A  SETTLED        held AED 200.00, settled for AED 185.00; hold released
  Auth-B  DECLINED       asked for AED 90.00; no hold placed
  Auth-Z  NOT ON RECORD  settlement E6 rejected; nothing posted

Errors and warnings
  none
```

| Line | Meaning |
|---|---|
| **Events received** | The events the ledger received that day, in stream order, each with the decision taken and the arithmetic behind it. `POSTED` wrote ledger entries; `APPROVED` / `DECLINED` answer an authorization; `REJECTED` means the event was refused and wrote nothing. |
| **Closing ledger balance before fees** | Everything valued on or before that day, before the end-of-day run assesses or gives back any fee. |
| **Fee assessments** | What the fee run did tonight, and on what figure. The day shown is the day the fee is *for* (its value date), which can be earlier than today; "closes at" is that day's closing balance leaving its own fee aside. A `+25.00` line is a fee given back by a compensating entry. |
| **Closing ledger balance after fees** | The closing balance once the fee run is done. |
| **Earlier days restated** | Days already closed whose closing balance is no longer what the previous report said, because something back-valued arrived. |
| **Interest accrued …** | The interest schedule as known tonight. It is provisional until Day 6: it follows the restated balances, so the figures for earlier days can change from one block to the next. |
| **Earlier accruals restated** | The days whose accrual is no longer what the previous report said. |
| **Interest capitalised**, **Closing ledger balance after interest** | Day 6 only: the single interest credit and the balance including it. |
| **Active holds / Available balance** | Approved holds not yet settled, and the ledger balance minus those holds. |
| **Authorization states** | Every authorization known so far. `NOT ON RECORD` marks a settlement that named an authorization the ledger never saw. |
| **Errors and warnings** | Rejected events, late arrivals and end-of-day problems. A declined authorization is a state, not an error. |

A block is a snapshot of what was known at that close and is never rewritten. The **summary** at
the end shows, per day, the balance that day reported (`reported`) against how the day stands now
(`final`), every fee entry ever written, the same two rows for interest (the `final` row is what
is capitalised), and the two append-only lists in full: the journal of postings and the event
log.

## The six days

| Day | What happens | ACC-001 closes at |
|---|---|---|
| 1 | Credit 1,200.00, debit 950.00 | 250.00 |
| 2 | Auth-A asks to hold 200.00: approved, 50.00 left available | 250.00 |
| 3 | Credit 400.00 | 650.00 |
| 4 | Auth-A settles for 185.00; a settlement for the unknown Auth-Z is rejected | 465.00 |
| 5 | A debit of 620.00 arrives valued Day 2. Auth-B is declined. Fees for Days 2, 4 and 5 | −155.00 before fees, −230.00 after |
| 6 | The debit is reversed, valued Day 2. The three fees are compensated. Interest of 1.02 is capitalised | 465.00 after fees, 466.02 after interest |

ACC-002 receives BHD 10.000 in three instalments (3.333, 3.333, 3.334), booked Day 5 but
delivered after the Day 6 event, and ends at 10.008.

## How it works

- **Two append-only lists hold everything that happened.** The event log holds every event that
  arrived together with the decision taken; the journal holds the postings. Nothing in either is
  ever changed or removed. Corrections are new entries that point at what they compensate.
- **Balances and states are computed from those lists, never stored.** A closing balance is the
  sum of the entries valued on or before that day, so a back-valued entry restates past days
  without touching a record. The state of an authorization is read off the event log. Apart from
  the two lists the ledger keeps only the day it is on and the end-of-day reports it has issued.
- **An event is checked for form before anything else.** A malformed event is recorded as
  rejected and has no other effect; it cannot even move the clock.
- **The end of a day runs in a fixed order.** The fee run looks at every day so far, oldest
  first, and assesses or gives back a fee so that a fee stands exactly where the restated balance
  is negative. Interest is then accrued on the balances the fee run leaves. On Day 6 the accruals
  are credited as one entry, and the fees are looked at once more, because that credit belongs to
  the Day 6 balance.
- **Authorizations are decided once.** A hold is approved if ledger balance minus active holds
  minus the new hold is not below zero. The decision is never revisited, whatever is restated
  later.

## Where things are

| File | What is in it |
|---|---|
| `src/main/kotlin/ledger/Money.kt` | `Currency`, `Money` (whole fils), exact split, banker's rounding |
| `src/main/kotlin/ledger/Model.kt` | Events, the two record types (`EventRecord`, `Entry`), authorization states |
| `src/main/kotlin/ledger/Ledger.kt` | The core: intake, decisions, balances, the fee run, the interest schedule |
| `src/main/kotlin/ledger/DayReport.kt` | The snapshot each end-of-day run stores |
| `src/main/kotlin/ledger/Report.kt` | Turns the snapshots into the text above |
| `src/main/kotlin/ledger/EventStream.kt` | The accounts and the ten events of the brief; `replay()` |
| `src/test/kotlin/ledger/ReplayTest.kt` | The stream against hand-calculated numbers, day by day |
| `src/test/kotlin/ledger/AcceptanceCriteriaTest.kt` | One test per acceptance criterion, with its verdict |
| `src/test/kotlin/ledger/KnownLimitationTest.kt` | The one test that fails on purpose, annotated |
| `src/test/kotlin/ledger/*Test.kt` | Rules in isolation: money, journal, reversals, authorizations, fees, interest, constants |
| `tools/alternatives.py` | An independent model of the six days: the final balance under the alternative readings that would change it |

## Documents

- [REJECTED.md](REJECTED.md) — the four criteria I refuse and why; approaches dropped along the way
- [AMBIGUITIES.md](AMBIGUITIES.md) — every place the brief can be read two ways, and what I chose
- [NUMBERS.md](NUMBERS.md) — every constant, why that value, and what half of it would do
- [WORKLOG.md](WORKLOG.md) — what was done when
- [task2/ARCHITECTURE.md](task2/ARCHITECTURE.md) — architecture decisions, trade-offs and production notes
