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
| Flat | no more than 10 mg/dL between the highest and lowest of any 30 minutes | A sensor wanders several mg/dL by itself. This still allows a fall of 20 an hour, which is taken off. |
| Falling | 8 mg/dL or more lower than 15 minutes ago | Beyond a sensor's wander, and it comes before flat is lost. |
| A rise | two readings in a row 15 mg/dL above the lowest | Beyond flat, so noise is not one, and one odd reading is not one. |
| When a rise began | in the 30 minutes before it was seen, the last reading within 3 mg/dL of the lowest | Glucose can creep up through a long wait. By the lowest of all of it the carbs would be dated long before he ate, and the test would be over before they had acted. |
| The most drift | by either line, down 10 mg/dL in 30 minutes, as flat allows, and up 5; steeper is Not level | A steeper line is an end of the stretch moving, not a drift that goes on. Up is half of down, because a rise is left on the reading. |
| The drift | two straight lines, through the last 30 minutes before the carbs (at least 4 readings) and the last 15 (at least 3) | A drift can turn, and one line over 30 minutes then says it is level. The shorter line sees the turn. It is noisier, and takes off more than was there more often. |
| Readings missed | no more than one in the 30 minutes before the carbs; two or more is No reading | They can hide a fall, and the rise then read up to 35 low. |
| Level | the last 30 minutes flat, with a fall before the carbs taken off, and at least 15 mg/dL up both with the drift taken off, falling or rising, and as the sensor had it; no gap | The rise is the average of those 30 minutes, so that no single reading decides it. Asking for both keeps a drift from counting as a rise by itself: a fall that stopped, or a rise that went on. |
| A gap | more than 11 minutes between readings | 10 is one missed reading. Readings come seconds early or late. |
| Step 4's length | 90 minutes at the soonest, 2 hours at the latest | The design's. |

**At 2 hours** the test finishes whatever glucose does. Still moving, or up by less than a rise, is Not level. Too few readings, before the carbs or at the end, is No reading.

**The reading** is the rise for one gram, with the carb ratio that was programmed when he ate beside it, and full weight. The correction factor is one times the other. Both are kept, because a carb ratio changed next month must not move a test done today.

**A reading needs the carb ratio.** It is read from the pump's profile as last captured, by the pump's own time of day. Where there is none by the time the round is settled, the test is spoiled, as No carb ratio, and does not wait for one. A report waits only for the pump: its history, and its word on Control-IQ.

**What is not known is not safe.** Whether carbs are needed is known for 11 minutes after the reading it was worked out from, and whether a bolus is running for 11 minutes after the pump said so. Without either, nothing starts and he is not told to eat.

**Done on "Eat 15 g now"** stands when only the pump's answers have gone missing since. He did what the round asked, and the gap decides later whether the test counts. Known trouble (carbs asked for, a bolus, a low or falling or old reading) still ends it.

**A round whose start was lost** with the phone's power has only this test's own file. It goes to step 5, with no report, so that Control-IQ is asked for. Each line of the rounds' file is now on the disk before it counts.

**The card shows the rise as the sensor has it**, and the report the one with a fall before the carbs taken off, which is the one kept.

**Step 1 is this test's own.** It is kept in `files/harmonic-tuning/test.json`, with what else the round does not know, and written whole or not at all. The round starts when the pump says Control-IQ is off, and takes with it when he tapped Start: a bolus or carbs after that end it, also when they come to light later. An ending at step 1 leaves no round and no report. The pump is asked afresh and has 10 seconds to answer before step 5 stands.

**A round that ran its course** ends as Finished, at the reading or the time it was over. That replaces a later ending while the round is not settled, so Control-IQ turned on just after the end does not spoil it, also when the app was away.

**Done after the round went back to step 2** logs the carbs and ends the test at once, spoiled as Not level at step 2: glucose was not known to be flat, or something else was going on. Going on would keep Control-IQ off for a test that cannot count.

**A bolus Control-IQ gives by itself before it is off** does not end the test. The round has not begun, and he did nothing. What it leaves on board shows as drift, or keeps glucose from being flat.

**With notifications turned off** in a round, the card says so, because nothing else would ask him to turn Control-IQ on. What they would have said comes once they are on again.

**Nobody is told to eat for a test already lost.** Flat allows 10 mg/dL between the highest and lowest, and a single step of 9 is flat by that and still too steep a drift by the fitted line. So before step 2 moves to step 3 the drift, fitted up to the current reading, must also be within the most drift above. The same lines and the same limit judge the test later.

**A fall before the carbs is taken off in full, and a rise is not taken off at all.** This is the coordinator's ruling, 2026-12-23, not Connor's. Nobody can tell whether a drift went on after the carbs or stopped. A rise that reads low gives a low correction factor, and so more insulin for the same correction. So wherever the readings leave a choice, the test takes what makes the rise read higher: the steeper fall of the two lines, and the lower glucose at the carbs.

When he eats and taps Done as soon as he is told to:

| Before the carbs | It goes on | It stops | Reads high by at most, ending at 90 minutes | At 2 hours |
| --- | --- | --- | --- | --- |
| Falling, taken off | reads true | reads high | 25 mg/dL | 35 mg/dL |
| Rising, left on | reads high | reads true | 12.5 mg/dL | 17.5 mg/dL |

The bounds are the most drift above, from the carbs to the middle of the last half hour: 75 minutes when the test ends at 90, and 105 at 2 hours, with no reading missed. "True" is but for the sensor's rounding. A drift that turned before the carbs can add up to 3 mg/dL. The costs are accepted. He waits longer at step 2, while glucose creeps up and while the last 15 minutes alone look steep. Noise in those 15 minutes can be taken for a fall, and the rise then reads high, within the bound for a fall. And these errors lean toward a higher correction factor, which is a weaker correction.

**When he waits, or taps Done late,** the readings up to the logged time can hide a fall: the carbs have lifted some of them, or glucose crept up first. So for a fall alone the lines that end at each reading he waited through count too, each carried on to the carbs. They go back to "Eat 15 g now", but no more than 30 minutes before the carbs. For carbs logged after glucose rose they go on until the rise was seen. When the lines that end at the lowest reading of that wait are steeper than a test allows, it is Not level.

A rising line is never carried on. The rise may have stopped, and what was carried on would then be taken off the carbs' own.

The price is a rise that reads higher when he waits, by up to 5 mg/dL for each 10 minutes from "Eat 15 g now" to the logged time, also when he then taps Done at once: 3.3 for a fall that had stopped, and the rest for glucose that crept up instead. It grows for 30 minutes only. So the most a rise can read too high, for a wait of 30 minutes or any longer one, is 53 mg/dL at 2 hours: 35 for a fall that stopped, 3 for a drift that turned and 15 for the wait. The sensor's rounding can add 1. The worst a sweep found was 50 for a wait of up to 30 minutes, and 51 for longer ones.

The 30 minutes are the coordinator's ruling, 2026-12-23. Before, the lines that end at "Eat 15 g now" counted however long he waited, and after three hours a sweep found a true 50 read as 155. A test eaten more than 30 minutes after "Eat 15 g now" could instead not count at all. That was not needed.

**Two or more readings missed in the half hour before the carbs are No reading.** This is the coordinator's ruling, 2026-12-23. Now he is not told to eat with two missed, either: the test would be lost. Carbs logged after glucose rose can have been eaten well before the time they are given, when a fall hid them at first. So for them no half hour that ends in the last 30 minutes of the wait may have two missed. That covers carbs eaten up to half an hour before that time. It can be longer (see Limits).

**Carbs logged after glucose rose do not count when that rise was no faster than a drift:** when glucose was flat, by the number above, in the 30 minutes before it was seen. That can be glucose creeping up with nothing eaten, or carbs nearly hidden by a fall, and the time he ate is not known. It is Not level.

This rule, when a rise began, and the lines that end at each reading were added while building, after a search for what still read low. The coordinator accepted them, 2026-12-23.

These were tried and rejected, because each could make a rise read low: taking off only half of a fall; taking off a rise, or carrying one on; one line over up to an hour, which misses a fall that began or turned within it; for carbs logged late, only the readings up to "Eat 15 g now", which misses a fall that begins while he waits; and only the lines that end at the lowest readings, which miss a fall after glucose crept up.

**Nothing starts a test yet.** It lands without its Start, because Now is being redesigned (#238) and has no place for a round. A test with no card would leave only the notification to say that Control-IQ is off. With no round there is no notification and no pause.

## Not chosen

* **The sensor's trend arrow for falling.** It is missing after a gap, and each source rounds it its own way.
* **The peak as the rise.** It is one reading, the highest of many, so noise always makes it larger.

## Limits

* **A fall that begins as he eats, or within the 10 minutes before, still makes the rise read low.** Too few readings show it. One as steep as a test allows, 10 mg/dL in 30 minutes, that goes on to the end makes it read low by up to 25 mg/dL when the test ends at 90 minutes and 35 at 2 hours, and by 1 more if glucose was rising before it. Carbs logged late move the end later, for 3.3 more with each 10 minutes. The worst a sweep found was 32. A steeper fall that begins then has no bound.
* **Carbs that a fall hides for more than about 35 minutes,** or Done tapped that long after eating before a rise shows, can read low: 22 in a worked example. In it glucose falls by 10 mg/dL in 30 minutes throughout, and he eats as soon as he is told to. The carbs only cancel the fall for 45 minutes, and add the rest in the next 30. With Done after "Ate the 15 g", a true 50 reads about 28.
* **Done tapped before he eats** has the same limit, counted from the tap: a fall that begins after it is not seen at all. The worst the sweep found, with Done up to 15 minutes early, was 29.
* **A reading missed in the half hour before he eats** can hide a fall that began before. The worst the sweep found was 24 for one that began 15 minutes before, 15 for 20 to 30 minutes and 12 for longer, each with the reading due as he ate missed and Done after "Ate the 15 g". It is rare: 39 of 335,000 of the sweep's tests with one missed read more than 12.5 low. For a fall that began as he ate, or in the 10 minutes before, the worst was 32, against 29 with none missed. More missed do not make it worse, for such a test does not count.
* **"Ate the 15 g" can show before he has eaten,** when glucose rises by itself by more than 10 mg/dL in 30 minutes. If he then eats, and taps Done, the test can measure that rise instead of the carbs'. The worst the sweep found was 27 low.
* A drift that turned 15 minutes or more before he ate, with Done tapped then or later and no reading missed, did not read low in the sweep, but for rounding.
* A basal rate that changes meanwhile is not seen.
* The sensor gives whole numbers. Carried on along a fall, that rounding can make the rise read low. For a steady fall the arithmetic allows 4.4 mg/dL at 90 minutes and 5.7 at 2 hours. For one that turned, which only the 15-minute line follows, it allows 7.1 and 9.5, and 8.7 and 11.7 with a reading missed. The worst the sweep found was 8.3.
* A test's weight does not say how level it was.
* Done tapped by mistake at step 2 has no Undo: the test is over, and its carbs stay in the log.
* Nothing here was tried on a real pump or with a real sensor.
