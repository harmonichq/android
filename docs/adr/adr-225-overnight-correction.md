# ADR 225 — What an overnight correction counts, and when one is offered

Status: accepted with the pull request for issue #225, 2026-12-22. Connor approved the round as built on 2026-12-23, relayed by the main coordinator.

## Context

[The design](../design/tuning-rounds.md) fixes the overnight correction's four steps, its offer, its endings and its report. It leaves to this issue: what a small drift is, a temporary basal rate, what is not level, and a bolus canceled part way. [ADR 220](adr-220-round-skeleton.md) runs the round, [ADR 223](adr-223-overnight-basal.md) has the offer, the going rule and the basal rules, and [ADR 229](adr-229-correction-factor-estimate.md) makes the correction factor's range of all its readings.

**Which way is unsafe.** The correction factor is how many mg/dL one unit brings glucose down. The pump divides by it. One that is too low, 30 where 45 is true, asks for half as much insulin again. So a night that reads **too low** is the unsafe one, and glucose that came down less than its insulin should have made it reads too low. Each choice below drops such a night or takes the higher figure.

## Decision

**This night** = the drop ÷ the units at work.

| What | Number | Why |
| --- | --- | --- |
| Offered at | 181 to 400 mg/dL, not falling | The design's; over 400 the sensor gives no number. |
| Falling | 8 mg/dL down over 15 minutes, ADR 221's | One rule for every round. |
| Hours | 5 after the bolus | The design's. By the curve the suggestions use, a bolus has done all it will in 3 h 45. |
| Drop from | the higher of the line through the half hour up to the bolus, at the bolus, and any later half hour's mean | The higher one reads higher. |
| Drop to | the lowest half hour's mean | The same. What rises after it is not the insulin's. |
| Not steady | ADR 221's rule for what may be eaten on, at the bolus | A rise hides some of the drop. |
| Not level | a half hour's mean over 15 mg/dL above one before it or the bolus; or the last hour falling faster than 10 mg/dL an hour | Something else is at work, or the insulin is not done. |
| No reading | over 30 minutes without one after the bolus, a LOW or HIGH, or either half hour not whole by ADR 224 | The lowest can be in the hole. |
| Small drop | under 40 mg/dL, or under three quarters of what the highest correction factor known at that hour expects | See below. |

**The units** are the bolus as the pump delivered it; what Control-IQ gave by itself between Start and going off; and the basal it gave above what is programmed in that time, less what it gave below. Of what came before the bolus, only the part still to act counts. Basal below what is programmed in the 2 hours before Start is taken off as well. Basal above it then is not added, and neither is the insulin on board at Start: both read high.

**Small drop is the rule against what cannot be seen.** Food he does not say, or a basal need that changed that night, looks like insulin that did little. It looks one way only: a night that reads far higher still counts.

* **Three quarters,** because one test alone is ± 34 %. A night that counts then always has the factor known in its own range, so against that factor one night never reads as if a stronger one were right. The other rules let far lower nights by: food at the bolus alone can hide most of the drop and still end level.
* **The highest factor known:** the measured one, with the nights and without, and the pump's at that hour. Held against the measured one alone, low nights would bring it down, and it would then let lower ones by.

It costs two things:

* A true factor 25 to 33 % under the known one, which two thirds would have found, is found only by carb-rise tests, by day.
* If the pump's own factor is too high, nights that read under three quarters of it never count.

**The basal has to be known to hold.** The gate is the two latest counted Test nights at the rates there are now, each with a drift of 2.5 mg/dL an hour or less either way, and every overnight rate inside the range. Those nights say nothing of hours they did not measure:

* **Between midnight and 6 AM** the gate is shut if either night did not measure all six hours. One he started after midnight does not open it.
* **Before midnight** no Test night measures anything. The gate is open for the 2 hours before midnight at most, and only while the rate programmed there is the one that follows midnight. With another rate it is shut. So there is no offer before 10 PM.
* **While the engine has not answered**, or the pump's settings have not been read, it is shut.

In the morning the pump's own record of what was programmed is held against the same two nights. A rate he changed since is "Basal changed", and the night does not count.

**The round's own bolus** is the first he gives after Start. It counts as given once the pump says it is over, or 5 minutes after it began, so that he is not asked for another. With carbs, given over time, or canceled part way, it ends the round. One begun after step 1's time was up is late, and ends it too. Control-IQ's own boluses are never it, never a second one, and never a reason to sound.

**Through steps 1 and 2** everything in the design's list is looked at with each reading. What is not known, after a restart, is waited for 6 minutes; then the round goes. The record never starts while the low alert, carbs needed or the pump's boluses are not known. Step 1 ends 30 minutes after Start or at 1 AM, and step 2 30 minutes after the bolus. In practice step 2 is often shorter: a correction brings glucose down 8 mg/dL in 15 minutes well before then, that is falling, and the round goes.

**Sound.** Before a bolus the lapse rules of ADR 223 hold: silent unless he was at the app. With a bolus in, one with no answer from the pump, one that comes to light later, or while the pump's history cannot be read, it sounds at once and every 15 minutes. A round whose record was lost sounds too, for there had been a bolus. At 6 AM it is silent until his first bolus or carbs.

**When history cannot be read,** each time limit and 6 AM still end the round, and Control-IQ is asked for. The night is worked out once it can be read. The same holds for the glucose readings, and the round stays on Now after a restart. In steps 1 and 2 it goes by the last readings it saw until they are old, and the record does not start.

**Step 1 must not go on asking for a bolus he may have given.** A bolus the pump was seen giving is the round's own, history or not. With none seen, and history, carbs or pre-boluses unreadable for 6 minutes, the round goes and sounds. It costs a night whenever the phone's history fails for that long.

**What spoils a night besides:** a temporary basal rate or stopped basal, as ADR 223 has them; a pre-bolus; carbs from the 4 hours before Start that come to light later; no correction factor; a time in which nobody knows whether Control-IQ was off; or history the pump no longer has.

**A counted night is one test**, weight 1, in the same estimate as the carb-rise tests: one test alone is ± 34 %. It measures over more insulin and more glucose than a carb-rise test does, but rests on seven hours in which nobody watches. Neither is known to be the better one, so neither counts for more.

**Nights feed only the correction factor's own estimate and its band.** (coordinator, 2026-12-22, after the round was merged.) Everything else that needs a correction factor goes by the estimate with the nights left out or, with no carb-rise test, by the pump's. What makes one night read wrong can make every night read wrong the same way, and one measured where the pump has 30 says nothing sure of hours where it has 45.

* **A stronger correction factor** is suggested for a segment only if the estimate with the nights left out also has the pump's value above its range, and its step goes no lower than that estimate's. Nights alone can still suggest a weaker one. Where nights ask for a stronger factor than is suggested, the setting's page says "Stronger factor", with its hours where they are not the whole day, and "Only with overnight corrections".
* **A Test night's "would have held"** ([ADR 223](adr-223-overnight-basal.md)), and so Overnight basal's band. That band is part of this round's own gate, so a night no longer has a hand in whether the next one is offered.
* **A carb ratio test's value, and whether it counts** ([ADR 224](adr-224-carb-ratio-round.md)). Made up: carb-rise tests give 42, and three nights of 46 make it 46. A test of 2 U with glucose down 22 mg/dL is worth over a quarter of its bolus by 42 and is left out. By 46 it would count, and could let through a stronger carb ratio that waits for a test.
* **How far a carb ratio is held back** (since 2026-12-23, only how wide its Possible is, by [ADR 283](adr-283-tuning-by-time.md)) by the correction factor's ±, whichever way it goes. Nights never narrow that ±. Where they lie so far apart that the whole estimate's ± is the wider one, that one is used.

Small drop is no such reader: it decides which nights enter the estimate. It takes the highest of the estimate with the nights, the one without, and the pump's, so that nights can only make it stricter.

It costs two things. A pump's factor that is too weak is never corrected from nights alone: he needs carb-rise tests for that. And nights never improve overnight basal's readings or carb ratio's, however many there are.

"With the nights left out" is the carb-rise tests and the weak readings, which are after-test corrections alone since [ADR 222](adr-222-after-test-corrections.md), as ADR 229 weighs them.

**What is kept** is the factor itself with its units, drop, basal rates and hours. It needs no carb ratio and no other setting to be read again, so a basal rate, carb ratio or correction factor changed later does not move it.

## Which way a wrong reading errs

| What goes wrong | Reads | What is done |
| --- | --- | --- |
| Basal lower than needed, or need rising | too low | The gate; Not level; Small drop. See Limits. |
| Need rising at dawn | too low | The lowest half hour comes before it. A steep one is Not level. |
| A meal still digesting | too low | Not within 4 hours of logged carbs; Not steady; Small drop. |
| Carbs eaten in the night | too low | They end it once logged; the report asks; Small drop. |
| Still falling at the end | too low | Not level over 10 mg/dL an hour. |
| Insulin missing from before Start | too low | Taken off the units; over 15 minutes stopped is not counted. |
| Readings missed | too low | No reading, over 30 minutes. |
| A second bolus | either | Ends it. After 5 hours it counts up to that bolus. |
| The sensor drifting up through the night | too low | Not seen. See Limits. |
| Glucose falling at the bolus | too high | Not steady past what is flat. |
| Insulin on board at Start, up to 0.30 U | too high | Left on. |
| Control-IQ's insulin after Start | too high if left out | Counted. |
| Basal higher than needed | too high | The gate. |

## Limits

Each of these can still read too low. The examples are made up: a true factor of 45, which is also the one known, so 2.5 U brings glucose down 112 mg/dL.

* **A basal that lets glucose rise 2.5 mg/dL an hour,** which the gate lets by: 9 % too low after 2.5 U, 14 % after 1.5 U.
* **The hours before midnight.** If he needs 0.2 U/h more than is programmed from 10:30 PM to midnight, 13 % after 2.5 U and 21 % after 1.5 U. No round measures those hours.
* **A sensor that drifts up 20 mg/dL through the night,** likeliest in its first day: 10 % and 16 %. The app does not know at Start how old the sensor is.
* **The worst a counted night can read is 25 % below the highest factor known then,** from one cause or several. In the test's sweep of made-up nights, of 5 and 7 hours, with insulin as fast as the curve and 1.4 times slower, and glucose that rises all along, from the bolus, from food or toward dawn, the lowest that counted read 75 % of the true factor. Without the three quarters some would have read 28 % of it. So Small drop alone holds this, not the other rules.
* **The same cause on several nights.** Two or more that agree have a narrower range. Two that each read 25 % too low, or three that each read 20 % too low, leave the true factor out of it. Only a cause that comes back does this: a habit of unlogged food, or the evening hours above. No stronger factor is suggested from them, but the band and its value are then wrong.
* **Glucose drifting up at the bolus,** by less than 5 mg/dL in half an hour, passes as steady. If it goes on, a 5-hour night is dropped once it reads 25 % too low, and counts before that.
* **Carbs he neither logs nor owns to.** Eaten at the bolus, enough to raise glucose 40 mg/dL read 35 % too low after 2.5 U and are dropped, but 22 % too low after 4 U, and count.
* **Small drop leans one way.** Nights that read low by chance are dropped and those that read high are kept, so many nights together read a little high. That asks for less insulin.
* **Small drop is only as good as the factors known then.** If the measured one and the pump's are both too low, lower nights get by.
* **A later Test night that finds the basal wrong** does not take back an overnight correction it had let by.
* **The low alert turned off, or the pump's sensor lost, once he sleeps** is not noticed, by the design.

## Its place on Now

**One offer.** While the overnight basal round's offer stands this one does not, on Now or as a notification. This round rests on what that one measures. The two cannot meet today: that one is offered from 70 to 180 mg/dL, this one over 180.

**One round.** Each kind asks the other three before Start and before it offers. One counts from Start, before it has a record, until the pump has said Control-IQ is on and its report is answered.
