# ADR 175 — The app calculates the pump's own glucose forecast

2026-12-21. Issue #175.

## Context

Control-IQ decides what to do with basal from a 15-minute and a 30-minute glucose forecast. It writes both to the pump's history about two and a half minutes after each reading, and the pump's records take a typical three more minutes to reach the phone. So the pump's forecast is about five and a half minutes old when the app first has it.

A model fitted to those records reproduces them. On 623 controller cycles it was not fitted on, its 30-minute forecast sat a typical 0.12 mg/dL from the pump's value, with nine in ten within 0.85 and the worst at 3.7 (`docs/research/control-iq-forecast-model`).

## Decision

1. **The app calculates the pump's two forecasts itself**, with that model, in `harmonic-forecast`.
2. **The pump's logged forecast is the standing check.** The app records each calculated forecast beside the pump's value for the same cycle once that arrives. A gap that grows means the pump's behaviour changed and the model needs refitting.
3. **At this change the forecast is for viewing.** Nothing calculates a dose, a suggestion or a pump command from it. `harmonic-forecast` depends on no other module, and neither `harmonic-oref`, `harmonic-bolus` nor anything that sends a pump command depends on it. Issue #177 proposes that the suggestions Connor approves by hand be worked out from this forecast. That dependency may be added only by #177's own change, with its own decision record and a full-depth review, and never a dose without his Deliver.
4. **It is called what the pump expects**, never where glucose will go. Agreement with the pump says nothing about agreement with the glucose that follows.
5. **The fitted values are refitted in `docs/research/control-iq-forecast-model`** and copied into the module, never tuned in the module.

## Costs and limits

* The model was fitted on four days of one pump's history and scored on the two after. Connor decided against a separate test on a new week (2026-12-21); point 2 is the check instead.
* No Exercise session and no firmware update is in the data it was fitted on.
* It is least close in the three cycles after the pump rejects a reading (typical 0.69, nine in ten within 2.9). The app learns of a rejection only from the pump's history; a rejected reading taken for a missing one puts one forecast in ten more than 21 off.
* It is a fit to one pump's records, not Tandem's code.
