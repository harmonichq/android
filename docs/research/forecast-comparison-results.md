# Forecast comparison: results of 2026-12-21

Run 2026-12-21. One person, one pump. Figures are aggregates in mg/dL. Nothing here is for treatment decisions.

## Read this first: what has changed since

This page is the record of one day's measurements, kept as measured. Decisions made from it are in `docs/adr/adr-175-pump-forecast-model.md` and `docs/adr/adr-177-forecast-suggestions.md`, which win where they differ. Since the run:

* **oref0 no longer runs in the app** (issue #190, 2026-12-22). Suggested boluses, Carbs needed and carbs on board are Harmonic's own. Every "oref0 as it runs today" below describes the app before that. The recommendation under "Carbs on board from the pump's insulin curve" to leave oref0's carbs on board in place was not followed.
* **The line to two hours fades its trend past 30 minutes** (issue #207, 2026-12-22). Every figure here for the "extended model" or "the line" past 30 minutes is for the line before the fade. With it, the average miss at two hours on 51 days went from 51 to 39 mg/dL, and one unit just given lowers the line by 5.5 mg/dL at two hours, where this page says 8.2.
* **The suggestion rule that shipped** is the last one compared here, with the low check on Harmonic's line: lowest point from 5 to 120 minutes, less bolus insulin still acting.
* **The scripts are in the repository**, under `control-iq-forecast-model/fitting/` and `control-iq-forecast-model/comparison/`. The data copies are not, and oref0's replay cannot be made again from `main`.
* `docs/research/control-iq-observed-behavior.md`, named below, is Connor's own research note and is not in the repository.

## What was compared

* **The pump's forecasts**: the 15-minute and 30-minute values Control-IQ logged, read from the phone's history table. 1,771 cycles over 6.2 days (December 15 to 21), 1,646 of them scored at 30 minutes.
* **oref0's lines**: oref0 v0.7.1 replayed just after each reading, open loop, over 31 days (8,569 answers) from a snapshot of the home-lab store.
* **Two baselines**: "hold" (glucose stays where it is) and "straight line" (the last 15 minutes' slope carried on).
* **Truth**: the displayed sensor reading nearest the target time, within 2.5 minutes.

## Result

Over all cycles neither forecast beat "hold", and the pump's was closer than oref0's. That comparison is unfair to both forecasts, because the outcome includes what the pump and Connor did next. "Where nobody acted" below is the fair cut: there the pump's forecast matches or edges hold, and oref0 still runs low.

### The same 1,519 cycles, 30 minutes ahead

| | Average miss | Typical miss | Worst tenth above | Runs |
|---|---|---|---|---|
| Hold | 16.7 | 12.0 | 39 | level |
| Pump's 30-minute forecast | 18.4 | 11.4 | 46 | 5.6 low |
| oref0, insulin only | 20.8 | 13.0 | 52 | 12.9 low |
| Straight line | 20.8 | 13.0 | 53 | level |

* At 15 minutes the three are close: hold 9.8, pump 10.5, oref0 insulin only 11.0.
* oref0's other lines are further off at 30 minutes: on trend 26.7, with carbs 29.7, zero basal 32.3.

### oref0 over 31 days, average miss

| Minutes ahead | Hold | oref0 insulin only | oref0 on trend | oref0 with carbs | Straight line |
|---|---|---|---|---|---|
| 15 | 11.3 | 12.6 | 13.8 | 15.8 | 12.2 |
| 30 | 19.1 | 23.1 | 26.8 | 29.7 | 23.9 |
| 60 | 30.4 | 42.9 | 48.8 | 51.5 | 50.2 |
| 120 | 41.7 | 50.9 | 55.9 | 71.3 | 98.8 |

* oref0's insulin-only line runs low at every horizon: 5.5 at 15 minutes, 12.9 at 30, 31.0 at 60, 35.1 at 120.
* oref0's eventual BG misses the later reading by 50 to 63 on average, whichever time it is compared with (30 minutes to 4 hours). Hold misses by 19 to 42 over the same span.

### By what the pump was doing, 30 minutes ahead, average miss

| Pump state | Cycles | Hold | Pump | oref0 insulin only | Pump runs |
|---|---|---|---|---|---|
| Holding profile | 847 | 18.7 | 18.1 | 23.5 | 2.9 low |
| Raising | 216 | 13.8 | 14.8 | 16.3 | 7.0 high |
| Lowering | 352 | 16.2 | 18.2 | 21.3 | 13.6 low |
| Stopped | 45 | 14.7 | 24.0 | 26.9 | 23.7 low |
| Not in control | 156 | 13.5 | 23.8 | 15.4 | 15.2 low |

* The pump's forecast is at its best while the pump is doing nothing. It edges hold there.
* Both forecasts run low when the pump is lowering or stopped, and the pump's runs high when it is raising.
* In the 30 minutes after a rejected reading everything is poor: hold 31.9, pump 35.0, oref0 47.1 (84 cycles).

## Where nobody acted

Connor's objection, 2026-12-21: a forecast says where glucose goes if nothing more is done, and then the pump adjusts basal or he boluses. Scoring it against what happened after those actions is unfair, and "hold" wins partly because the actions held glucose there.

The fair cut keeps only cycles where the pump stayed at the profile rate from the decision to the target time, with no bolus and no carb entry in between.

| Minutes ahead | Cycles | Hold | Pump | oref0 insulin only | oref0 runs |
|---|---|---|---|---|---|
| 15 | 528 | 10.3 | 9.5 | 11.7 | 5.7 low |
| 30 | 321 | 16.3 | 16.2 | 22.5 | 16.5 low |
| 60 | 111 | 25.6 | none | 52.9 | 51.1 low |

* The pump's forecast now edges hold at 15 minutes and ties it at 30. Its low bias shrinks to 1.9 and 3.9.
* oref0's insulin-only line gets worse, not better. With nobody acting for an hour it expected glucose 51 lower than it went.
* That hour is the cleanest evidence here on oref0: the pump saw no reason to cut basal, nobody ate, and the fall oref0 forecast did not happen.
* The cut has its own slant. The pump stays at profile because glucose is behaving, so these stretches are calmer than average and favour hold.
* Earlier actions still count. Insulin from a bolus an hour before the forecast is inside both forecasts, as it should be.

## Predicted moves against actual moves

Connor's read, 2026-12-21: oref0 over-predicts lows and highs, as if the body did not buffer.

Each forecast's predicted change from the current reading, against the change that happened. All cycles.

| Forecast | Actual move per 1 predicted | When it predicted a fall of 15 or more | When it predicted a rise of 15 or more |
|---|---|---|---|
| oref0 insulin only, 30 min | 0.37 | predicted 37 down, went 9 down (3,424 of 8,156 answers) | predicted 29 up, went 19 up (891) |
| oref0 insulin only, 60 min | 0.32 | predicted 56 down, went 7 down (4,978 of 8,138) | predicted 34 up, went 20 up (801) |
| oref0 on trend, 60 min | 0.24 | predicted 64 down, went 9 down (3,519 of 6,012) | predicted 50 up, went 16 up (965) |
| oref0 with carbs, 120 min | 0.33 | predicted 73 down, went 7 down (1,813 of 2,347) | predicted 43 up, went 8 up (263) |
| Pump, 30 min | 0.34 | predicted 34 down, went 9 down (363 of 1,646) | predicted 31 up, went 12 up (184) |

* Glucose moved about a third as far as either forecast said, in both directions.
* oref0's falls are the large part. At 60 minutes it called a fall of 15 or more in 61% of answers, and glucose fell 7 on average in those.
* The pump over-predicts moves by the same ratio. It predicts a big move a third of the time, against half or more for oref0.
* The cause is open. Later action by the pump and by Connor damps real moves. A body that resists moves would look the same in this table. The quiet-stretch cut above says oref0's missed falls are not all later action.

## Reading the result

* **The loop is closed.** A forecast of a low is followed by the pump cutting basal, and often by carbs. Glucose then lands higher than forecast. The low bias while lowering and stopped fits that. This data cannot separate "the forecast was wrong" from "the forecast caused its own miss".
* **Theory: neither forecast includes the pump's own response.** oref0 cannot know it. Whether the pump's forecast includes its own next action is open.
* **Theory: oref0's low bias comes from its insulin curve and its choice of the lower of two recent rates of change.** It was not tested here.
* **The pump's value behaves like a forecast with little skill beyond hold on this sample.** Its miss grows steadily with the time it is compared against, with no dip at 30 minutes.
* **"Not in control" is the pump's worst state.** Its logged value there may be stale. That was not checked.

## The rebuilt pump forecast

Connor's point: a model that reproduces the pump's forecast removes the wait for the pump's log.

* **Settled later the same day: the research's model reproduces.** Its original scripts were found in the earlier session's scratchpad and rerun on today's phone copy. Fitted on the first four days and scored on the rest (623 cycles), the model sat a typical 0.12 from the pump's logged 30-minute forecast, with nine in ten within 0.85 and the worst at 3.7. The 15-minute forecast: typical 0.09, nine in ten within 0.55.
* The twelve scripts of that chain are kept in `control-iq-forecast-model/fitting/`. Run them in this order with numpy and scipy: `rawcycle2`, `fc_428`, `fc_build`, `fc_kf`, `fc_kf2`, `fc_nor`, `fc_final_eval`.
* The bullets below describe a first rebuild from the note's text alone. It was wrong in four places: carbs (the research takes them from every bolus request, scaled by the share delivered), gaps (one smoothing step per missed five minutes), the insulin and carb weights (decaying curves that run on past the 36 printed lags), and which readings a cycle saw (the pump's record order).
* **Run with only what the app knows when a reading arrives** (`control-iq-forecast-model/fitting/spike_live.py`, same 623 cycles): with boluses that finished in the last 150 seconds not yet counted, the 30-minute forecast sits a typical 0.16 from the pump's, nine in ten within 1.1. If the app also does not know the pump rejected a reading, nine in ten stretches to 21.6 and the worst is 108. The app learns of a rejection only from the pump's history.
* The model is fitted on four days and tested on two. It has not seen a new week, a firmware update or an Exercise session.
* The research's formulas (smoothing, 30-minute forecast, the two weight tables) were rebuilt from the note alone and run over the same 6.2 days.
* The rebuilt forecast sat a typical 0.95 from the pump's logged value. One in ten was more than 12 off. 33% were within 0.5.
* The research reports a typical 0.12, a 90th percentile of 0.88 and 83% within 0.5.
* The rebuilt smoothed glucose matched the pump's logged one exactly in the typical cycle and within 2 in 86%.
* The rebuild was closest in clean stretches (typical 0.56, no bolus, carbs or rejected reading nearby) and furthest after a rejected reading (2.86).
* This was one attempt. The note does not say how a bolus, a carb entry or a late reading is lined up with a cycle, and pump-entered carbs were not decoded. The research's scripts had not been found yet.
* The research's figure is now reproduced (first bullet), so a port of those scripts can stand in for the pump's log between cycles, with the log as its check.
* These are the same days the research was fitted on. A match here would still not be a test on unseen days.

## Limits

* Six days for the pump. 45 stopped cycles. No Exercise session.
* oref0 was replayed, not read from the live phone. The replay has the full history at each moment, no last-bolus patch and fixed limits.
* oref0's lines are scenarios. "Insulin only" assumes no carbs, and was scored at all times including meals.
* The sensor is the truth here, with its own lag and error.
* No constant was tuned on this data. The 92-second rule for which reading a cycle used came from the research.
* The data copies were in a session scratchpad, outside the repository, and are not kept.

## The model run past 30 minutes (before the trend fade)

Asked by Connor through the coordinator session, 2026-12-21: can the model that matches the pump at 15 and 30 minutes be run out to two hours? Script: `control-iq-forecast-model/comparison/ext.py`.

### Whether it extends

* The 15-minute and 30-minute forecasts are two fitted weightings of one state: smoothed glucose, its trend, four insulin stages and three carb stages.
* Exactly one linear step-forward rule reproduces both. The 30-minute weighting must equal the 15-minute rule applied twice, and that fixes the rule. Applying it more times gives 45, 60, 90 and 120 minutes.
* It is an assumption that the pump's own arithmetic works that way. No pump value exists past 30 minutes to check it against.
* The rule depends on a choice. With forecasts measured from 110, as the smoothed glucose is, it behaves. Measured from zero, it runs about 100 low by 45 minutes.
* The extension assumes no further bolus or carbs, and basal at the profile rate or held at its current rate. The two differ by under 1 mg/dL on average, because basal above profile averages 0.02 units a cycle.

### Against the readings that followed (average miss, and how it runs)

| Minutes ahead | Cycles | Stays put | Extended model | oref0 insulin only | oref0 eventual BG |
|---|---|---|---|---|---|
| 30 | 1,455 | 17.6 | 19.3 (5.8 low) | 21.7 (13.4 low) | 50.3 (37.2 low) |
| 45 | 1,449 | 23.3 | 26.4 (8.2 low) | 31.8 (22.6 low) | 50.6 (37.2 low) |
| 60 | 1,446 | 27.8 | 32.4 (10.0 low) | 41.4 (32.7 low) | 52.1 (37.3 low) |
| 90 | 1,178 | 34.2 | 37.2 (2.9 low) | 50.0 (39.2 low) | 51.8 (31.9 low) |
| 120 | 1,015 | 38.6 | 42.8 (7.1 high) | 51.0 (37.2 low) | 49.0 (23.4 low) |

With no bolus inside the window:

| Minutes ahead | Cycles | Stays put | Extended model | oref0 insulin only | oref0 eventual BG |
|---|---|---|---|---|---|
| 45 | 935 | 21.4 | 22.7 (6.0 low) | 27.3 (19.3 low) | 42.3 (31.9 low) |
| 60 | 830 | 25.2 | 26.2 (6.0 low) | 33.5 (26.2 low) | 39.5 (27.6 low) |
| 90 | 497 | 31.0 | 27.1 (6.8 high) | 29.7 (20.3 low) | 31.6 (15.1 low) |
| 120 | 368 | 33.8 | 32.8 (13.2 high) | 29.9 (20.1 low) | 29.7 (12.8 low) |

* The extended model is closer than every oref0 line at 45, 60 and 90 minutes, and far less biased.
* At 120 minutes with no bolus in the window, oref0 is a little closer on average and the extended model runs high.
* It still does not beat "stays put" over all cycles. That comparison is unfair to any forecast, for the reason in "Where nobody acted".
* These are the same six days throughout. The extension was fitted to nothing here, but the model under it was fitted on four of them.

### What oref0's microbolus sizing reads (`determine-basal.js`, v0.7.1)

* The amount wanted is (the lower of minimum predicted BG and eventual BG, less target) divided by sensitivity (line 1058). Half of it is offered, capped at 30 minutes of basal or the configured minutes (lines 1080 to 1094).
* Minimum predicted BG is the lowest point of its lines after the insulin peak (75 minutes in, line 632) out to four hours, blended across the insulin-only, carb and trend lines (lines 707 to 801).
* A separate lowest point over the whole of each line, from now on, switches microboluses off when it is under the threshold (line 862).
* Eventual BG is current glucose less insulin on board times sensitivity, plus a 30-minute deviation term (lines 412 to 417). It covers the whole insulin duration.
* The extended model can supply a lowest forecast over any window to two hours. It has no four-hour horizon, no separate carb or trend scenario, and nothing equal to eventual BG.

## The model with the pump's own response in the loop

Asked by Connor through the coordinator session, 2026-12-21. Script: `control-iq-forecast-model/comparison/loop.py`. No new fit: it applies the stop, lower and raise rules of `docs/research/control-iq-observed-behavior.md` to the model's forecast each step and feeds the resulting dose back in.

### How well the rules give the pump's dose (1,679 cycles, six days)

| Pump state | Cycles | Rule picks the same state | Rule dose within 0.002 units of the recorded dose |
|---|---|---|---|
| Holding profile | 859 | 856 | 100% |
| Raising | 233 | 230 | 56% (typical miss 0.001 units, one in ten over 0.006) |
| Lowering | 340 | 340 | 100% |
| Stopped | 51 | 51 | 100% |
| Not in control | 196 | does not apply | the rules would have acted in 134 of them |

* The raise rule is the weak one. It misses more at the awake threshold (28 cycles, one in ten over 0.05 units), within an hour of a bolus, and at the top rate.
* Exercise was not checked. The six days contain none.
* This test gives the rule the pump's own logged forecast, insulin term, threshold and daily-insulin figure. Run forward, the rule gets our rebuilt values instead.

### Forecast error with the response in the loop (average miss, all cycles)

| Minutes ahead | Stays put | Pump holds its rate | Pump responds, basal only | Pump responds, with automatic bolus | oref0 insulin only |
|---|---|---|---|---|---|
| 45 | 23.3 | 26.4 | 26.3 | 26.3 | 31.8 |
| 60 | 27.8 | 32.4 | 32.3 | 32.3 | 41.4 |
| 90 | 34.2 | 37.2 | 37.0 | 37.0 | 50.0 |
| 120 | 38.6 | 42.8 | 42.0 | 41.7 | 51.0 |

* Putting the pump's response in the loop changes the average miss by less than 1 mg/dL at every horizon.
* The simulated pump's basal over two hours tracks the real pump's loosely: correlation 0.47, typical gap 0.55 units.
* Over a real two hours, basal against profile averaged 0.05 units and all insulin against profile averaged 3.5 units. Boluses and meals move the outcome, not the pump's basal changes.
* The run forward holds the sleep threshold, daily-insulin figure and profile rate at their starting values, and knows of no meal or manual bolus to come.
* Not done: what a suggested bolus does inside this simulation. That feeds a dose-sizing rule and waits for Connor's word.

## An extra small bolus inside the simulation

Connor confirmed on 2026-12-21 that this session may work on forecast-based bolus suggestions (issue #177), with Deliver the only thing that sends insulin. Scripts: `control-iq-forecast-model/comparison/takeback.py`, `control-iq-forecast-model/comparison/unit.py`. Research only: no amount here is a suggestion.

### How much the simulated pump takes back over two hours (1,680 cycles)

| Extra bolus | Mean share taken back | Median | One cycle in ten above | Nothing taken back |
|---|---|---|---|---|
| 0.3 units | 31% | 22% | 77% | 27% of cycles |
| 0.6 units | 29% | 21% | 71% | 27% |
| 1.0 units | 27% | 19% | 69% | 26% |

* While the pump is raising basal it takes back about 70%. It was going to give that insulin anyway.
* While it holds profile it takes back about 22%, and while lowering about 16%.
* Counting a smaller or skipped automatic bolus as well lifts the mean by about 3 points.

### How far the extended model lets insulin move glucose (before the trend fade)

* One unit lowers the extended model's forecast by 0.3 mg/dL at 30 minutes, 2.6 at 60, 8.2 at 120 and 9.2 at its strongest (about 155 minutes).
* The pump's own correction factor averaged about 32 mg/dL per unit over the same days.
* So the extended model gives insulin less than a third of the effect the pump itself assumes. A dose worked out as "the amount that brings this forecast to target" would come out more than three times too large.
* Theory: the model was fitted to the pump's 15 and 30-minute forecasts, where insulin has barely begun to act, so nothing in the fit pins its later effect.
* The take-back shares above depend on this. A model in which insulin moved glucose further would show the pump taking back more.

## Sizing rules compared for issue #177

Scripts: `control-iq-forecast-model/comparison/store51.py`, `boot.py`, `isf.py`, and `control-iq-forecast-model/derive_step.py`. 51 days, 12,728 readings, open loop: nothing here was delivered. The model's inputs were rebuilt from the engine's store, and its 30-minute forecast scored as on the pump's own records (average miss 19.9).

Every rule offers half the insulin still needed, capped at 30 minutes of basal and by Max on board, under oref0's own low threshold. Each differs only in how it works out the insulin still needed. "Room" means the three-hour low stayed at or above target even after the dose at the full correction factor. Over all readings, room was 41% and a three-hour low under 70 was 13%.

| Rule for the insulin still needed | Readings with a suggestion | Units a day if all taken | Room | Would go under 70 |
|---|---|---|---|---|
| oref0 as it runs today | 32% | 20.4 | 45% | 9% |
| Forecast's lowest, 30 to 120 min, nothing more | 55% | 39.4 | 45% | 12% |
| Forecast's lowest, 75 to 120 min, less insulin on board | 25% | not run | 40% | 10% |
| Forecast's lowest, 30 to 120 min, less insulin on board | 20% | 12.0 | 47% | 9% |
| The same plus carbs on board over carb ratio | 25% | 15.6 | 46% | 12% |
| **Forecast's lowest, 5 to 120 min, less insulin on board** | **16%** | not run | **52%** | **8%** |

* The forecast alone is not safe to size from. It suggests in over half of all readings and raises the would-go-low share.
* Taking off all insulin on board at the full correction factor fixes that. This is also what covers the hours past the forecast's two-hour reach.
* Adding insulin for carbs on board raises the would-go-low share from 9% to 12%. Carbs on board stays out of the sizing.
* The chosen rule against oref0, resampling whole days: room 3 to 11 points higher; would go under 70 between 3 points lower and 0.4 higher; suggestions on 14 to 16 points fewer readings.
* The gain is modest. The rule mostly drops suggestions. (An earlier line here gave 54% of 1,623 readings; that figure was for the 30-to-120 rule. The rerun below has the figure for the chosen rule.)

### Insulin's effect from outcomes after his own boluses

* Over carb-free stretches, a unit of bolus lowered glucose 5.5 mg/dL at two hours, 2.6 at three and 0.6 at four, against a profile correction factor of 36.
* That figure is confounded. He boluses when glucose is rising, and Control-IQ gives less afterwards.
* So a fit to outcomes cannot supply the conversion from a gap to units. The sizing rule does not need it: it uses the profile's correction factor.

### The rule exactly as ordered, with a split by date (`control-iq-forecast-model/comparison/store2.py`)

Changes from the table above: the line assumes the pump at profile rate; the rule sizes only where oref0 itself was allowed to microbolus (no error, its lowest guard point at or above its threshold, no 20% jump, glucose above the threshold); unwarmed readings and readings where oref0 refused count as no suggestion; the target is read per profile capture (it was the same throughout); Max on board caps the need before halving, as oref0 does. 13,558 readings over 51 days. oref0 was allowed to microbolus on 58% of them. The store has no rejected readings, so every reading counts as accepted.

| | Readings with a suggestion | Runs a day | Units a day if all taken | Room | Would go under 70 |
|---|---|---|---|---|---|
| First half: oref0 | 30.8% | 19.4 | 21.9 | 48% | 7.4% |
| First half: lowest 5 to 120 | 16.2% | 8.8 | 9.1 | 53% | 6.4% |
| First half: lowest 30 to 120 | 19.5% | 10.6 | 12.7 | 48% | 7.7% |
| First half: lowest 75 to 120 | 23.0% | 13.3 | 17.0 | 42% | 9.1% |
| Second half: oref0 | 29.7% | 23.1 | 19.8 | 43% | 10.9% |
| Second half: lowest 5 to 120 | 15.1% | 10.0 | 7.8 | 53% | 8.5% |
| Second half: lowest 30 to 120 | 18.4% | 12.4 | 11.2 | 47% | 10.1% |
| Second half: lowest 75 to 120 | 23.1% | 16.2 | 16.3 | 39% | 11.1% |

* The 5-to-120 window is the best of the three on the first half, and on the second half it still beats oref0 on both measures.
* Halving before or after the Max on board cap gave identical results: the cap never bound.
* Where only oref0 suggested (2,045 readings), the three-hour low stayed at or above target in 53% and went under 70 in 6%.

### Against his own correction doses (`control-iq-forecast-model/comparison/manual.py`, `grid.py`)

Connor, 21 Dec, relayed by the coordinator session: the suggestion is "doing what I would already do", offering the small correction he would otherwise give himself, aiming at 110. His profile's target was 110 on every scored reading, and the rule aims at it.

His carb-free corrections entered on the pump over the span: 59 (1.2 a day), median 3 U, at a median glucose of 218. Sixteen were 2 U or less. Doses sent from the phone are left out: most were delivered oref0 suggestions.

| Insulin taken off the gap (all oref0 refusals kept; held-out half) | Readings with a suggestion | Units a day if all taken | Room | Would go under 70 | Offered in the 30 min before his correction |
|---|---|---|---|---|---|
| oref0 as it runs today | 29.7% | 19.8 | 43% | 10.9% | 66% |
| All of oref0's insulin on board (as first drafted) | 15.1% | 7.8 | 53% | 8.5% | 36% |
| Three quarters of it | 19.7% | 11.1 | 54% | 8.6% | 46% |
| Half of it | 26.0% | 15.9 | 53% | 8.1% | 58% |
| A quarter of it | 32.6% | 22.1 | 51% | 8.7% | 76% |
| None | 38.5% | 28.7 | 48% | 9.5% | 81% |
| Bolus insulin still acting, in full, on the pump's own curve | 29.9% | 20.7 | 47% | 8.4% | 56% |

* By his measure the first draft is a miss: it offered before 36% of his corrections against oref0's 66%. When it offered nothing, oref0 was not allowed to microbolus (19 of 38) or insulin on board covered the gap (14).
* Both suggesters offer about a tenth of what he then gave. Largest caps one suggestion at 30 minutes of basal; his median correction was 3 U.
* Every row keeps oref0's refusals, and every row has fewer would-go-low suggestions than oref0.
* The replay is open loop. It cannot show what happens when he takes several suggestions in a row. A rule that takes off less than all the insulin just delivered asks again sooner.
* 59 doses is a small sample. A difference of ten points is about six doses.

## Carbs on board from the pump's insulin curve (issue #185; `control-iq-forecast-model/comparison/cob.py`, `cobfc.py`, `cobfit.py`)

Connor's idea, 21 Dec: work out carbs on board from the entered carbs and the pump's insulin burn-down in place of oref0's curve. Method: insulin that acted in a step on the pump controller's curve, times the correction factor, is the expected fall; rise above it, over the correction factor and times the carb ratio, is grams absorbed; entered less absorbed is carbs on board. The change is averaged over 15 minutes as oref0 does. Same 51 days, the same 253 carb entries oref0 was given, open loop.

### Against oref0's carbs on board

| | Ours (bolus insulin only) | oref0 |
|---|---|---|
| Readings with carbs on board | 40% | 34% |
| Share of an entry still on board after 1 h (median, 13 entries standing alone) | 38% | 56% |
| After 2 h | 5% | 0% |
| Minutes until an entry is gone (median) | 129 | 111 |
| Still some at six hours | 7% | 7% |

* The two agree closely. Where either has carbs, the typical gap is 4.6 g, one reading in ten above 18 g, and the median gap is under 1 g.
* Ours counts 96% of entered carbs as absorbed and drops 4% at six hours. oref0's floor makes every entry count as absorbed within six hours on his settings.
* They disagree most in the first hour: ours empties faster once glucose rises, oref0 holds its minimum rate.

### Where the arithmetic fails

* **Glucose rises more than the entered carbs explain.** For entries standing alone, the rise in the six hours after, at his profile's factors, is a median 138% of what was entered (114% with falls netted off). Over all entries it is a median 249%, because meals overlap. So carbs on board is not a measured quantity: it hits zero when the entered grams are used up, not when the food is.
* **Rises with nothing entered** come to 38% of all entered grams.
* **A carb ratio off by a fifth moves it a great deal.** A fifth lower: carbs on board on 58% of readings, median 219 minutes to gone. A fifth higher: 29% and 97 minutes. A correction factor off by a fifth moves it little (38% to 41% of readings).
* Only 14 entries stand alone, so the per-entry figures are thin.

### Basal above or below profile

Counting it moves carbs on board by a typical 1.0 g, one reading in ten above 5 g. The arithmetic holds without it. The bolus-only figure the sizing rule uses is enough, so one on-board picture serves both.

### Added to the forecast line (the reason to do it)

Readings within three hours after a carb entry, held-out half (2,923), average miss in mg/dL (lean in brackets):

| | 30 min | 60 | 90 | 120 |
|---|---|---|---|---|
| Glucose stays put | 22.8 | 34.6 | 41.4 | 45.2 |
| Line alone | 24.6 (-5.7) | 43.9 (-11.8) | 57.4 (-15.1) | 65.8 (-14.5) |
| oref0's with-carbs line | 27.3 (-15.5) | 47.9 (-32.1) | 61.8 (-44.8) | 70.3 (-51.9) |
| Line + remaining carbs absorbed over 4 h from entry (best on the first half) | 26.6 (+9.6) | 47.0 (+18.9) | 62.0 (+30.6) | 73.9 (+45.5) |
| Line + remaining carbs over 2 h, less bolus insulin still to act | 35.0 | 55.7 | 70.3 | 78.1 |
| Line + carbs at the rate just seen, less bolus insulin | 37.6 | 63.6 | 81.3 | 90.7 |
| Line + the share of each that fits the first half best | 23.8 | 42.0 | 53.8 | 60.7 |

* **Adding the remaining carbs makes the line worse** in every form tried. Carbs alone overshoot, since the line does not take the meal bolus off either. Carbs less insulin at the profile's factors misses by more than the line alone.
* The best fitted share of the carbs effect is 3% at 30 minutes and 14% at 120. It improves the 120-minute miss from 65.3 to 60.7, still far behind "stays put" at 44.9.
* In the first 30 minutes after an entry (633 readings), the line alone misses by 72.9 at 120 minutes and leans 38.6 low; oref0's with-carbs line misses by 63.2; "stays put" by 44.8.
* **The finding under the finding:** after a carb entry no forecast here beats "glucose stays put" past 30 minutes. The remaining grams are a weak guide to where glucose goes (link with the line's miss +0.07 at 30 minutes, +0.30 at 120).

### Recommendation (not followed: issue #190 replaced oref0's carbs on board with Harmonic's)

Leave oref0's carbs on board in place. Ours agrees with it to a few grams, so replacing it changes little that he would see, and it does not improve the forecast. Carbs needed stays on oref0. If one on-board picture matters to him, the swap is safe on these numbers, but it is a display change with no forecasting gain.

## The chosen sizing rule by time since the last carb entry (`control-iq-forecast-model/comparison/split.py`)

Held-out half; the rule with the low check on Harmonic's forecast, beside oref0. His 59 carb-free pump corrections are from the whole span.

| Since the last carb entry | Share of readings | His corrections | | Readings with a suggestion | Room | Would go under 70 | Offered before his correction |
|---|---|---|---|---|---|---|---|
| Within 1 h | 18% | 9 (15%) | oref0 | 13.2% | 50% | 14.1% | 33% |
| | | | rule | 4.2% | 73% | 9.6% | 11% |
| 1 to 3 h | 27% | 24 (41%) | oref0 | 17.3% | 58% | 17.5% | 54% |
| | | | rule | 23.3% | 56% | 11.8% | 50% |
| Over 3 h | 54% | 26 (44%) | oref0 | 41.5% | 40% | 9.2% | 88% |
| | | | rule | 43.7% | 44% | 7.5% | 88% |

* Within an hour of carbs the rule suggests a third as often as oref0, and what it suggests is safer. That is the cautious direction.
* From one to three hours it suggests more often than oref0, with fewer would-go-low suggestions (11.8% against 17.5%). Both are at their worst here.
* His corrections cluster after meals: 56% fall within three hours of a carb entry, on 45% of readings.
* The rule's whole gap to oref0 on his measure is after meals (3 corrections within an hour, 1 from one to three hours). Past three hours the two are level at 88%.

## Rescue carbs he did log (`control-iq-forecast-model/comparison/rescue.py`)

Connor, 21 Dec: rescue and pre-emptive carbs were not logged reliably, but a fair number are in the history. Whole store, 535 days of readings.

* 109 carb entries are logged outside a bolus, 88 with grams. 85 of the 109 are in July and August 2026.
* Lows (first reading under 70 after an hour at or above it): 282. A logged carb entry sits near 17% of them overall, but near 67% in July and 59% in August. In every other month it is 17% or less.
* By what glucose was doing at the entry: 59 treating a low, 26 heading low, 23 other.
* What followed an entry with grams (median): treating a low (42 entries, median 16 g) rose 44 mg/dL by 30 minutes, 65 by 60 and 82 by 90, about 4 mg/dL per gram at 60 to 90 minutes. Heading low (24 entries, median 12 g) rose 30 by 30 minutes and 41 by 60, about 3 per gram; a quarter still went under 70 in the next two hours.
* The 51-day replay window (November and December) holds few of these. July and August are the months to test any carb model on.

## His case: past the spike, flat and high (`control-iq-forecast-model/comparison/plateau.py`)

Connor, 21 Dec: the aim is not unannounced meals. It is one to four hours after a meal counted a little short, sitting high, where a small top-up would have coasted him to target. Measured as: 90 to 240 minutes after carbs, glucose 30 or more above target, changing by no more than +5 or -10 in 15 minutes. oref0 replayed over July and August too (the months with rescue carbs logged).

| | November and December | July and August |
|---|---|---|
| Stretches a day | 2.4 | 2.4 |
| Rule offers within 30 min of the start | 64% | 66% |
| oref0 offers within 30 min of the start | 51% | 57% |
| Rule offers, share of readings in the stretch | 59% | 56% |
| oref0 | 37% | 35% |
| Median offer, either | 0.30 U (the Largest cap) | 0.30 U |
| Two hours on, as it happened: still 30 or more above target | 65% | 51% |
| Lowest in three hours under 70 | 9% | 5% |
| Rescue carbs logged within three hours | 1% | 7% |
| He gave a carb-free bolus within two hours | 24% | 30% |

* The case is real and frequent: twice a day, and half to two thirds of the time he is still high two hours later with nothing extra given.
* The rule offers in it more often than oref0.
* Where the rule offers nothing at the start, the reason is almost always that bolus insulin still acting covers the gap (71 of 73, and 83 of 87). In those stretches he was still 30 or more above target two hours later 61% and 45% of the time. Theory: the meal's remaining insulin is busy with the meal's remaining carbs, and the rule counts it against the gap in full.
* Each offer is capped at Largest. Median bolus insulin still acting in the case is about 1 U.

## Loop's retrospective correction on Harmonic's line (`control-iq-forecast-model/comparison/rc.py`, `rc2.py`)

Connor asked what other open algorithms do that could be used. Tried first: Loop's retrospective correction, the gap between glucose now and the 30-minute forecast made 30 minutes ago, carried forward (full size by 60 minutes).

* It makes the line's average miss worse at every horizon, in every window, in both periods. All readings, November and December, at 30 / 60 / 90 / 120 minutes: line alone 19.3 / 35.2 / 46.6 / 53.7; with half the correction 22.5 / 40.1 / 51.6 / 58.8; with all of it 27.4 / 46.4 / 57.9 / 64.9. July and August: 18.5 / 32.7 / 43.4 / 50.4 against 26.4 / 43.5 / 54.0 / 60.9 with all of it. It does shrink the line's lean (from about 8 low to about 4 low at 60 to 90 minutes).
* In his flat-and-high stretches where the rule holds back for meal insulin (156 scored), running above the old forecast does not tell apart the ones still high two hours later: 57% still high where the gap is 10 or more, 49% otherwise; link with the next two hours' change +0.08.
* Not tried properly: Loop's per-meal carb absorption. A crude form ("carbs at the rate just seen", issue #185) was worse than the line alone.

## Loop's own code against oref0 and the rule (`control-iq-forecast-model/comparison/loopfeed.py`, `looprun/`, `score3.py`)

Connor did not trust the quick retrospective-correction test above (a copy of one idea, scored on closeness, which marks a right warning wrong when he acted on it). Loop's public LoopAlgorithm package (MIT, commit 14bb5e1) was built on the Mac and run unchanged at every reading: 10 h of glucose and carbs, 16 h of insulin, the pump profile in force, Loop's defaults (3 h carb absorption, automatic bolus at 40%), suspend threshold set to the rule's low threshold. Scored on decisions, as Connor asked: the history only shows what he did, so outcomes are read only where he took no bolus and no carbs for three hours.

| | Nov and Dec | Jul and Aug |
|---|---|---|
| Offers, share of readings: oref0 / rule / Loop | 30.3% / 31.7% / 34.2% | 28.9% / 28.9% / 33.9% |
| His carb-free corrections | 117 | 135 |
| Offered in the hour before: oref0 / rule / Loop | 81% / 74% / 63% | 82% / 79% / 77% |
| High moments left alone three hours | 143 (stayed high 46%, came down 38%, low 16%) | 124 (46%, 52%, 2%) |
| Offered, then low anyway: oref0 / rule / Loop | 4% / 2% / 11% | 1% / 2% / 1% |
| Quiet, then stayed high: oref0 / rule / Loop | 41% / 43% / 46% | 40% / 45% / 37% |

Reading: the three are close; Loop offers more and, in November and December, more of its offers preceded a low. None separates "will stay high" from "will come down": about half of every suggester's offers preceded a stay-high. Loop untuned; small counts.

## Where his lows after a flat high came from (`control-iq-forecast-model/comparison/lows.py`)

Of the 18 flat-and-high stretches that went under 70 within three hours: 13 had no bolus in between, 4 a new meal bolus, 1 one of his corrections, none stacked corrections. oref0 had offered before the low in 10, the rule in 10 (9 the same).
