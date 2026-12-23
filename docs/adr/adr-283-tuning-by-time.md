# ADR 283 — What holds a tuning suggestion back, and how far the correction factor moves a carb ratio

Status: accepted by Connor in chat, 2026-12-23. Their words are in [the design](../design/tuning-by-time.md)'s Amendments.

## Context

Tuning shows each setting by time of day. Three rules kept suggestions off it: the engine withheld more insulin where there were lows; no carb ratio was suggested until carb-rise tests had the correction factor within ±10 % ([ADR 224](adr-224-carb-ratio-round.md)); and none until every ratio on the pump had an estimate. The carb ratio's range was also widened by the correction factor's whole ±, as if a ratio were made of nothing else.

## Decision

**A low never holds a suggestion back.** Connor: "I don't want lows to hold back"; "it's really hard to attribute a low to a carb ratio." `harmonic_data/lows.py` has the engine keep the verdict it had before it looked at the lows. They are shown beside the suggestion. A lower basal where lows recur is still suggested.

**The correction factor never holds a carb ratio back.** The factor is only in the part of a meal that is glucose going up or down, which is small beside its carbs. On Connor's own history a factor a third off moved the ratio by less than 1 %. Asked whether to suggest without carb-rise tests: "Yes, do that".

**Possible is Measured moved as far as the factor moves it.** For readings where

    1 / ratio = units / carbs + change / (factor x carbs)

the engine serves `by_factor`, the second term's part for each block's meals. With a factor `k` times the one used, the ratio is

    1 / (1 / ratio + by_factor x (1 / k - 1))

* Everyday meals were read with the pump's factor P. With one measured, M give or take m, `k` is M(1 - m) / P and M(1 + m) / P, for each P in those hours. With none, it is 1 - 0.34 and 1 + 0.34, a single test's ±.
* A carb ratio test is read with the measured factor, so its `k` is 1 - m and 1 + m, and its part is its own change.
* `k` is never under a tenth: tests far apart can make m more than the factor itself.
* Both of Measured's ends are moved, and Possible holds those and Measured. It is never narrower than Measured.
* m leaves the overnight corrections out, but where they lie so far apart that the ± with them is wider, that one is used, as before.

**Each time of day stands alone.** A stretch is where the pump has one value, joined across midnight, and cut where a suggestion begins or ends. A ratio with no estimate no longer holds back another's suggestion. A meal eaten with a later one counts in each stretch by its share of the carbs, and is one dot, at its own time.

**A reading far from the rest is not drawn, and counts.** Beyond 1.5 times the middle half's spread, by logs. Connor: "Keep counting them but drop them from the graph", so that they do not stretch its scale.

## Consequences

* More is suggested than before, toward more insulin too. Nothing is dosed from it: a suggestion is only ever programmed on the pump by hand.
* The engine also held a ratio back for days on which carbs were taken before a low. That hold is gone with the others, and those days are not shown.
* An answer saved before `by_factor` was served has no Possible until the engine has run again.
