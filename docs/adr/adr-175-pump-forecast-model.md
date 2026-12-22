# ADR 175 — The app calculates the pump's own glucose forecast

2026-12-21. Issue #175.

## Context

Control-IQ decides what to do with basal from a 15-minute and a 30-minute glucose forecast. It writes both to the pump's history about two and a half minutes after each reading, and the pump's records take a typical three more minutes to reach the phone. So the pump's forecast is about five and a half minutes old when the app first has it.

A model fitted to those records reproduces them. On 623 controller cycles it was not fitted on, its 30-minute forecast sat a typical 0.12 mg/dL from the pump's value, with nine in ten within 0.85 and the worst at 3.7 (`docs/research/control-iq-forecast-model`).

## Decision

1. **The app calculates the pump's two forecasts itself**, with that model, in `harmonic-forecast`.
2. **The pump's logged forecast is the standing check.** The app records each calculated forecast beside the pump's value for the same cycle once that arrives. A gap that grows means the pump's behaviour changed and the model needs refitting.
3. **Only a suggestion Connor approves by hand is worked out from it.** `harmonic-forecast` depends on no other module. At this change nothing that suggests or doses depended on it either, and only issue #177's own change could add that. It has: `harmonic-oref` depends on it to work out the boluses it suggests, under [ADR 177](adr-177-forecast-suggestions.md). Neither `harmonic-bolus` nor anything that sends a pump command depends on it, and there is never a dose without his Deliver.
4. **The pump's two forecasts are called what the pump expects**, never where glucose will go. The line ADR 177 carries on from them to two hours is called Harmonic's forecast, since the pump has none past 30 minutes. Agreement with the pump says nothing about agreement with the glucose that follows.
5. **The fitted values are refitted in `docs/research/control-iq-forecast-model`** and copied into the module, never tuned in the module.

## Costs and limits

* The model was fitted on four days of one pump's history and scored on the two after. Connor decided against a separate test on a new week (2026-12-21); point 2 is the check instead.
* No Exercise session and no firmware update is in the data it was fitted on.
* It is least close in the three cycles after the pump rejects a reading (typical 0.69, nine in ten within 2.9). The app learns of a rejection only from the pump's history. With boluses of the last 150 seconds not yet counted and a rejected reading taken for a missing one, one forecast in ten is more than 21 off (`fitting/spike_live.py`).
* The figures may be optimistic: the two scored days were not used to fit the values, but their scores were in view while the model's structure was chosen.
* A model started fresh leaves out insulin and carbs given before its first cycle. The figures are for a model fed at least 90 earlier cycles (about seven and a half hours); `PumpForecast` says in each result whether it is warmed up. Whatever restarts the model must feed it those cycles first.
* It is a fit to one pump's records, not Tandem's code.
* The fitted values and the error figures are derived from Connor's pump history. They are committed under the exception he gave on 2026-12-21, recorded in `docs/HARMONIC.md`'s working rules: fitted parameters and aggregate figures with no reading, dose, time or identifier.
