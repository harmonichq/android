# ADR 221 — What a carb-rise test counts as flat, a rise, and level

Status: accepted with the pull request for issue #221, 2026-12-22.

## Context

[The design](../design/tuning.md) fixes the carb-rise test's five steps and leaves its numbers to this issue: when glucose is flat, how much is a rise, when it has levelled off, and how much insulin or how recent carbs are too much at Start. [ADR 220](adr-220-round-skeleton.md) runs the round, and refuses to start one while Control-IQ is on, but step 1 is exactly that.

A wrong number costs one of two things. Too loose, and a test counts that measured something else: a wrong correction factor. Too strict, and he waits or eats for nothing. The first is worse, so each number leans strict. They are chosen from how sensors and rapid insulin behave, not fitted to anybody's data, and all are in `CarbRise`.

## Decision

| What | Number | Why |
| --- | --- | --- |
| On board at Start | more than 0.30 U stands in the way | At 40 mg/dL per unit it still lowers glucose by about 12, a fifth of the rise 15 g gives. The drift takes part of that off. Zero would hardly ever be met. |
| Carbs at Start | eaten less than 4 hours ago | A mixed meal can still raise glucose after 3. |
| A current reading | no more than 10 minutes old | The design's gap: one missed reading passes, two do not. |
| Low | under 70 mg/dL, or the sensor's own LOW | Now's own low. |
| Flat | no more than 10 mg/dL between the highest and lowest of any 30 minutes | A sensor wanders several mg/dL by itself. This still allows a drift of 20 an hour, which is taken off. |
| Falling | 8 mg/dL or more lower than 15 minutes ago | Beyond a sensor's wander, and it comes before flat is lost. |
| A rise | two readings in a row 15 mg/dL above the lowest | Beyond flat, so noise is not one, and one odd reading is not one. |
| When a rise began | the last reading within 3 mg/dL of the lowest | |
| The most drift | 10 mg/dL in 30 minutes, as flat allows; steeper is Not level | A steeper line is an end of the stretch moving, not a drift that goes on. |
| The drift | a straight line through the flat stretch before the carbs: its last 30 to 60 minutes, at least 4 readings | Less than 30 minutes gives a slope that is mostly noise. |
| Level | the last 30 minutes flat with the drift taken off, and at least 15 mg/dL up both with it taken off and as the sensor had it; no gap | The rise is the average of those 30 minutes, so that no single reading decides it. With the drift alone taken off, glucose that fell before the carbs and then stayed would count as a rise. |
| A gap | more than 11 minutes between readings | 10 is one missed reading. Readings come seconds early or late. |
| Step 4's length | 90 minutes at the soonest, 2 hours at the latest | The design's. |

**At 2 hours** the test finishes whatever glucose does. Still moving, or up by less than a rise, is Not level. Too few readings, before the carbs or at the end, is No reading.

**The reading** is the rise for one gram, with the carb ratio that was programmed when he ate beside it, and full weight. The correction factor is one times the other. Both are kept, because a carb ratio changed next month must not move a test done today.

**A reading needs the carb ratio.** It is read from the pump's profile as last captured, by the pump's own time of day. Where there is none by the time the round is settled, the test is spoiled, as No carb ratio, and does not wait for one. A report waits only for the pump: its history, and its word on Control-IQ.

**What is not known is not safe.** Whether carbs are needed is known for 11 minutes after the reading it was worked out from, and whether a bolus is running for 11 minutes after the pump said so. Without either, nothing starts and he is not told to eat.

**Done on "Eat 15 g now"** stands when only the pump's answers have gone missing since. He did what the round asked, and the gap decides later whether the test counts. Known trouble (carbs asked for, a bolus, a low or falling or old reading) still ends it.

**A round whose start was lost** with the phone's power has only this test's own file. It goes to step 5, with no report, so that Control-IQ is asked for. Each line of the rounds' file is now on the disk before it counts.

**The card shows the rise as the sensor has it**, and the report the one with the drift taken off, which is the one kept.

**Step 1 is this test's own.** It is kept in `files/harmonic-tuning/test.json`, with what else the round does not know, and written whole or not at all. The round starts when the pump says Control-IQ is off, and takes with it when he tapped Start: a bolus or carbs after that end it, also when they come to light later. An ending at step 1 leaves no round and no report. The pump is asked afresh and has 10 seconds to answer before step 5 stands.

**A round that ran its course** ends as Finished, at the reading or the time it was over. That replaces a later ending while the round is not settled, so Control-IQ turned on just after the end does not spoil it, also when the app was away.

**Done after the round went back to step 2** logs the carbs and ends the test at once, spoiled as Not level at step 2: glucose was not known to be flat, or something else was going on. Going on would keep Control-IQ off for a test that cannot count.

**A bolus Control-IQ gives by itself before it is off** does not end the test. The round has not begun, and he did nothing. What it leaves on board shows as drift, or keeps glucose from being flat.

**With notifications turned off** in a round, the card says so, because nothing else would ask him to turn Control-IQ on. What they would have said comes once they are on again.

**Nobody is told to eat for a test already lost.** Flat allows 10 mg/dL between the highest and lowest, and a single step of 9 is flat by that and still too steep a drift by the fitted line. So before step 2 moves to step 3 the drift, fitted up to the current reading, must also be within the most drift above. It is the same line and the same limit that judge the test later.

**All of the drift is taken off, a fall as well as a rise.** This is the coordinator's call, 2026-12-23, not Connor's. Taking off only half of a fall was tried and rejected. A fall that goes on would then make the rise read low, which gives a low correction factor and so more insulin for the same correction. The known cost of taking all of it off is a rise that reads high when a fall stops by itself, as the last insulin wears off. That errs toward less insulin. The most drift above bounds it: 10 mg/dL in 30 minutes, from the carbs to the middle of the last half hour, is 25 mg/dL when the test ends at 90 minutes and 35 at 2 hours, with no reading missed.

**Nothing starts a test yet.** It lands without its Start, because Now is being redesigned (#238) and has no place for a round. A test with no card would leave only the notification to say that Control-IQ is off. With no round there is no notification and no pause.

## Not chosen

* **The sensor's trend arrow for falling.** It is missing after a gap, and each source rounds it its own way.
* **The peak as the rise.** It is one reading, the highest of many, so noise always makes it larger.

## Limits

* The drift is taken as going on as it was for two hours. A basal rate that changes meanwhile is not seen.
* A rising drift that stops by itself makes the rise read low, by no more than the same 25 to 35 mg/dL. That errs toward more insulin.
* A test's weight does not say how level it was.
* Done tapped by mistake at step 2 has no Undo: the test is over, and its carbs stay in the log.
* Nothing here was tried on a real pump or with a real sensor.
