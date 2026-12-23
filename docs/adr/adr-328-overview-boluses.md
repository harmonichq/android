# ADR 328 — Overview counts a bolus sent from the app as Food or Correction, and as Standard

Status: accepted, 2026-12-23. Adds to `adr-11-engine-answers.md`.

## Context

The pump marks every bolus sent to it over Bluetooth as one whose calculated size was changed. It calculated no size for it, so the mark says nothing. The engine's insulin summary counts every marked bolus as Override. It also has no delivery method for a bolus sent over Bluetooth. So Override grew as more boluses came from the app, and Food, Correction and Standard shrank. Day does not read the mark.

## Decision

* A bolus sent over Bluetooth is split into Food and Correction as Day splits it, by the engine's own rule.
* It counts as Standard under Delivery method. The app sends no other kind.
* Override keeps the boluses whose calculated size was changed on the pump.
* `harmonic_data/app_boluses.py` changes the engine's two rules as it loads, as `lows.py` does. The engine is pinned and is not edited here.

Suggested boluses have no row of their own on Overview, though Day has one (#99). That is a question for the screen's design.

## Consequences

* A size changed in the app before the bolus is sent does not show as an Override. The pump keeps no record of the app's own calculation.
* Boluses sent from Tandem's phone app carry the same mark, and are counted the same way.
* The answer is kept under a new name, so one saved before is not shown as current.
