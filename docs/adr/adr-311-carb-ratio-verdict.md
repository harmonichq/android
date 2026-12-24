# ADR 311 — How a carb ratio change is judged

Status: proposed, 2026-12-23. The math is in `CarbRatioVerdict` and its tests. Nothing in the app uses it yet: Connor decides that once they have seen what it makes of past changes.

## Context

Connor decided on issue #311 what Better means: the setting is closer to reality, so that with no Control-IQ and no app nothing would be left to do after a meal. A trial has no number of days, and each block of hours has its own verdict.

## Decision

**The insulin a meal needed is the engine's.** `run_burdens` in the engine's `ic.py` already adds up the bolus, the corrections after it as far as they have acted, Control-IQ's basal above or below the programmed rate, and the change of glucose over the correction factor, against the carbs and any for a low. A second version of it would come to disagree with the first.

**Insulin from before the meal is added to it,** by the suggestions' curve (`unitsFromBefore`). The engine leaves it out. Without it a meal eaten soon after a correction seems to have needed less than it did.

| What | Choice | Why |
| --- | --- | --- |
| Window | from the bolus to 5 hours after it, the engine's | The same meals read a weaker ratio the earlier they are read, because carbs are still being absorbed. At 3 hours that is more than a usual change of ratio. |
| Meals under 5¼ hours apart | one, with one ending | Their carbs and insulin cannot be told apart. |
| Usable | every bolus in the changed hours and under one ratio; the pump finished each; glucose read at both ends; under 0.5 U of an earlier meal's insulin at the start | A meal shared with other hours says as much of their ratio. |
| Carbs logged in the window | counted as eaten when they were for that meal's low; any others leave the meal out | The engine's rule. |
| Corrections in the window | counted | They are insulin the meal needed. The engine leaves them out where over 3 U was on board at the meal. |
| Highs and lows | the risk index, LBGI + HBGI, averaged over the window; none with under 7 in 10 readings | Connor's choice on the issue. |

**Meals are weighed by their carbs,** as the engine does. A carb ratio test is off by 17 % ([ADR 229](adr-229-correction-factor-estimate.md)). Everyday meals of about 130 g together are off by as much, so a test counts for that many grams, whatever was eaten in it.

**Nearer the new ratio** means past the middle between the two.

**Sure** means that the middle is outside a range that holds at every look at once: a t-test's confidence sequence, at 20 to 1. An ordinary 95 % range is made for one look and is wrong far more often when it is looked at after each meal. A verdict once given stands.

**The score** is compared with meals under the old ratio, by its square root, which is less lopsided.

* Clearly worse: over it by the same kind of range.
* No worse: not over it by more than one standard error. With no meals to compare, it holds nothing back.

**Worse** when sure of the old ratio, or when the score is clearly worse. **Better** when sure of the new one and the score is no worse. Otherwise **Still measuring.**

## How often it is wrong

1,000 made-up changes from 10.0 to 11.0 g/U, looked at after each of up to 400 meals of 30 to 120 g (`few false verdicts over many looks`):

| What meals really need | Better | Worse | Still measuring | Usually settled after |
| --- | --- | --- | --- | --- |
| 10.0, the old ratio | 0 % | 91 % | 9 % | 175 meals |
| 10.5, the middle | 2 % | 1 % | 97 % | |
| 11.0, the new ratio | 82 % | 1 % | 18 % | 175 meals |
| 12.0, past the new one | 95 % | 1 % | 4 % | 32 meals |
| 11.0, by tests alone | 100 % | 0 % | 0 % | 95 tests |

## What it cannot see

* **An error that every meal shares.** The range narrows as if there were none. With 11.0 the truth, every meal read 5 % too strong left 97 % at Still measuring, and 10 % too strong made 99 % Worse. Carbs that were not logged do that, and so does a wrong basal rate.
* **How far off the new ratio still is.** Better says nearer, not right: a small step toward a distant truth is soon Better.
* **What else changed.** The score takes another basal rate or a new sensor for the ratio's doing.
* **A block of hours whose meals are always followed by another within 5¼ hours.** It has next to no usable meals, and needs tests.
