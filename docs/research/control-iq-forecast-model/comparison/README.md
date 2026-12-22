# Comparison scripts

The scripts behind `docs/research/forecast-comparison-results.md`: Harmonic's forecast line, oref0, Loop and several sizing rules, scored on Connor's history. They are research scripts, kept as run on 2026-12-21, one statement to a line in places. Each opens with what it measures. They print aggregates.

They predate the trend fade (issue #207) and oref0's removal from the app (issue #190). `ext.py` carries its own copy of the step rule with no fade, so the figures they print are for the line as it was.

## Running one

Copy this folder's scripts and `../fitting/`'s into one working folder: they read each other by file name and read the saved results the fitting scripts write there (`fc_nor.pkl` and others). Then:

```
HARMONIC_DATA=<data folder> uv run --with numpy --with scipy python <script>.py
```

The data folder is read, never written, apart from `loop-run/`. It holds:

* `new/harmonic.sqlite`: a copy of the engine's store (readings, boluses, basal, carbs, profile).
* `new/pumpdata_historylog`: a copy of the phone's pump history table (`score.py` and what builds on it).
* `new/runs.jsonl`: the phone's suggestions record (`manual.py`).
* `oref-smb.jsonl`, `oref-julaug.jsonl`: oref0 replayed over November and December, and over July and August. **These cannot be rebuilt from `main`**: oref0 and its replay test left the app with issue #190. Check out the commit before that removal to make them again.
* `loop-run/`: Loop's inputs and answers (`loopfeed.py` writes the inputs, `looprun` the answers).

None of that data is in the repository.

## What is here

* **The pump's forecasts and oref0's lines against later readings**: `score.py`.
* **The model past 30 minutes, and with the pump's own response fed back in**: `ext.py`, `loop.py`, `takeback.py`, `unit.py`.
* **The 51-day inputs every later script reads** (`store2.pkl`, `store51.pkl`): `store2.py`, `store51.py`.
* **Sizing rules for a suggested bolus**: `cand.py`, `boot.py`, `grid.py`, `grid2.py`, `gate.py`, `gapcmp.py`, `split.py`, `manual.py` (against his own corrections), `plateau.py` (flat and high after a meal), `lows.py`.
* **Insulin's effect read from outcomes (the correction-factor check)**: `isf.py`.
* **Carbs on board from the pump's insulin curve**: `cob.py`, `cobfc.py`, `cobfit.py`.
* **Rescue carbs he logged**: `rescue.py`.
* **Loop**: `rc.py` and `rc2.py` try Loop's retrospective correction on Harmonic's line. `loopfeed.py` writes one Loop input per reading, `looprun/` is a small Swift program that runs Loop's own algorithm over them, and `score3.py` scores oref0, Harmonic's rule and Loop on the same readings. `looprun/Package.swift` expects Loop's public LoopAlgorithm package (MIT, commit 14bb5e1) checked out at `../loop-src/LoopAlgorithm`; it is not copied here.

Run on 2026-12-22 from this folder's copies, with the data folder given as above: `score.py`, `isf.py` and `rescue.py`, which printed the figures in the results page. The rest were not rerun after the move.
