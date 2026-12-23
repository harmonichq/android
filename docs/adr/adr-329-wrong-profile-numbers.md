# ADR 329 — Captures with a wrong profile number are put right, and the changes they made up are removed

Status: accepted, 2026-12-23. Adds to `adr-11-phone-data.md`.

## Context

The captures of the pump's settings from the app's first day name an active profile the pump does not have. The number's high byte is the active segment's index and its low byte is the profile (#65): 2562 is profile 2 in its eleventh segment. New captures have been right since #77, but the stored ones stayed.

The engine compares each capture with the one before. It saw a switch to an unknown profile and a switch back, and kept both as changes made on the pump. A real change of the correction factor fell between two captures there, so it was hidden behind the second. Tuning also left out meals at both points.

## Decision

* **The number is put right only where it is certain.** The number is over 255, no profile in that capture has it, and one has its low byte.
* **Each new capture looks for such captures and puts them right**, in one transaction with the changes. It is not a repair that runs once: a restored backup or a move from the website can bring them again. With none to repair it is one query.
* **A kept change goes when the corrected captures no longer show it, or show another at that time.** The engine records the real one at its next look, with the time of the capture that first shows it.
* **A change that ended because of one that never happened is opened again.** The engine then ends it by its own rule.

`harmonic_data/captures.py` does this.

## Consequences

* A conclusion written on a removed change goes with it. None had one when this was written.
* The real change starts its watch from its own capture, so its days are not lost.
* A number that names no profile either way stays as it is, and settings are still not filled in from it (ADR 323).
