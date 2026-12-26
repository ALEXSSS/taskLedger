# NUMBERS

Every constant in the ledger: where it comes from, why it has that value, and what would happen at
half of it. Constants the brief fixed are listed too, because "why not half" still has an answer.
Where the answer is a number the ledger can produce,
[`NumbersTest`](src/test/kotlin/ledger/NumbersTest.kt) computes it by running the ledger with the
constant halved.

Some constants are thresholds or counts for which half means nothing. For those the last column
gives the nearest real alternative instead.

## 1. Fixed by the brief

I did not choose these. They live in `LedgerConfig` and `Currency` so that tests can vary them.

| Constant | Value | Where | At half, or the nearest alternative |
|---|---|---|---|
| Overdraft fee | AED 25.00 | `LedgerConfig.overdraftFee` | 12.50: the same three days are charged (2, 4, 5), Day 3 closes at 17.50 instead of 5.00, Day 5 at −192.50 instead of −230.00. The final balance is unchanged, because all three fees are compensated on Day 6. |
| Daily interest rate | 0.04 % = 4 / 10,000 | `dailyRateNumerator`, `dailyRateDenominator` | 0.02 %: interest 0.51 (exact 0.509) instead of 1.02 (exact 1.018). |
| AED decimals | 2 | `Currency.AED` | 1 would lose the fils the brief quotes. |
| BHD decimals | 3 | `Currency.BHD` | At 2, 10.000 would split as 3.33 + 3.33 + 3.34 and a day's interest of 0.004 could not be stored. |
| Window | Day 1 to Day 6 | `LedgerConfig.lastDay` | 3: everything booked from Day 4 on (E5 to E10) would fall outside it. |
| Instalments of E10 | 3 | the event itself | With 2 the amount splits evenly, 5.000 + 5.000, and criterion 7 would have nothing to test. |
| Fees per account per overdrawn day | at most 1 | `Ledger.runFees` | The only other whole number is none. Read as "per end-of-day run" instead of "per overdrawn day", one fee would be charged where there are three (AMBIGUITIES.md, B7). |
| Approval threshold | available balance ≥ 0 after the hold | `Ledger.authorize` | A threshold above zero is a minimum balance, below zero an overdraft limit. The brief gives neither. |
| Overdraft threshold | closing balance < 0 | `Ledger.runFees` | A threshold below zero would be a fee-free buffer. The brief gives none. |

The rate is stored as the fraction 4 / 10,000, not as `0.0004`. A binary floating-point number
cannot hold 0.0004 exactly; two integers can.

## 2. Chosen by me

| Constant | Value | Why this | Why not half, or the nearest alternative |
|---|---|---|---|
| Unit of every stored amount | 1 fils (minor unit) as a `Long` | An amount cannot then be stored at a precision its currency lacks. | Half a fils is not money in either currency. Sub-fils precision exists only inside the interest calculation, as an exact integer numerator. |
| Rounding of computed amounts | to the nearest fils, an exact half to the even neighbour | No systematic direction over many postings. | The alternative is "half up". The stream never produces an exact half, so here the two agree to the fils; there is a test. |
| Interest rounding error allowed in the total | at most 0.5 fils for the whole period | Achieved by carrying each day's remainder into the next day. The total is the exact interest rounded once. | Rounding each day alone allows 0.5 fils *per day*: 3 fils over six days in the worst case, 1.2 fils in this stream (1.03 against 1.018). |
| Leftover fils of a split | on the last instalment(s) | The usual convention: the final instalment absorbs the rounding. | On the first instalment the total is the same. |
| Smallest instalment | 1 fils | A credit of fewer fils than instalments is refused rather than posted with empty instalments. | Zero would allow an instalment of nothing. |
| Fee look-back | every day from Day 1 (six days by Day 6) | A back-valued entry can change any earlier day. | Three days: at the end of Day 5 the run would start at Day 3 and never see Day 2, the one day E7 was aimed at. |
| Back-value limit | none within the window | The brief sets none, and E9 needs four days. | Three days admits E7 (booked Day 5, valued Day 2) and refuses E9 (booked Day 6, valued Day 2): the error gets in, its correction does not. |
| Forward value dates | not allowed (0 days ahead) | An entry counts from the moment it is posted, so an authorization never misses a booked debit. | Any allowance needs a rule the brief does not give for what an authorization sees in the meantime. |
| Settlement tolerance above the hold | 0 | Money above the hold was never authorized. | The real alternative is a scheme-style percentage for tips, which would be a number I made up. |
| Life of a hold | until settled; no expiry | The brief gives no expiry and says Auth-B is never settled in the window. | Three days would be an invented rule that releases funds a merchant may still claim. |
| Event and entry numbering | from 1, no gaps | A gap would be the visible trace of a removed record. | Nothing to halve. |

## 3. Numbers I refused to invent

Each of these would have been a constant with no source.

- **An AED/BHD exchange rate** for charging the AED fee to the BHD account. Without it an
  overdrawn BHD account is reported and not charged (AMBIGUITIES.md, B9).
- **A hold expiry period** (D9).
- **A settlement tolerance** (D5).
- **A back-value limit** (A6). I would add one before going live; its value is a policy decision
  that belongs to the bank.

## 4. Presentation and test constants

These change no balance.

- Report layout in `Report.kt`: ruler width 100, label column 40, amount column 12. A few long
  lines already run past the ruler; at half these widths most lines would.
- Property test in `InterestTest`: 200 runs, fixed seed 20261226, amounts up to 5,000.00. The
  seed is fixed so that a failure can be reproduced. 200 is arbitrary: the whole test takes
  milliseconds, so there was no reason to halve it.

## 5. The numbers the replay produces

For reference; each is asserted in `ReplayTest`, `AcceptanceCriteriaTest` or `InterestTest`.

| | Day 1 | Day 2 | Day 3 | Day 4 | Day 5 | Day 6 |
|---|---|---|---|---|---|---|
| ACC-001 closing, as reported that day | 250.00 | 250.00 | 650.00 | 465.00 | −230.00 | 466.02 |
| ACC-001 closing, as it stands at the end | 250.00 | 250.00 | 650.00 | 465.00 | 465.00 | 466.02 |
| ACC-001 interest, as shown that evening | 0.10 | 0.10 | 0.26 | 0.19 | 0.00 | 0.19 |
| ACC-001 interest, final schedule | 0.10 | 0.10 | 0.26 | 0.19 | 0.18 | 0.19 |
| ACC-002 closing, as it stands at the end | 0.000 | 0.000 | 0.000 | 0.000 | 10.000 | 10.008 |
| ACC-002 interest, final schedule | 0.000 | 0.000 | 0.000 | 0.000 | 0.004 | 0.004 |

Fees: three of 25.00 posted on Day 5 for Days 2, 4 and 5; three compensating entries posted on
Day 6; none standing at the end.

What the final balance would be under each alternative reading of the brief is in AMBIGUITIES.md;
`python3 tools/alternatives.py` recomputes those figures with a model that shares no code with the
ledger.
