# ADR 224 — What a carb ratio round counts, and how the correction factor holds its band back

Status: accepted with the pull request for issue #224, 2026-12-23.

## Context

[The design](../design/tuning-rounds.md) fixes the carb ratio round's five steps, its endings and its report. It leaves some terms to this issue: what is level after 3 hours, a temporary basal rate, a bolus canceled part way, and how much a loosely known correction factor widens the band. [ADR 220](adr-220-round-skeleton.md) runs the round, [ADR 221](adr-221-carb-rise-test.md) says what is flat and what darkens Start, and [ADR 223](adr-223-overnight-basal.md)'s going rule and basal rules hold here too.

A ratio that reads too strong means too much insulin at every meal. So each choice counts fewer rounds, and a mistake toward a stronger ratio either does not count or has its size under Limits.

## Decision

| What | Number | Why |
| --- | --- | --- |
| Before | the straight line through the half hour up to the bolus, at the bolus | One reading decides nothing. |
| After | 3 hours after the bolus, the lower of the last half hour's mean and its straight line's end | The lower one asks for less insulin. |
| Not steady | ADR 221's rule for what may be eaten on, looked at again at the bolus | He can bolus just after step 3 went back. |
| Not level | the last half hour is not flat by ADR 221, or the change is worth more than half of the bolus | See below. |
| No reading | in either half hour more than one reading missing, a gap over 11 minutes, or a LOW or HIGH | Those have no number. |
| The drift before | a rise is taken off, for all 3 hours; a fall is left on | Taking a fall off would ask for more insulin. |
| Still to act | 3 % of the bolus, by the curve the suggestions use, is taken off the units | It has done nothing yet. |
| This test | grams ÷ (units that have acted + change ÷ correction factor) | The design's: the units that would have ended level. |

The correction factor is the measured one or, with none, the pump's at that hour. The units are what the pump says it delivered, never what was asked for.

**A change worth more than half of the bolus** does not count. The correction factor turns the change into units, so its error comes in with the change; half bounds it, as under Limits.

**The app names no dose.** It asks for a bolus with the grams, and records what he gives.

**The round's own bolus** is the first he gives while step 3 asks for one, or in the 5 minutes after it went back: he can have had the Bolus panel open. The record starts there, with the pump's number for that bolus and the grams. The app says "Eat 20 g now" as soon as the pump has begun it; its grams come with the pump's history, up to 5 minutes later. Then other grams, none included, end the round as Other carbs. One Control-IQ gives is never the round's own. One given after it is off means that Control-IQ was on, and ends the round.

**What spoils a round besides:** its bolus canceled part way, or given over time; a pre-bolus at any time of it; a temporary basal rate or stopped basal, as ADR 223 has them; no correction factor; carbs from the 4 hours before Start that come to light later; and, as for any round, a time in which nobody knows whether Control-IQ was off, or history the pump no longer has. The first three have names of their own in the rounds' file, under `nightSpoiledBy`: names there are only added.

**A round whose record was lost** with the phone's power reads No history and asks for Control-IQ. One whose own file, `files/harmonic-tuning/carb-ratio.json`, is lost goes on from its record. Before its bolus it has no record, so one that loses its file then is gone.

**Tests and everyday meals are one estimate,** as ADR 223 has it for nights. A test alone is ± 34 %. The everyday figure counts for (34 ÷ its own ±)² tests, less the share of its meals that were tests: a meal within 30 minutes of a test's bolus is the test's own.

**The correction factor widens the band.** Every change of glucose becomes units through it, everyday meals' too. The carb ratio's ± becomes √(its own ±² + the correction factor's ±²), rounded outward. With no correction factor measured, ± 34 % stands for it, as one test alone would have.

**No carb ratio is suggested** while the correction factor's ± is over the Goal's 10 %, or has never been measured, or while the widened range still has the pump's value in it. So a ratio everyday history would have suggested is not shown until the correction factor is known.

## Which way a wrong reading errs

| What goes wrong | Errs toward | What is done |
| --- | --- | --- |
| Carbs from before Start logged late | stronger | Not counted once logged; never logged, see Limits. |
| Glucose rising before the bolus | stronger | Taken off. |
| Glucose falling before the bolus | weaker | Left on. |
| A correction mixed into the bolus | either, by the correction factor's error | The change is at most half of the bolus; see Limits. |
| Control-IQ on, or not known, during it | either | Not counted. |
| Insulin on board at Start, up to 0.30 U | weaker | Left on. |
| Readings missed at either end | either | Not counted. Those between are not used. |
| Carbs not all eaten, or eaten late | weaker | Left on. Still rising at 3 hours is Not level. |
| Basal stopped or temporary | stronger when stopped | Not counted, but for a short cut before the round; see Limits. |

## Limits

Each of these can still read a stronger ratio than is true. The examples are made up.

* **More eaten than the round asked for, and answered No.** 25 g for 20 g reads 25 % too strong. The report asks each time.
* **Carbs before Start that he never logs.** The same, by how much of them is still to act.
* **A wrong correction factor.** When glucose ends higher, one that is too low; when it ends lower, one that is too high. With 2 U, how much too strong the ratio reads:

  | The change is worth | Ended higher, factor 17 % off | 34 % off | Ended lower, 17 % off | 34 % off |
  | --- | --- | --- | --- | --- |
  | 0.25 U | 2 % | 4 % | 3 % | 5 % |
  | 0.5 U | 4 % | 7 % | 6 % | 13 % |
  | 1 U, the most that counts | 6 % | 13 % | 22 % | 57 % |

  So it is large only when glucose ends far lower. Such a round still reads a weaker ratio than the one he gave, only not weak enough, and the band's widening does not cover the last figure. No suggestion rests on it: tests make none, and none shows while the factor is looser than ±10 %.
* **A round that ends lower by more than half of the bolus is not counted,** so what it says for a weaker ratio is lost. A smaller limit would lose more of those, which is why the falls have none of their own.
* **Basal Control-IQ cut before it was off,** for up to 15 minutes in the 2 hours before. At 0.8 U/h that is 0.2 U, a tenth of a 2 U bolus. Much of it shows as a rise before the bolus and is taken off.
* **Still falling at 3 hours,** by up to 10 mg/dL in the last half hour, which is flat. At 40 mg/dL a unit, 10 more is 0.25 U, an eighth of 2 U.
* **A sensor that reads low at the bolus,** or high at the end: 10 mg/dL is the same eighth. It goes either way by chance, and is what ± 34 % is for.

And beside those:

* The start panel's conditions are not checked again when Control-IQ goes off.
* "Not today" is said once, after 2 hours at step 2, as for the carb-rise test.
* Tuning's suggestions for the carb ratio are still the engine's, from everyday meals alone. Tests move the range and the estimate shown.
