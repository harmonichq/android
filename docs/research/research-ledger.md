# Research ledger: Control-IQ forecasting and oref0

Started 2026-12-21, brought up to 2026-12-22. One row per finding or question. Add rows; change a row's grade only with new evidence, and say what it was.

Grades:

* **Code**: read in this repository's code.
* **Pump log**: the research checked it against the pump's own logged values.
* **Fit**: an empirical fit that reproduces the pump's numbers. Not the pump's formula.
* **Measured**: scored on Connor's history, aggregates only.
* **Open**: a hypothesis or an unanswered question.

Personal research on one pump. Nothing here is for treatment decisions.

## State of the evidence (2026-12-22)

* The fitted model of the pump's forecast, its fitting scripts and the comparison scripts are in `docs/research/control-iq-forecast-model/`. The day's measurements are in `docs/research/forecast-comparison-results.md`.
* Decisions made from this research: `docs/adr/adr-175-pump-forecast-model.md` (the model), `docs/adr/adr-177-forecast-suggestions.md` (suggested boluses from Harmonic's line, then "ADR 190" for Carbs needed and carbs on board, then the trend fade). They win where this ledger differs.
* oref0 no longer runs in the app (issue #190). Rows A1 to A13 describe the app as it was on 2026-12-21.
* The Control-IQ research this started from is Connor's own: `control-iq-observed-behavior.md` and three record catalogues. They are not in the repository.
* No copy of his history or of the pump's is kept in the repository. A finding is rerun from a fresh copy of the phone's history table and the engine's store. oref0's replay cannot be made again from `main`.

## Findings: the oref0 advisor (as it was on 2026-12-21; removed since)

| # | Finding | Grade |
|---|---|---|
| A1 | oref0 v0.7.1 runs unmodified. `advise.js` only arranges inputs. | Code |
| A2 | On local `main`, `HarmonicSuggestions` is oref0's only caller. `origin/main` adds the Bolus panel's compare step. | Code |
| A3 | oref0 does not run while the Suggestions switch is off, a bolus is busy, a pre-bolus is pending or the pump gave no last-bolus answer. | Code |
| A4 | oref0's four prediction lines reach `Oref0Suggestion` and are then discarded. No screen draws them and no file keeps them. | Code |
| A5 | `runs.jsonl` keeps six fields of each answer, and only while a suggestion or carbs prompt is live. The design lock says "oref0's answer at that moment". | Code |
| A6 | The offline replay writes three summary numbers from the lines, not the lines. | Code |
| A7 | oref0 raises an insulin duration under 5 hours to 5 hours. The pump's setting below that has no effect. | Code |
| A8 | The phone captures the profile hourly and on a settings-change record. `docs/oref0.md` documents the hourly capture only. | Code |
| A9 | oref0 learns Control-IQ's newest basal change from the store's history pass. Only the last bolus is patched in live. | Code for the patch; the 5-minute pass is from `docs/oref0.md` |
| A10 | oref0 errors when the newest reading is over 12 minutes old. | Code |
| A11 | Eventual BG is not the end of any prediction line. | Code; 399 of 625 from the design lock |
| A12 | The store copies 14 pump record types. None is Control-IQ's forecast, delivery state or a rejected reading. | Code |
| A13 | The #166 lock designs three oref0 forecast lines on Now's 3h and 6h charts behind an off-by-default switch. It is not built on `origin/main`. | Design lock |

## Findings: Control-IQ

| # | Finding | Grade |
|---|---|---|
| B1 | The pump logs a 30-minute forecast (record type 227) and a 15-minute forecast (type 327) about 90 seconds after each reading. | Pump log |
| B2 | Stopped and lowering follow those two forecasts with no exception in 1,528 cycles. | Pump log |
| B3 | The phone's history table stores the wrong type for 2,136 of 22,353 records, off by 256. Type 327 is stored as 71. | Pump log |
| B4 | The "profile list every five minutes" that `SettingsCapture` mentions as type 71 is the type 327 record. | Inference from B3 and the code comment |
| B5 | The pump keeps three insulin-on-board figures on three curves. | Pump log for the three; Fit for the curves |
| B6 | A two-state filter reproduces the pump's smoothed glucose. A missing reading holds it. A rejected reading feeds the last valid value again. | Fit |
| B7 | Both forecasts are linear in smoothed level, trend, insulin per cycle over 3 hours and carbs entered per cycle. | Fit |
| B8 | The 30-minute fit's median error against the pump's logged value is 0.12 mg/dL over two days that were visible during fitting. | Fit |
| B9 | The far-end insulin weights are positive and not physical. | Fit, flagged wrong by the research |
| B10 | The pump's own total-daily-insulin estimate moves about 1/24 toward the last 24 hours each hour. | Pump log for the record; Fit for the rate |
| B11 | The glucose recorded on an automatic bolus is the pump's forecast. | Pump log |
| B12 | A rejected reading is logged as type 428 with the value the sensor sent anyway. | Pump log |
| B13 | The history holds a sensor pairing code and what may be key material (debug code 1926). | Pump log; treat as secret |
| B14 | Record type 227 also holds the values each cycle decided with: fast insulin figure, dose above profile, profile rate, lowering factor, sleep weight, threshold in force. Type 238 holds the delivery state. | Pump log for state and forecast; the three single-byte fields are named in the main note only |
| B15 | Lowering follows the published Kovatchev low-glucose risk function: 281 cycles, largest error 1.1 mU/h. | Fit, strong |
| B16 | The raise amount matched 182 of 185 cycles within 1 mU. Its 1.5 ceiling rests on 2 logged cycles. | Fit; ceiling Open |
| B17 | The automatic bolus amount matched on one bolus. Its trigger was not scored. | Fit, one case; trigger Open |
## Findings: forecast accuracy (2026-12-21, `forecast-comparison-results.md`)

Grade for all rows: **Measured** on Connor's history, aggregates only.

| # | Finding |
|---|---|
| C1 | Neither the pump's forecast nor any oref0 line beat "glucose stays where it is" at 15 or 30 minutes. |
| C2 | At 30 minutes on the same 1,519 cycles the average miss was 16.7 for hold, 18.4 for the pump and 20.8 for oref0's insulin-only line. |
| C3 | oref0's insulin-only line runs low at every horizon: 12.9 at 30 minutes, 31.0 at 60. |
| C4 | oref0's eventual BG misses the later reading by 50 to 63 on average at every time from 30 minutes to 4 hours. |
| C5 | Both forecasts run low while the pump is lowering or stopped. The closed loop can cause that by itself. |
| C8 | Where nobody acted inside the horizon (pump at profile, no bolus, no carbs), the pump's forecast edges hold at 15 minutes (9.5 against 10.3) and ties it at 30 (16.2 against 16.3). C1 and C2 include the effect of later actions and are unfair to both forecasts (Connor, 2026-12-21). |
| C9 | In the same quiet stretches oref0's insulin-only line runs 16.5 low at 30 minutes and 51.1 low at 60 (111 cycles). |
| C10 | Glucose moved about a third as far as either forecast predicted, in both directions (0.32 to 0.37 per unit predicted for oref0's insulin-only line, 0.34 for the pump). oref0 predicts a fall of 15 or more at 60 minutes in 61% of answers; glucose fell 7 on average in those. |
| C6 | The research's forecast formulas, rebuilt from the note alone, sit a typical 0.95 mg/dL from the pump's logged value, against the note's 0.12. Superseded by D1: the rebuild was wrong in four places. |
| C7 | The phone's history table mislabels 2,169 of 22,667 records. The cause is pumpX2 1.9.0's parser, which falls back to a record's low byte. Fixed in the app by issue #173: each record is stored under its own type. |

## Findings: the model, the line and the rules (2026-12-21 and 22)

| # | Finding | Grade |
|---|---|---|
| D1 | The model reproduces the pump's forecasts: typical gap 0.12 mg/dL at 30 minutes and 0.09 at 15, on 623 cycles not used to fit it. | Fit |
| D2 | On the phone it holds: 290 usable cycles on 2026-12-22, typical gap 0.08 at 30 minutes, nine in ten within 0.42, largest 2.9. | Measured |
| D3 | Exactly one five-minute step rule gives back both fitted forecasts. Applied 24 times it is Harmonic's line to two hours. Past 30 minutes no pump value checks it. | Fit |
| D4 | The line gives insulin far less effect than the correction factor does, so it is never used to turn a glucose gap into units. | Fit |
| D5 | Feeding the pump's own stop, lower and raise rules back into the line moves its average miss by under 1 mg/dL. | Measured |
| D6 | Insulin's effect cannot be read from his history: over carb-free stretches a unit appears to lower glucose 5.5 mg/dL at two hours, and that figure is confounded. | Measured |
| D7 | A suggestion sized from the line's lowest point less bolus insulin still acting offers about as often as oref0 did (30% of readings), with fewer offers that would go under 70 (8.4% against 10.9%). | Measured |
| D8 | Carbs on board worked out from the pump's insulin curve agrees with oref0's to a typical 4.6 g. Adding remaining carbs to the line makes it worse. After a carb entry nothing beats "glucose stays put" past 30 minutes. | Measured |
| D9 | Loop's own algorithm, run unchanged on his history, offers a little more often than oref0 or Harmonic's rule. None of the three tells apart a high that stays from one that comes down. | Measured |
| D10 | Rescue carbs are logged reliably only in July and August 2026. | Measured |
| D11 | The line carried one reading's rise to two hours: a reading 5 mg/dL above the smoothed value moved the two-hour point by 24. Trend carried 35 of the 60 mg/dL above target in the line Connor asked about on 2026-12-22. | Measured |
| D12 | The phone's suggestion run and its pump-match record feed the model the same inputs: their 15- and 30-minute forecasts agree within a typical 0.13 mg/dL per cycle. | Measured |
| D13 | With the trend faded past 30 minutes, the average miss at two hours on 51 days goes from 51 to 39 mg/dL, suggestions go from 32.5% to 30.7% of readings, and Carbs needed still asks before 41 of 48 lows. The line then runs about 13 low at two hours. | Measured |
| D14 | Refitting the steps past 30 minutes to the readings that followed misses by less on average (34) but gives insulin almost no effect and asks for Carbs needed a third as often. Not taken. | Measured |
| D15 | Without the fade the line was further from later readings than "glucose stays put" from 60 minutes on (51 against 41 at two hours). With it the two are level at two hours (39 against 41). | Measured |
| D16 | Carbs needed worked from the line alone asks in the hour before 147 of 163 lows (July to December 2026), against 108 with oref0's arithmetic. It asks at 8.5% of readings against 5.4%, with a median of 4 g against 11. The old rule's On board was mostly a fitted stand-in. | Measured |
| D17 | On two days, carbs on board that also run out on a digestion curve (Hovorka's shape, 30 minutes) miss by 10 g on average against 14 g for the rises alone, and read 15 g or more too high at 7% of readings against 22% (issue #185, `docs/adr/adr-177-forecast-suggestions.md`, "ADR 185"). | Measured |

## Unresolved questions

| # | Question | What would settle it |
|---|---|---|
| Q1 | Answered in part by C1 and C2 on six days. Open: does it hold on more days, and how much of the miss does the closed loop cause? | More days; score cycles with no pump action or carbs inside the horizon apart |
| Q13 | Answered 2026-12-21. The research's scripts were found and rerun: typical 0.12, nine in ten within 0.85 on 623 held-out cycles. The first rebuild (C6) mishandled carbs, gaps, the weight tails and reading order. Scripts kept in `control-iq-forecast-model/fitting/`. A first later check is D2. Open: a new week, a firmware update, an Exercise session. | A later copy of the phone's history |
| Q14 | Does the pump's forecast include its own next action? | Open |
| Q15 | Why does oref0 run low here? | Replay with the pump's insulin duration and with the last rate of change only |
| Q2 | Do the fitted forecast weights change with the profile, total daily insulin or insulin duration? | A capture spanning a settings change |
| Q3 | Does the fit hold on days it has not seen? Yes on one later day (D2). The app now writes the model's forecast beside the pump's for every cycle, so this is checked as it goes. | The phone's pump-match record over more weeks |
| Q4 | What future delivery does the pump's forecast assume? | Open; the fit cannot say |
| Q5 | How late does a logged pump forecast reach the phone? | Compare record time with `addedTime` in the history table |
| Q6 | How many days of history does the pump still hold? | One fetch |
| Q7 | Does Exercise change the forecast or only the thresholds? | Sessions in a capture; the research had none with internal values |
| Q8 | Do carbs entered with an interrupted bolus count? | More cases |
| Q9 | Is raising against holding settled? The catalogue lists it as open. The main note gives a formula matching 182 of 185 raised cycles within 1 mU. | Connor to say which text is current |
| Q10 | Are the record layouts the same on another firmware version? | Unknown; one pump |
| Q11 | Does the phone's history fetch keep up well enough for a 15-minute forecast to be useful on arrival? | Q5's measurement |
| Q12 | Closed without an answer: oref0 no longer runs on the phone. | |
| Q16 | What do several suggestions taken in a row do? Every replay is open loop. On 2026-12-22 Connor took four in 20 minutes on a rising line. | His phone's suggestions record over some weeks |
| Q17 | Why does the trend fade halve the "forecast low" stops (1,243 to 720)? Theory: a falling trend levels off too. Not checked case by case. | Split those readings by trend |
| Q18 | Rescue-carb logging for tuning Carbs needed. | A few weeks of Connor logging them |

## Decisions, as they were settled

1. The model's forecast is written beside the pump's for every cycle, on the phone (issue #175).
2. The pump's forecast records are read on the phone only; the engine's store does not copy them.
3. The forecast is shown: the Forecast row and page, and on Now's chart behind a switch, with the pump's own two values apart from Harmonic's line (issue #205).
4. Suggested boluses come from Harmonic's line, and only Deliver sends insulin (issue #177).
5. Carbs needed and carbs on board are Harmonic's own, and oref0 is removed (issue #190).
6. The line's trend fades past 30 minutes (issue #207).
7. Carbs needed is worked from the line alone, with no arithmetic copied from oref0 (issue #214).

## Scope

* The work began as viewing only. Connor widened it on 2026-12-21: first the pump's stop, lower and raise rules for viewing, then suggested boluses from the forecast, each approved by his tap (issue #177).
* Nothing here doses by itself, changes a pump setting or sends a pump command. Every dose takes his tap.

## Log

* 2026-12-24: carbs on board run out on a digestion curve (issue #185). `ForecastReplayTest` now writes them. Row D17 added.
* 2026-12-22: Carbs needed replayed over 5 July to 22 December and worked from the line alone (issue #214). `ForecastReplayTest` now asks it. Row D16 added.
* 2026-12-22: the trend fade measured, chosen over a refit and merged (issue #207). Phone record checked against the model and split by term. Scripts and the results page moved into the repository; this ledger brought up to date. Rows D1 to D15 and Q16 to Q18 added.
* 2026-12-22: Carbs needed and carbs on board moved to Harmonic's own code, the Bolus panel's comparison too, and oref0 removed (issue #190).
* 2026-12-21: the model built as a module of its own and written beside the pump's forecast (issue #175); the line carried to two hours and suggestions worked out from it (issue #177); each pump history record stored under its own type (issue #173).
* 2026-12-21: first comparison run. A debug build of the installed commit went onto the phone to read its data; the coordinator session put the release build back a minute later. Added `ForecastReplayTest` to `harmonic-oref`'s tests. Rows C1 to C7 and Q13 to Q15 added.
* 2026-12-21: Connor put the pump's stop, lower, raise and automatic-bolus rules in scope for viewing. Added "The pump's decisions" to the architecture note and rule checks to the validation plan.
* 2026-12-21: ledger opened. Read the oref0 advisor on local `main` and `origin/main`, and the four research files. Wrote a comparison note, an architecture note and a validation plan; the decision records above replaced all three, and they are not kept.
