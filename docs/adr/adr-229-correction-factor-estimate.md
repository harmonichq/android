# ADR 229 — How readings become a correction factor, its range and a suggestion

Status: accepted, 2026-12-22. Issue #229, part of #226. It carries out [ADR 228](adr-228-measured-correction-factor.md), which says when a correction factor may be shown at all.

## Context

Tuning rounds leave readings. Tuning has to show one measured correction factor, a range no narrower than its readings support, and a ± that fills a bar at ±10 % ([tuning.md](../design/tuning.md)). There will be few readings: one, three, perhaps twelve. The method has to be honest with one, and simple enough to work out by hand.

## Decision

1. **Which readings count.** Those kept for the correction factor and not marked as not counted. A rise per gram is multiplied by the carb ratio that was programmed when it was taken, which is kept with the reading. A reading kept without one uses the carb ratio the profile has now at that time of day, by the pump's own clock. It is left out while the profile or the pump's clock is not known. A reading that is already in mg/dL per unit is used as it is.
2. **No round, no value.** At least one reading has to come from a carb-rise test or an overnight correction round. Rescue carbs and follow-up corrections give nothing by themselves.
3. **Weights.** A round's reading counts as one test, or less if it was kept with less. A weak one counts as a quarter of a test at most. All weak ones together count for no more than the rounds do.
4. **The value** is the weighted median: half the weight is on each side of it.
5. **The range** is the value ± 2 × *off by* ÷ √(total weight). *Off by* is how far one test is expected to be from the truth. It is the larger of:
   * 17 % of the value; and
   * what the readings show: 1.25 × the sum of (√weight × distance from the value) ÷ (readings − 1).

   The rounds' own spread, over the rounds' own weight, is worked out the same way, and the range is never narrower than that.
6. **Rounding.** The range is rounded outward to whole mg/dL, and judged as it is shown. The ± is taken before that rounding.
7. **A suggestion** is made for each profile segment whose programmed value is outside the range. It is one step of 10 % of the programmed value, rounded down to the pump's whole numbers and at least 1, toward the measured value. It stops at the last whole number before passing it.

| Tests that agree | ± |
| --- | --- |
| 1 | 34 % |
| 3 | 20 % |
| 5 | 15 % |
| 12 | 10 % |

## Why

* **The median,** because one spoiled test that was counted should not move the value. It still widens the range, because the spread uses every distance.
* **At least 17 %,** because two or three tests can agree by luck. Without it, two equal readings would claim to be exact. 17 % is what makes about twelve agreeing tests fill the bar, as #226 plans. It is an assumption, not a measurement.
* **A quarter for a weak reading,** because Control-IQ was on, or insulin was on board, so it is taken to be off by twice as much as a test. That is an assumption too. The limit on all of them together is there because weak readings can become many and can be wrong in the same direction: Control-IQ works against each rise.
* **The rounds' own spread as a limit,** because twelve weak readings that agree would otherwise hide three tests that do not. Weak readings may narrow the range of tests that agree, and never that of tests that disagree.
* **Twice the expected error,** for about 95 in 100. In a simulation of 20,000 sets of tests that vary by 17 %, the range held the true value 93 to 98 times in 100, for 1, 2, 3, 5 and 12 tests. When tests vary by 25 %, it held it about 90 times in 100, and 83 with a single test.

## What it does not account for

* **A wrong carb ratio.** A rise per gram only gives a correction factor through the programmed carb ratio. If that is off by 20 %, so is the value, and nothing in the range shows it.
* **A reading kept without its carb ratio.** Today's is used, so changing it moves the value.
* **Travel.** For such a reading, the time of day is worked out in the phone's zone as it is now, and with the pump's lead over the phone as it is now. After a trip, or after the pump alone was set to another time, it can take another segment's carb ratio. A clock change for summer time is handled.
* **Errors every test shares:** a sensor that reads high, or carbs that are always more than their label. More tests do not reduce these, but the range narrows as if they did.
* **Time of day, illness, exercise and change over months.** There is one value for the whole day, and an old reading counts as much as a new one.
* **How much one test is really off by.** #227 can check the 17 % and the weights against real rounds. Until then the bar is a plan, not a measured precision.

## Consequences

* A single test can lead to a suggestion, when the programmed value is more than about a third of the measured one away from it. The step is still 10 %, and nothing changes unless the wearer programs it.
* Overnight basal and carb ratio use the engine's estimate from everyday history until their own rounds are built (#223, #224). They may take this method or not.

## Amendment 2026-12-23 (issue #222): rescue carbs give no readings, and a source can be left out

[ADR 222](adr-222-after-test-corrections.md) drops rescue carbs, so the correction after a carb-rise test is the only weak reading. A source of weak readings that disagrees with the tests is left out of the value and the range.

## Amendment 2026-12-22 (issue #225): overnight corrections never ask for more insulin by themselves

A step toward a stronger factor, a lower number, is suggested only if the estimate with the overnight corrections left out also has the pump's value above its range, and the step goes no lower than that estimate's own. Its cost: a factor that is too weak is never corrected from nights alone, but needs carb-rise tests. Overnight basal and carb ratio go by the estimate with them left out alone. The reasons, and what goes by the estimate with them left out, are in [ADR 225](adr-225-overnight-correction.md). (coordinator)
