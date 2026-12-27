# Account ledger core

An in-memory account ledger that replays a six-day event stream for two accounts (AED and BHD) and
prints, for every day, the closing ledger balance, the overdraft fees assessed, the state of every
authorization and the errors. Kotlin, no framework, no persistence; the only dependencies are the
Kotlin standard library and, for the tests, JUnit 5 with kotlin-test.

## Run it

You need a JDK and nothing else. The Maven wrapper fetches Maven 3.10.3 and the dependencies on
first use (that first run needs a network connection). Verified with OpenJDK 25, 26 and 27 on
macOS. Older JDKs were not tried; going by the class files of the code and of everything the build
loads, Java 8 should be enough.

```bash
./mvnw test
```

Replays the stream, prints the report and runs all 96 tests. **It ends with `Tests run: 96,
Failures: 1` and `BUILD FAILURE`, and that is the intended result:** the one failure is
`KnownLimitationTest`, the deliberately failing test the brief asks for. Its message starts with
`KNOWN LIMITATION, fails by design`.

```bash
./mvnw test -DexcludedGroups=known-failing
```

The same suite without the deliberate failure: 95 tests, `BUILD SUCCESS`.

```bash
./mvnw -q compile exec:java
```

Prints only the day-by-day report, no test output.

On Windows use `mvnw.cmd` in place of `./mvnw`.

```bash
python3 tools/alternatives.py
```

Optional, needs Python 3. A separate model that shares no code with the ledger. It recomputes the final
balance of ACC-001 as built and under each alternative in the table at the top of AMBIGUITIES.md (and
B7, which does not change the final balance).

```bash
./mvnw -q test-compile exec:java@scale
```

Optional, takes about a minute. Prints the table of timings in task2/ARCHITECTURE.md, section 1.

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
| **Closing ledger balance before fees** | Everything valued on or before that day, before tonight's fee run. Fees from earlier evenings are included: Day 6 shows 390.00, which is 465.00 less the three fees charged on Day 5. |
| **Fee assessments** | What the fee run did tonight. The day shown is the day the fee is *for*, which can be earlier than today. "Closes at" is the balance the decision was made on: everything valued up to that day, without the day's own fee. It includes the fees just written for earlier days and, on the last day of an interest period, the interest just credited. That is why Day 5 shows −205.00 and not −155.00. `+25.00` is a fee given back. |
| **Closing ledger balance after fees** | The closing balance with tonight's fees, but without tonight's interest credit. |
| **Earlier days restated** | Closed days whose balance has changed since the previous report. |
| **Interest accrued …** | Interest as known tonight. It is provisional until Day 6 and changes when earlier balances change. Days with the same balance can differ by a fils (0.19, 0.18, 0.19), because the rounding remainder is carried forward (AMBIGUITIES.md, C2). |
| **Earlier accruals restated** | Days whose interest has changed since the previous report. |
| **Interest capitalised**, **Closing ledger balance after interest** | Day 6 only: the single interest credit and the balance including it. The fees of the earlier days are put right before it, the fee of Day 6 itself is decided after it. |
| **Active holds / Available balance** | Approved holds not yet settled, and the ledger balance minus those holds. |
| **Authorization states** | Every authorization known so far. `NOT ON RECORD` marks a settlement that named an authorization the ledger never decided on. |
| **Errors and warnings** | Rejected events, late arrivals and end-of-day problems. A declined authorization is a state, not an error. |

Two lines never appear for the brief's stream: `Credited interest corrected` (a back-valued entry reached
an interest period that had already ended) and `Received after the window closed`.

A block shows what was known that evening, whatever came later. The **summary** compares what each day
reported (`reported`) with how it stands now (`final`), for balances and for interest. It also lists every
fee entry, the authorization states, the journal and the event log.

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

- **Two append-only lists.** The event log holds what arrived and what was decided; the journal holds the
  postings. Nothing is changed or removed. A correction is a new entry.
- **Everything else is computed, not stored.** A closing balance is the sum of the entries valued on or before
  that day, so a back-valued entry changes past days without touching a record. Besides the two lists the
  ledger keeps only the current day, the accounts and the settings.
- **Every entry has two dates.** The value date says which days it counts for; the posting date says when it was
  written. Leaving out what was posted later shows any past evening as it was: that is how the day blocks
  are made.
- **Form is checked first.** A malformed event is recorded as rejected and has no other effect than using up
  its id. A well-formed event that the books refuse still moves the clock to its day.
- **The end of a day is one walk over the days.** It starts at the earliest day that today's entries have
  changed and goes up to today. On the last day of an interest period (Day 6 here) the interest is credited
  as one entry, or corrected if it was credited before. Then the fee of the day is put right, so that on an
  AED account a fee stands on exactly the overdrawn days. A BHD account has no fee (AMBIGUITIES.md, B9).
- **Authorizations are decided once.** Approved if ledger balance minus holds minus the new hold is not below
  zero. Never revisited.
- **Six days are a setting.** They are in `Assignment.config`. Without a last day the ledger runs on and
  credits interest every period (`LongRunTest`).

## Where things are

| File | What is in it |
|---|---|
| `src/main/kotlin/ledger/Money.kt` | `Currency`, `Money` (whole fils), reading and printing amounts, exact split |
| `src/main/kotlin/ledger/Model.kt` | Events, the two record types (`EventRecord`, `Entry`), authorization states |
| `src/main/kotlin/ledger/Ledger.kt` | The core: taking events in, decisions, balances, fees, interest |
| `src/main/kotlin/ledger/DayReport.kt` | What was known on any past evening, computed from the two lists |
| `src/main/kotlin/ledger/Report.kt` | Turns it into the text above |
| `src/main/kotlin/ledger/EventStream.kt` | The accounts and the ten events of the brief; `replay()` |
| `src/test/kotlin/ledger/ReplayTest.kt` | The stream against the numbers worked out before the code, day by day |
| `src/test/kotlin/ledger/AcceptanceCriteriaTest.kt` | One test per acceptance criterion, with its verdict |
| `src/test/kotlin/ledger/KnownLimitationTest.kt` | The one test that fails on purpose, annotated |
| `src/test/kotlin/ledger/LongRunTest.kt` | A ledger that runs past Day 6: later interest periods, and corrections of interest already credited |
| `src/test/kotlin/ledger/*Test.kt` | Rules in isolation: money, journal, reversals, authorizations, fees, interest, constants |
| `src/test/kotlin/ledger/ScaleProbe.kt` | Not a test: the timing probe behind section 1 of the architecture notes |
| `tools/alternatives.py` | An independent model of the six days: the final balance under each alternative in the table at the top of AMBIGUITIES.md |

## Documents

- [REJECTED.md](REJECTED.md) — the four criteria I refuse and why; approaches dropped along the way
- [AMBIGUITIES.md](AMBIGUITIES.md) — every ambiguity I found in the brief, and what I chose
- [NUMBERS.md](NUMBERS.md) — every constant, why that value, and what half of it would do
- [WORKLOG.md](WORKLOG.md) — what was done when
- [task2/ARCHITECTURE.md](task2/ARCHITECTURE.md) — architecture decisions, trade-offs and production notes
