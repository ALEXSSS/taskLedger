

#  **Time spent**

1) I let UI draft the first implementation and business requirements (so it took some time as it was constantly analyzed by subagents that all requirements are fulfilled)
2) The next day, I reviewed the whole solution trying to deal with ambiguities more(business requirements), made a few changes, and ran it through my harness again, which took around 2-3 hours.

- AI work: 5-6 hours 
- Human review: 1-2 hours
- **Total: around 6-8 hours**

I left the commits unsquashed as you asked and logged all decisions made by both me and AI.

**What I'd do differently with more time**

In a real-life scenario, I would rely less on the LLM and work in these stages:

1. **Requirements (1-2 weeks for a task this size):** Follow a spec-driven (SDD) approach, gathering all the necessary requirements and discussing them carefully with my team. LLM use would be mostly limited to consulting legal documents.
2. **Tests (2-3 days):** Build a thorough test suite that locks in those requirements (TDD).
3. **Architecture (2-3 days):** Prepare the final architecture proposal (work of human and LLM here).
4. **Implementation (1 day mostly for human review):** Implement it with the help of an LLM, with the review converging on the final product.

# BELOW EVERYTHING LOGGED AUTOMATICALLY BY LLM

# WORKLOG

Times are local wall-clock (UTC+3) and come from the machine: `date` output, file timestamps or
commit times. The entries up to 19:34 were written at 19:35, when this file was created, from the
file timestamps of the steps they describe. Every later entry was written at the time it shows.
Four earlier entries were reworded: three at 20:17, from the first person to neutral wording, and one
at 20:42, which took back the words "by hand" (18:37). No time was changed.

The work was done with an AI coding assistant (Claude Code), as the brief permits: the assistant
wrote and ran the code and the checks under instruction. Each entry records a step at the time it
was taken, with the reasoning, including the steps that turned out wrong. The independent reviews
and "readers" in the entries below were further sessions of the same assistant, each started fresh
and given the brief and the repository but none of the work that had led to them.

## 2026-12-26

- **18:04** — Empty Kotlin/Maven project created from the IDE template (`pom.xml`, `src/`).
- **18:37** — Session start. First read of the brief. The six days were worked through as plain
  arithmetic, before any code, and a plan drafted: value-dated balances, end-of-day fee run that re-evaluates past days, authorizations decided
  in real time. Marked criteria 2, 6, 7 and 8 as wrong. Interest total written down as 1.03.
- **19:02** — Plan review. Re-read the brief line by line and checked the machine: JDK 26 present,
  no `mvn` on the PATH, no GitHub CLI.
- **19:03** — Wrote a throwaway script that replays the stream under three fee policies (assess
  forward only / assess and reverse retroactively / assess retroactively but never reverse) and two
  treatments of the orphan settlement. The day-by-day numbers of the plan held. Two things did not:
  - the exact interest is 1.018, so summing six independently rounded accruals (1.03) overstates
    it by more than a fils. Switched to carrying the rounding remainder forward: 1.02.
  - the argument against criterion 6 compared the account with a world in which E7 never happened,
    while the criterion talks about the state *before* E7. Rewrote the argument (see REJECTED.md).
- **19:04** — Smoke-tested the toolchain on a throwaway copy: Kotlin 2.4.10 + JUnit 5 compile and
  run on JDK 26, and a test tagged `known-failing` can be excluded with `-DexcludedGroups`.
- **19:09** — Installed Maven 3.10.3 and the GitHub CLI with Homebrew. Re-ran the smoke test with
  that Maven on JDK 27 and JDK 26: both green. Found that the template's `exec` plugin pointed at a
  main class that does not exist.
- **19:34** — `git init`. Added the Maven wrapper so the suite runs with nothing but a JDK, fixed
  the `exec` main class, removed the IDE hello-world, and kept the brief itself out of the repository.
- **19:36** — `Money`: amounts are whole numbers of minor units (fils) per currency, so nothing can be stored
  at a precision its currency does not have. The first plan said `BigDecimal`; dropped before
  writing any code because scale-sensitive equality (`1.0 != 1.00`) is a trap that integers do not
  have. Inputs with too many decimals are refused, not rounded. Split and half-even division tested.
- **19:39** — Journal and event log. Two append-only lists are the only state; every balance is computed
  from the journal on request (`closingBalance(day)` = all entries valued on or before that day).
  Rejected events are still recorded, with the reason, and write no entry. Reversal posts the
  opposite of each original entry and links to it. An event booked on an earlier day than the
  clock is taken with a late-arrival warning rather than refused: the stream itself contains one.
  24 tests green.
- **19:40** — Authorizations and settlements. A hold is not a ledger entry: it only lowers the available
  balance. The state of an authorization (approved / declined / settled) is read off the event
  log instead of being kept in a mutable table, which was the first idea; a derived state cannot
  disagree with the log. Decisions: hold equal to the available balance is approved (rule says
  "at or above zero"); a settlement needs an approved, unsettled hold on the same account, may
  not exceed it, releases all of it, and is not checked against the balance. 38 tests green.
- **19:43** — End-of-day fee run. Walks every day up to today, oldest first; for each day asks whether the
  closing balance is negative *leaving that day's own fee aside*. Negative with no fee standing:
  assess. Not negative with a fee standing: post a compensating fee reversal. One pass is enough
  because a fee only moves later days. The stream's Day 5 gives fees for Days 2, 4 and 5 (Day 3
  survives at +5.00); Day 6 compensates all three.
  Adding the run broke four older tests: their scenarios let an overdraft survive a night, so a
  fee appeared that the expectations (written before fees existed) did not have. The tests were
  wrong, not the code: moved those scenarios inside one day so they test the reversal and the
  settlement alone. 48 tests green.
- **19:44** — Interest. The rate is the exact fraction 4/10,000. Accruals are not booked day by day: they
  are a schedule derived from the value-dated balances (so a back-valued entry restates them the
  same way it restates the balances), and the only ledger entry is the single credit at the end of
  Day 6. The schedule keeps the exact running total and gives each day the difference between the
  rounded total today and yesterday: 0.10, 0.10, 0.26, 0.19, 0.18, 0.19 = 1.02 for the stream.
  Considered and dropped: an append-only accrual journal with one record per day plus correction
  records on every restatement. More machinery for the same numbers, and the brief asks for one
  credit. Two fee tests had to stop reading the Day 6 balance after the interest credit. 57 green.
- **19:48** — Replay and report. The stream is fed in the order the brief lists it, so E10 (booked Day 5)
  really does arrive after E9 (Day 6) and shows up as a late arrival in the Day 6 block. Each
  end-of-day run stores a snapshot (`DayReport`): balance before and after fees, fee entries,
  days restated since the previous run, interest as known that day, holds, authorization states,
  errors. The summary prints "reported" against "final" closings and both append-only lists in
  full. First full run matched the hand calculation line for line. 67 tests green.
- **19:50** — One test per acceptance criterion, each quoting the criterion and carrying the verdict in its
  name. Accepted ones (1, 3, 4, 5) are asserted as written; refused ones (2, 6, 7, 8) are asserted
  against what is true. Criterion 5 needed a second scenario: in the stream as given Auth-B is
  declined, so the "if" never fires; without E7 it is approved and the criterion holds.
- **19:50** — The deliberately failing test. Chose the one that hurts most: a debit the bank fully takes back
  still leaves Auth-B declined, because the ledger restates derived money (balances, fees,
  interest) but cannot restate a decision already given to a merchant. Considered instead a test
  on "a reported closing balance never changes"; kept that as a topic for the architecture note,
  it is a weaker statement about the same root cause. Tagged `known-failing`: the full suite shows
  76 run, 1 failed; with `-DexcludedGroups=known-failing` it is 75 run, 0 failed.
- **19:55** — REJECTED.md: a verdict for each of the eight criteria (2, 6, 7, 8 refused), the reasoning with
  the numbers, and twelve approaches dropped so far, each with the time it was dropped.
- **19:55** — AMBIGUITIES.md: 46 points in six groups. Three of them move the final balance (is a fee given
  back, which side absorbs the interest rounding, the settlement with no authorization) and are
  shown with the number each alternative would give.
- **19:55** — NUMBERS.md with `NumbersTest` behind it. Halving the fee keeps the same three days charged
  and the same final balance (the fees are compensated anyway); halving the rate gives 0.51; a
  back-value limit or a fee look-back of half the window would both break on Day 2. Listed
  separately the numbers deliberately not invented: an FX rate for the fee on the BHD account, a hold
  expiry, a settlement tolerance, a back-value limit.
- **19:55** — README: how to run (three commands), that the full suite is meant to end in one failure, and
  how to read a day block line by line. The Day 5 excerpt was checked line by line against the
  program's real output. Suite: 81 run, 1 failed by design; 80 green without the tag.
- **20:05** — Part 2, `task2/ARCHITECTURE.md`. Every statement about the code was checked against the code
  (two were wrong in the first draft: "interest of four days" and a second settlement "stranding"
  a hold that is in fact already settled). The UAE points were checked against the Central Bank
  rulebook texts before being written down: Consumer Protection Regulation 5.2.2.4 and Standards
  2.1.1.37, 2.1.2.9, 5.1.1.38-40, 6.1.6.1, 8.1.3.7. Dropped as not verifiable: any rule on value
  dating itself (none found), fixed day counts for card holds, a fee cap for overdrafts. The
  "must not benefit from its own errors" standard turned out to support the decision to give fees
  back automatically; added that to AMBIGUITIES B5. Wording on unmatched settlements corrected in
  REJECTED.md: the issuer has to pay and has only a limited right to dispute.
- **20:14** — Tried nine variations of the stream on a scratch copy to see whether the ledger does what
  was predicted for each (no E9; E9 valued Day 6; E7 of 20.00; a hold of 250.01; E8 before E7; a Day 3
  credit of 375.00; an event on Day 7; ...). Eight behaved as predicted. One did not: with E7
  valued Day 5 and its reversal left on Day 2, the ledger accepted the reversal and showed 620.00
  in Days 2 to 4 that was never there, plus 0.74 of interest on it. Fixed: a reversal may be
  valued on or after the entry it reverses, not before. Also: an event that arrives after Day 6
  was rejected correctly but appeared in no day's block; the summary now lists it. Tests added
  for both and for a split with two leftover fils. Suite: 83 run, 1 failed by design; 82 green.
- **20:17** — Tightened "nothing is ever mutated". An event record's warnings and the lists inside a day
  report were ordinary lists behind a read-only type, so a determined caller could cast and change
  them. They are now read-only copies, with a test that tries. Also: two accounts may not share an
  id. Reworded the header of this log to say plainly who did the typing. 85 run, 1 failed by
  design; 84 green.
- **20:37** — An independent review of the finished code came back (a second reader, given the brief and the
  repository and asked to decide the eight criteria and replay the six days before opening any of
  the documents). Its verdicts and its day-by-day numbers match to the fils. It found four real
  defects, all fixed now:
  - the clock moved before an event was validated, so one stray event stamped "Day 7" closed all
    six days and capitalised interest before being rejected. Events are now checked for form
    first; a malformed one is recorded and changes nothing;
  - forward value dates were accepted, and a debit booked today but valued later was invisible to
    an authorization in between. The brief has none, so they are refused;
  - a settlement could be valued before its authorization (the same mistake as the reversal fixed
    at 20:14);
  - on the last day the fee run never saw the interest credit valued that day, so a day that
    closed at +1.50 could keep its fee. The fees are looked at once more after the credit.

  The report now shows interest restatements the way it shows balance restatements, and prints
  each evening's provisional accrual next to the final schedule. 88 green.
- **20:37** — The failing test, second version. The review pointed out that the first one asserted Auth-B
  should end up approved while its own comment said that must never be made true: a test that
  cannot pass without doing something wrong says nothing about the design. Kept the two facts as
  passing assertions (the money is repaired; the decline stands) and moved the failure to what is
  actually missing and could be built: on the day of the correction the report should flag a
  decision taken on the balance that was withdrawn. It does not. 89 run, 1 failed by design.
- **20:37** — `tools/alternatives.py`: a second model of the six days in about a hundred lines of Python,
  sharing no code with the ledger. The review was right that nothing in the repository reproduced
  the "if decided the other way" figures quoted in the documents; the script from 19:03 had never
  been committed. This one reproduces the ledger's 466.02 and seven alternatives. It also showed
  two things the documents had wrong: seven decisions move the final balance, not three, and
  interest taken from each evening's balance is 0.83, not 0.84.
- **20:37** — Documents brought in line with the review. REJECTED: criterion 6 is now argued as failing
  whichever way the fee question is decided, with the strongest argument for it stated; criterion
  2 names the one reading under which it would hold (a cap of one fee per run) and why I do not
  take it; seven more dropped approaches. AMBIGUITIES: 47 points, all seven balance-moving
  decisions tabulated, B1 no longer leans on a criterion I refuse, the clause numbers behind B5,
  the cost of B6, the provisional evening figures in C4. NUMBERS: the "half of zero is zero"
  answers replaced by the nearest real alternative. README: 89 tests, new report lines. This log:
  the header now says which entries were written from file timestamps and that three were reworded.
- **20:45** — A second independent reader, asked to play the examiner and build a question bank, came back
  with weak spots as well as questions. Acted on these:
  - a reversal valued *later* than its original was still allowed, and that is the direction that
    costs the customer (E9 valued Day 6 leaves three fees standing). A reversal must now carry the
    original's value date; money returned from a later date is a new credit;
  - the report never printed -370.00, the figure of criterion 1. Each fee line now shows the
    closing balance the fee was decided on;
  - the architecture note blamed the fee run for the end-of-day cost without measuring. Measured
    it (100, 200 and 400 accounts): rebuilding authorization states is the larger term by two
    orders of magnitude; doubling the volume makes one decision four times slower and a day eight
    times slower. Section 1 is rewritten on those figures; the checkpoint now says what it must
    carry for the duplicate checks; the one control has a number (start at zero) and admits what
    it does not stop.

  A non-clean build had shown one test too many (a stale class). Counts from a clean build:
  88 run, 1 failed by design; 87 green.
- **20:58** — Reading the end-of-day code once more after the last change: the figure shown beside a fee
  ("Day N closes at ...") was read after the interest credit, so for a fee of the last day it could
  show the balance with interest in it instead of the one the fee was decided on. Read it right
  after the fee run instead; the existing last-day test now asserts it (-0.50). The brief's stream
  is not affected and the report is byte-identical. 88 run, 1 failed by design; 87 green.
- **21:22** — A last read-through by a fresh reader, every document against the code and against `git log`.
  No amount, day or verdict was wrong. It found statements that had gone stale or were inexact,
  corrected in this commit: REJECTED still described the earlier, weaker reversal rule as current
  and said 75.00 where the difference is 75.10 (fees plus the interest they cost); the
  architecture note said the hold state is rebuilt once per account at a close (it is twice) and
  called `postedOn` the booked day; AMBIGUITIES A7 said an authorization's value date is used for
  nothing (it is validated); NUMBERS and README overstated what two tests and the script cover.
  Corrections to this log, left as corrections rather than edits:
  - 20:45: the suite went from 89 to 88 tests because that commit merged two reversal tests into
    one. The stale class only explains why a non-clean build still showed 89.
  - 20:37: the script has eight alternative cases; seven of them move the balance.
  - two small wording commits, at 20:17 and 20:56, have no entry of their own.
- **21:50** — Before publishing: the author name and e-mail in all 25 commits were replaced with the GitHub
  account's login and no-reply address, so that no other address goes public. Compared before
  and after: every commit keeps its content, its message and both of its timestamps; only the
  hashes differ. Nothing had been pushed before. Published at github.com/ALEXSSS/taskLedger with
  this commit.

## 2026-12-27

review by human and final commit
