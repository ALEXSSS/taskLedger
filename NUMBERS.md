# NUMBERS

Every constant: where it comes from, why it has that value, and why not half of it. Where half means
nothing, the last column gives the nearest real alternative. For the fee and the rate,
[`NumbersTest`](src/test/kotlin/ledger/NumbersTest.kt) runs the ledger with the value halved.

## 1. Fixed by the brief

I did not choose these. The fee, the rate and the interest period are in `LedgerConfig`, the window in
`Assignment.config`, the decimals in `Currency`.

| Constant | Value | Where | At half, or the nearest alternative |
|---|---|---|---|
| Overdraft fee | AED 25.00 | `LedgerConfig.overdraftFee` | 12.50: the same three days are charged (2, 4, 5). Day 3 closes at 17.50 instead of 5.00, Day 5 at −192.50 instead of −230.00. The final balance is the same, because all three fees are given back. |
| Daily interest rate | 0.04 % = 0.0004 | `LedgerConfig.dailyRate` | 0.02 %: interest 0.51 (exact 0.509) instead of 1.02 (exact 1.018). |
| AED decimals | 2 | `Currency.AED` | 1: interest of 1.018 would be credited as 1.0. |
| BHD decimals | 3 | `Currency.BHD` | 2: a day's interest of 0.004 could not be stored. |
| Window | Day 1 to Day 6 | `Assignment.config`; the ledger itself has no last day unless given one | 3: E5 to E10 would fall outside it. |
| Interest period | six days, credited at the end of the last | `LedgerConfig.interestPeriodDays` | 3: two credits, 0.46 at the end of Day 3 and 0.56 at the end of Day 6. E7 would take 0.36 of the first back and E9 return it. ACC-001 still ends at 466.02. |
| Instalments of E10 | 3 | the event itself | 2: the amount splits evenly, and criterion 7 has nothing to test. |
| Fees per account per overdrawn day | at most 1 | `Ledger.reviewFee` | 0: no fee at all. Read as "per end-of-day run", there would be one fee instead of three (AMBIGUITIES.md, B7). |
| Approval threshold | available balance ≥ 0 after the hold | `Ledger.authorize` | Above zero is a minimum balance, below zero an overdraft limit. The brief has neither. |
| Overdraft threshold | closing balance < 0 | `Ledger.reviewFee` | Below zero would be a fee-free buffer. The brief has none. |
| Interest threshold | closing balance > 0 | `Ledger.dailyAccruals` | Below zero would be interest on debts. The brief has none. |
| Opening balances | 0.00 and 0.000 | no opening entry is written | Nothing to halve. |

The rate is a `BigDecimal`, because a floating-point number cannot hold 0.0004 exactly.

## 2. Chosen by me

| Constant | Value | Why this | Why not half, or the nearest alternative |
|---|---|---|---|
| Unit of every stored amount | 1 fils, as a `Long` | An amount cannot have more decimals than its currency. | Half a fils is not money. Smaller fractions exist only inside the interest calculation, in an exact `BigDecimal`. |
| Rounding | to the nearest fils, an exact half to the even neighbour | Favours nobody over many postings. | "Half up" gives the same result here: no exact half occurs (tested). |
| Rounding error in total interest | at most 0.5 fils in the total since Day 1, however long the ledger runs | Each day's remainder is carried into the next. | Rounding each day alone allows 0.5 fils *per day*: up to 3 fils in six days, 1.2 in this stream (1.03 against 1.018). |
| Leftover fils of a split | on the last instalment(s) | The usual convention. | On the first, the total is the same. |
| Smallest instalment | 1 fils | A credit with fewer fils than instalments is refused. | Zero would allow an empty instalment. |
| Smallest amount of an event | 1 fils | A zero amount says nothing; a negative one is the opposite event. | Zero would allow an empty entry. |
| Settlements per authorization; reversals per event; uses of an event id; answers under one authorization id | 1 each | Each names or closes exactly one thing. A malformed request does not use up its authorization id. | Two would mean partial settlement, a double refund, or an id with two meanings (AMBIGUITIES.md, D4, E4, E7, D10). |
| Days a settlement may be valued before its approval; days a reversal's value date may differ from its original's | 0 | Otherwise money appears on, or disappears from, days on which nothing happened. | Any allowance reopens the errors in REJECTED.md, Part 2, items 13, 16 and 21. |
| Fee look-back | no limit: from the earliest value date that arrived since the last run | A back-valued entry changes every day from its value date on, and none before. | Three days: Day 5 would still reach Day 2, but on Day 6 the run would start at Day 3 and leave the Day 2 fee standing after E9. |
| Back-value limit | none | The brief sets none, and E9 needs four days. | Three days lets the error in (E7) and refuses its correction (E9). |
| Forward value dates | 0 days ahead | An authorization always sees every booked debit. | Any allowance needs a rule the brief does not give. |
| Settlement tolerance above the hold | 0 | Money above the hold was never authorized. | A percentage for tips would be a number I made up. |
| Life of a hold | until settled | The brief gives no expiry. | Three days would release money a merchant may still claim. |
| Event and entry numbers | from 1, no gaps | A gap would show that a record was removed. | Nothing to halve. |

## 3. Numbers I refused to invent

Each would have been a constant with no source.

- **An AED/BHD exchange rate.** Without it, an overdrawn BHD account is reported and not charged
  (AMBIGUITIES.md, B9).
- **A hold expiry** (D9).
- **A settlement tolerance** (D5).
- **A back-value limit** (A6). I would add one before going live, but the number is for the bank to decide.
- **A largest number of instalments.** The brief has three. Nothing stops a credit from asking for millions.

## 4. Presentation and test constants

These change no balance.

- Report layout (`Report.kt`): ruler 100, labels 40, amounts 12, six days to a line, and a few other columns
  (4 to 21).
  Five of the report's 242 lines of text are longer than the ruler; at half these widths, 73 would be.
- `InterestTest`: 200 random runs, seed 20261226, amounts up to 5,000.00. The seed is fixed so that a
  failure can be repeated. 200 is arbitrary; the test takes milliseconds.
- `FeeRunTest`: 300 streams of six days, seed 20261227, up to three entries a day of less than 200.00, so
  that balances cross zero both ways. More than 100 fees must be given back, or the test proves nothing.
- `LongRunTest`: 300 streams of forty days with 4 to 24 entries each, one in four on the BHD account, the same
  seed, periods of one to ten days, amounts under 30,000 fils.
  Half of the streams earn 4 % a day, so that interest can decide whether a day is overdrawn. More than 300
  corrections must occur.
- `MoneyTest` splits every amount from 0 to 200 fils into 1 to 7 parts, which covers every remainder.
- `tools/alternatives.py` repeats the brief's fee, rate and window, and one fee per run for B7.
- `ScaleProbe.kt` first replays a hundred copies of the brief's stream. Then it doubles the accounts (400, 800,
  1,600) at six days, then the days (60, 120, 240) at forty accounts, to show the growth.
  Its amounts (100.00, 50.00, 40.00) only keep every authorization approved. It takes about a minute;
  at half the size there would be one doubling fewer.
- Versions in `pom.xml` are the template's or the current releases, not constants of the ledger.

## 5. The numbers the replay produces

The tests (`ReplayTest`, `AcceptanceCriteriaTest`, `InterestTest`) check the ACC-001 rows and the ACC-002
figures that are not zero.

| | Day 1 | Day 2 | Day 3 | Day 4 | Day 5 | Day 6 |
|---|---|---|---|---|---|---|
| ACC-001 closing, as reported that day | 250.00 | 250.00 | 650.00 | 465.00 | −230.00 | 466.02 |
| ACC-001 closing, as it stands at the end | 250.00 | 250.00 | 650.00 | 465.00 | 465.00 | 466.02 |
| ACC-001 interest, as shown that evening | 0.10 | 0.10 | 0.26 | 0.19 | 0.00 | 0.19 |
| ACC-001 interest, final schedule | 0.10 | 0.10 | 0.26 | 0.19 | 0.18 | 0.19 |
| ACC-002 closing, as it stands at the end | 0.000 | 0.000 | 0.000 | 0.000 | 10.000 | 10.008 |
| ACC-002 interest, final schedule | 0.000 | 0.000 | 0.000 | 0.000 | 0.004 | 0.004 |

Fees: three of 25.00 posted on Day 5, for Days 2, 4 and 5; all three given back on Day 6.

The final balance under other decisions is in the table at the top of AMBIGUITIES.md;
`python3 tools/alternatives.py` recomputes it.
