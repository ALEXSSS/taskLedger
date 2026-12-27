#!/usr/bin/env python3
"""What ACC-001 would end on if an open question of the brief were decided the other way.

A second, independent model of the six days: about a hundred lines of plain Python that share no
code with the Kotlin ledger. It exists for two reasons:

  * it reproduces the ledger's result (466.02) from scratch, as a cross-check;
  * it produces the "if decided the other way" figures quoted in AMBIGUITIES.md and REJECTED.md,
    which the ledger itself cannot produce because it implements only the decisions taken.

Run:  python3 tools/alternatives.py
"""
from fractions import Fraction

FEE = 2_500                       # fils
RATE = Fraction(4, 10_000)        # 0.04 % a day
LAST_DAY = 6


def round_half_even(x):
    whole, rest = divmod(x, 1)
    if rest > Fraction(1, 2) or (rest == Fraction(1, 2) and whole % 2 == 1):
        whole += 1
    return int(whole)


def replay(fees="follow", fee_valued="day_it_is_for", give_back_valued="like_the_fee", fee_cap_per_run=None,
           orphan="reject", interest_on="restated", rounding="carry", last_day_earns=True, reversal="accept",
           hold_earns=True, settlement_valued=4):
    """Returns (final balance in fils, list of (kind, for_day, posted_day))."""
    entries = []    # dicts: value, amount, fee_for (the day a fee or give-back belongs to, else None)
    fee_log = []
    evening_view = {}

    def post(value, amount, fee_for=None):
        entries.append({"value": value, "amount": amount, "fee_for": fee_for})

    def closing(day, without_fee_for=None):
        return sum(e["amount"] for e in entries
                   if e["value"] <= day and not (without_fee_for is not None and e["fee_for"] == without_fee_for))

    def fee_stands(day):
        return sum(e["amount"] for e in entries if e["fee_for"] == day) != 0

    def end_of_day(today):
        days = [today] if fees == "own_close_only" else range(1, today + 1)
        assessed = 0
        for day in days:
            before_fee = closing(day, without_fee_for=day)
            value = day if fee_valued == "day_it_is_for" else today
            if before_fee < 0 and not fee_stands(day):
                if fee_cap_per_run is None or assessed < fee_cap_per_run:
                    post(value, -FEE, fee_for=day)
                    fee_log.append(("fee", day, today))
                    assessed += 1
            elif before_fee >= 0 and fee_stands(day) and fees == "follow":
                post(value if give_back_valued == "like_the_fee" else today, +FEE, fee_for=day)
                fee_log.append(("given back", day, today))
        evening_view[today] = closing(today)

    # The ACC-001 events of the brief, in fils: (booked day, value day, amount).
    stream = {
        1: [(1, 120_000), (1, -95_000)],                 # E1, E2
        2: [],                                           # E3 is a hold: no ledger entry
        3: [(3, 40_000)],                                # E4
        4: [(settlement_valued, -18_500)] + ([(4, -18_000)] if orphan == "post" else []),   # E5, and E6 if force-posted
        5: [(2, -62_000)],                               # E7, valued Day 2; E8 is a hold request
        6: [(2, 62_000)] if reversal == "accept" else [],   # E9, valued Day 2
    }
    for today in range(1, LAST_DAY + 1):
        for value, amount in stream[today]:
            post(value, amount)
        before_the_fee_run = {d: closing(d) for d in range(1, today + 1)}
        end_of_day(today)

    balances = {
        "restated": {d: closing(d) for d in range(1, LAST_DAY + 1)},
        "before_the_last_fee_run": before_the_fee_run,
        "as_seen_each_evening": evening_view,
    }[interest_on]
    held = {} if hold_earns else {2: 20_000, 3: 20_000}   # Auth-A, until it is settled on Day 4
    earned = [max(balances[d] - held.get(d, 0), 0) * RATE for d in range(1, LAST_DAY + 1)]
    if not last_day_earns:
        earned[-1] = Fraction(0)
    interest = {
        "carry": round_half_even(sum(earned)),
        "each_day": sum(round_half_even(x) for x in earned),
        "down": int(sum(earned)),
    }[rounding]
    return closing(LAST_DAY) + interest, fee_log


def money(fils):
    return f"{fils / 100:,.2f}"


def fees_text(fee_log):
    charged = [str(day) for kind, day, _ in fee_log if kind == "fee"]
    back = sum(1 for kind, _, _ in fee_log if kind == "given back")
    days = "Day" if len(charged) == 1 else "Days"
    return f"for {days} {', '.join(charged) or '-'}; {back} given back"


CASES = [
    ("as built", {}),
    ("A6  a back-value limit of three days: E7 gets in, E9 is refused", {"reversal": "refuse"}),
    ("B1  fees and their give-backs are valued on the day the run writes them", {"fee_valued": "run_day"}),
    ("B2  a day is assessed only at its own close, never again", {"fees": "own_close_only"}),
    ("B5  an assessed fee is final, never given back", {"fees": "final"}),
    ("B6  a give-back is valued on the day it is written, not like the fee", {"give_back_valued": "run_day"}),
    ("B7  at most one fee per account per end-of-day run, oldest day first", {"fee_cap_per_run": 1}),
    ("B10 on Day 6 interest is taken before the fees of the earlier days", {"interest_on": "before_the_last_fee_run"}),
    ("C1  interest on each evening's balance as it stood then", {"interest_on": "as_seen_each_evening"}),
    ("C1  a hold reduces the balance that earns interest", {"hold_earns": False}),
    ("C2  each day's interest rounded on its own, then summed", {"rounding": "each_day"}),
    ("C3  the interest total is rounded down, not to the nearest fils", {"rounding": "down"}),
    ("C5  the last day earns no interest", {"last_day_earns": False}),
    ("D7  the settlement with no authorization is posted as a forced debit", {"orphan": "post"}),
    ("D11 the settlement is valued on the day of the authorization", {"settlement_valued": 2}),
]

if __name__ == "__main__":
    print(f"{'decision':<72} {'ACC-001 after Day 6':>20}   fees assessed")
    for label, options in CASES:
        final, fee_log = replay(**options)
        print(f"{label:<72} {money(final):>20}   {fees_text(fee_log)}")
