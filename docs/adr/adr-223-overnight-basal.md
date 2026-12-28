# ADR 223 — What an overnight basal round counts, and when it is offered

Status: accepted with the pull request for issue #223, 2026-12-23.

## Context

[The design](../design/tuning-rounds.md) fixes the overnight basal round's three steps, its bedtime offer and what sounds at night. It leaves some terms to this issue: what is not steady, how many gaps are too many, a temporary basal rate, several Sleep schedules, and how much a Test night counts for against everyday nights. [ADR 220](adr-220-round-skeleton.md) runs the round, and [ADR 221](adr-221-carb-rise-test.md)'s conditions at Start hold here too.

A wrong number costs a wrong overnight basal or a night for nothing. The first is worse. So each is the cautious one: it counts fewer nights, sounds less at night, and never leaves Control-IQ possibly off unseen.

## Decision

| What | Number | Why |
| --- | --- | --- |
| The night | midnight to 6 AM by the pump's clock, fixed at Start | The setting's hours. |
| Counts with | 3 hours | The design's. |
| The drift | the straight line through every reading of those hours | One reading at either end decides nothing. |
| Not steady | the mean of any half hour more than 15 mg/dL off that line | A sensor's own wander averages out in half an hour. A hump or a dip does not. |
| No reading | more than 30 minutes without one, at either end too, or a LOW or HIGH | A hole can hide a hump, and those two have no number. |
| Would have held | the programmed rate, averaged over the hours, plus the drift per hour ÷ the correction factor; never under 0 | The design's. The correction factor is the measured one, with the overnight corrections left out, or, with none, the pump's at that hour. ([ADR 225](adr-225-overnight-correction.md)) Its cost: those nights never improve this. |
| A small drift | up to 2.5 mg/dL an hour, either way | 15 mg/dL over the night, which is the steadiness it was read with. |

**What spoils a night besides:** a temporary basal rate at any time from Start on, since what the pump gave is then not what is programmed; stopped basal, as below; no correction factor; and, as for any round, a time in which nobody knows whether Control-IQ was off, or history the pump no longer has. The rounds' file has each by name under `spoiledBy`; the first rounds had these under `nightSpoiledBy`, which is still read.

**Stopped basal** spoils the night when he suspended the pump at any time from Start on; when it was at zero at any time once the pump has said that Control-IQ is off; and when it was at zero for more than 15 minutes in all, whoever caused it, in the 2 hours before that. Basal missed just before the night still raises glucose in it, which reads as a basal that is too low: a mistake toward more insulin. A shorter cut by Control-IQ before he turns it off is excused, since it cuts basal often. With no record of those 2 hours the night is spoiled as No history. The cost is that some good nights are lost.

**Bedtime** is an hour either side of the Sleep schedule that starts tonight, between 6 PM and 3 AM; of several, the last to start, so that he is not asked too early. With none tonight it is 10 PM to midnight. It never runs past 3 AM. While the pump never said what its Sleep schedules are, or its clock was never read, there is no offer.

Changed 2026-12-28 (#377): bedtime is an hour either side of Mute's Start, the time Harmonic stops notifying him, when that is between 6 PM and 3 AM. With Mute off, or a Start at another time, it is 10 PM to midnight. The pump's Sleep schedules are not asked for. Start is on the phone's clock and is moved onto the pump's by the nearest quarter hour, as time zones differ by those and a clock drifts by less (7.5 minutes off or more would count as another quarter hour), whose midnight and 6 AM the night still goes by. While the pump's clock was never read there is still no offer.

**The offer is over for the night** after Dismiss, X, a swipe, a Start, or a suggested bolus delivered since bedtime began. Start looks at that again at the tap, and at whether the switch is still on, with every other condition.

**When a night goes before it has begun to measure,** the pump is asked afresh and has 10 seconds. On, and nothing is asked of him, but it is watched: the watch ends only at an answer given 30 minutes or more after. Anything else, and Turn Control-IQ on stands. It sounds at once for what he did, or if the app was on screen in the 15 minutes before; otherwise from his first bolus or carbs on. Control-IQ first found off after 3 AM is a lapse too, not a round.

**A night whose record was lost** with the phone's power has only `files/harmonic-tuning/night.json`. It asks for Control-IQ silently, as a lapse does. A `night.json` that is lost or cannot be read is made again from the round in the record, for as long as that round runs, waits for its answer, or waits for the pump to say Control-IQ is on.

**Test nights and everyday nights are one estimate.** A Test night is off by 17 %, so its range alone is ± 34 %, as ADR 229 has it for a carb-rise test. History's figure counts for (34 ÷ its own ±)² Test nights, less the share of its nights that were Test nights. The value is their weighted mean. The range is the mean ± 2 × *off by* ÷ √(total weight), *off by* being the larger of 17 % and ADR 229's own measure of how far apart they lie. A night measures the hours as a whole, so with several programmed rates each is taken to be as far off, in units an hour, as their mean is. With no Test night nothing changes.

**The overnight basal is known to hold** (for #225's gate) when the two latest counted Test nights each had a small drift, and both were measured at the rates programmed now for those hours. The pump's record of a change comes up to 5 minutes after it, or 10 with one missing, so a change is the profile's when they are within 10 minutes. It covers only the hours those two nights measured: two that began or ended at 3 AM say nothing of the other three. So a night from before a change of the basal does not count toward the two.

## Limits

* On board is checked at Start and not again when Control-IQ goes off.
* A lapse that comes to light late, when he opens the app, sounds at once.
* The night's hours are fixed at Start. A phone clock set by hand during it moves them.
* A low alert turned off during the night ends nothing, as the design has it.
* Tuning's suggestions for overnight basal are still the engine's, from everyday history alone. Test nights move the range and the estimate shown.
