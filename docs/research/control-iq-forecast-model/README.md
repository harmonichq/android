# A model of the pump's own glucose forecast

Control-IQ writes a 30-minute and a 15-minute glucose forecast to the pump's history about every five minutes. This folder holds a model fitted to those records that reproduces them from the readings, insulin and carbs the pump had.

It is a fit to one pump's records, not Tandem's code. It describes what the pump expects. It is not a prediction of glucose. A suggestion Connor approves by hand may read the line to two hours below, under `docs/adr/adr-177-forecast-suggestions.md`. **Nothing may use it to convert a glucose gap into units of insulin.**

## How close it is

Fitted on four days of one pump's history and scored on the 623 cycles of the two days after:

| | Typical gap from the pump's value | Nine in ten within | Worst |
|---|---|---|---|
| 30-minute forecast | 0.12 mg/dL | 0.85 | 3.7 |
| 15-minute forecast | 0.09 mg/dL | 0.55 | 1.9 |

* It is least close in the three cycles after the pump rejects a reading (typical 0.69, nine in ten within 2.9).
* With boluses that finished in the last 150 seconds not yet counted, the 30-minute gap is a typical 0.16, nine in ten within 1.1.
* In that same run (`fitting/spike_live.py`), if a rejected reading is also taken for a missing one, nine in ten stretches to 21.6. That figure is for both changes together.
* No new week, firmware update or Exercise session has been scored.
* These figures may be optimistic. The two scored days were not used to fit the values, but the fitting scripts printed the score on them for each candidate structure, and the final structure was chosen with those scores in view.
* Every figure is for a warmed-up model: the first 90 cycles of the history (about seven and a half hours) were left out of the scores. A model started fresh knows of no insulin or carbs given before its first cycle and leaves them out of its forecasts until they have worn off.

## The line to two hours

`Model.ahead()` gives 24 forecasts, from 5 to 120 minutes after the last cycle.

**How it is derived.** Exactly one five-minute step rule on the model's state gives back both fitted forecasts: three steps give the 15-minute one and six give the 30-minute one. `derive_step.py` works that rule out from `constants.json` alone, with nothing fitted again, and writes its glucose and trend rows there as `step`. The insulin and carb stages step as they do in every cycle. The line is that rule applied 24 times, with the same floor of 20 on each point.

**The trend fades past 30 minutes.** From the seventh step on, each new trend is multiplied by the smoothing factor the model applies to its trend between readings (0.931 a step). The step rule alone carries a trend on undiminished, so one reading a few mg/dL above the last sent the line up 40 to 60 mg/dL by two hours while glucose stayed level (issue #207). The points to 35 minutes are the step rule's own; the fade is chosen, not fitted.

**What it assumes.** No bolus and no carbs to come, and basal at the profile rate. Holding the current basal rate instead moved the line by under 1 mg/dL on average.

**How close it is.** Up to 30 minutes it is the pump's forecast, as close as the table above. Past 30 minutes it is an assumption: the pump records no forecast there to check it against. Scored against the readings that followed, over 51 days (12,945 cycles):

| Minutes ahead | Average miss | Before the fade | Glucose stays put |
|---|---|---|---|
| 30 | 18 mg/dL | 18 | 18 |
| 45 | 26 mg/dL | 26 | 25 |
| 60 | 31 mg/dL | 33 | 29 |
| 90 | 38 mg/dL | 44 | 36 |
| 120 | 39 mg/dL | 51 | 41 |

With the fade the line runs low on average: by 6 mg/dL at 60 minutes, 10 at 90 and 13 at 120. The readings that followed include what the pump and Connor did next.

**The line must never be used to convert a glucose gap into units of insulin.** One unit just given lowers it by 0.3 mg/dL at 30 minutes, 2.4 at 60 and 5.5 at 120, where the effect peaks. A unit already acting lowers some point of the line by about 7 at most. That is not what a correction factor says a unit does, so a dose worked out as "what brings this line to target" would come out far too large. Theory: the model was fitted at 15 and 30 minutes, where insulin has barely begun to act, so nothing in the fit pins its later effect. The line may say where glucose is heading; the correction factor does the converting.

## Files

* `model.py`: the model in plain Python with no dependencies. This is the reference for a port. Its docstring says what each cycle takes.
* `constants.json`: the fitted values `model.py` reads, and the `step` rows derived from them.
* `derive_step.py`: writes `step` into `constants.json` (`uv run --with numpy --with scipy python derive_step.py`). **Run it again whenever `spike_live.py` rewrites `constants.json`**, which leaves `step` out; `model.py` does not load without it.
* `fixture.json`: 400 made-up cycles and what `model.py` gives for each, the line included. `harmonic-forecast`'s test reads a copy of it. No real reading, dose or time is in it.
* `gen_fixture.py`: writes `fixture.json`.
* `split_line.py`: splits a recorded line into what the constant, glucose, trend, insulin and carbs each add to it (`uv run --with numpy python split_line.py <file>`). This is how a line that looks wrong is traced to its cause.
* `score_rules.py`: scores suggested boluses and Carbs needed over two replays of the same history, one against the other. Its header says what made the replays and what cannot be rebuilt today.
* `comparison/`: the scripts behind `docs/research/forecast-comparison-results.md` (oref0, Loop, sizing rules, carbs on board, rescue carbs). See its own README.
* `fitting/`: the scripts that fitted the constants from a copy of the phone's history table. They need numpy and scipy (`uv run --with numpy --with scipy python <script>`) and a path to that copy in `rawcycle2.py`, `fc_428.py` and `fc_build.py`. Order, from a folder with no saved results: `rawcycle2`, `fc_build`, `fc_428`, `fc_kf`, `fc_kf2`, `fc_nor`, `fc_final_eval`, then `spike_live`, which runs the live-input test above and writes `constants.json` (copy it up one folder, then run `derive_step.py`). `check_model.py` compares `model.py` with them. This order was run from a clean folder and wrote the same `constants.json`, `step` aside. They are research scripts, kept as run.

## How a cycle's inputs are built

`fitting/fc_final_lib.py`, `fc_kf.py`, `fc_poles.py` and `fc_kf2.py` are the authority. In words:

* **Cycle**: one type 227 history record. Its 15-minute forecast is in the type 327 record written with it.
* **Readings**: the type 399 (accepted) and type 428 (rejected) records the pump wrote before the cycle's record, in the pump's record order. Keep one per sensor minute, drop any not more than 60 seconds newer than the last one used, and take them in sensor-time order. A rejected reading counts as the last accepted value again.
* **Steps**: the sensor time since the reading before it, in whole five minutes, at least 1 and at most 60.
* **Insulin**: units delivered between the last cycle and this one, less the profile's units over the same time, plus each bolus's delivered units in the cycle its completion record falls in.
* **Carbs**: the grams on a bolus's request, times delivered units over requested units, in the cycle the bolus completes.
