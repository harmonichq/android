# A model of the pump's own glucose forecast

Control-IQ writes a 30-minute and a 15-minute glucose forecast to the pump's history about every five minutes. This folder holds a model fitted to those records that reproduces them from the readings, insulin and carbs the pump had.

It is a fit to one pump's records, not Tandem's code. It describes what the pump expects. It is not a prediction of glucose and nothing may calculate a dose from it.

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

## Files

* `model.py`: the model in plain Python with no dependencies. This is the reference for a port. Its docstring says what each cycle takes.
* `constants.json`: the fitted values `model.py` reads.
* `fixture.json`: 400 made-up cycles and what `model.py` gives for each. No real reading, dose or time is in it.
* `gen_fixture.py`: writes `fixture.json`.
* `fitting/`: the scripts that fitted the constants from a copy of the phone's history table. They need numpy and scipy (`uv run --with numpy --with scipy python <script>`) and a path to that copy in `rawcycle2.py`, `fc_428.py` and `fc_build.py`. Order, from a folder with no saved results: `rawcycle2`, `fc_build`, `fc_428`, `fc_kf`, `fc_kf2`, `fc_nor`, `fc_final_eval`, then `spike_live`, which runs the live-input test above and writes `constants.json` (copy it up one folder). `check_model.py` compares `model.py` with them. This order was run from a clean folder and wrote the same `constants.json`. They are research scripts, kept as run.

## How a cycle's inputs are built

`fitting/fc_final_lib.py`, `fc_kf.py`, `fc_poles.py` and `fc_kf2.py` are the authority. In words:

* **Cycle**: one type 227 history record. Its 15-minute forecast is in the type 327 record written with it.
* **Readings**: the type 399 (accepted) and type 428 (rejected) records the pump wrote before the cycle's record, in the pump's record order. Keep one per sensor minute, drop any not more than 60 seconds newer than the last one used, and take them in sensor-time order. A rejected reading counts as the last accepted value again.
* **Steps**: the sensor time since the reading before it, in whole five minutes, at least 1 and at most 60.
* **Insulin**: units delivered between the last cycle and this one, less the profile's units over the same time, plus each bolus's delivered units in the cycle its completion record falls in.
* **Carbs**: the grams on a bolus's request, times delivered units over requested units, in the cycle the bolus completes.
