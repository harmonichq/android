# ADR 330 — A bolus sent from the app is stored with the food and correction parts the app worked out

Status: accepted, 2026-12-23. Adds to `adr-11-phone-data.md` and `adr-323-filled-settings.md`.

## Context

The app tells the pump that all of a bolus with carbs is food, and gives neither part for one without carbs. The pump's record says the same. The engine reads the two parts for four things: which setting a low after the bolus speaks to, whether a correction was stacked, whether the size was changed from the one worked out, and how Day and Overview count its units.

## Decision

1. **The message to the pump stays as it is.** The phone puts the parts into its own store (`harmonic_data/parts.py`), only on a bolus sent over Bluetooth that is all food or has neither part. Another app's bolus with parts of its own keeps them.
2. **They come from what the phone already writes down when it sends one:** the panel's quote and a suggestion's size in the suggestions' record, and the pre-boluses' record. A bolus from the watch's panel is now written down there too, with the quote the phone last gave the watch for those carbs. The request log keeps its format, so an older app can still read it. The records and the bolus are paired by dose, carbs and time, within three minutes, as Day pairs them.
3. **The parts make the size worked out, not the size sent.** Food is what the carbs needed, up to that size, and correction is the rest. So a dose he changed shows as changed, and by how much. A correction that took off from the food leaves food alone.
4. **A pre-bolus's units below the pump's target are food**, as they are insulin for the meal. Its Finish has that much less food. So are those of a suggestion delivered while it was pending (#399).
5. **With nothing written down, the size sent is split.** Without carbs it is all correction. With carbs, food is the carbs over the carb ratio stored on the bolus (ADR 323). Without that ratio the bolus stays as the pump has it until the ratio is known.
6. **Kept in a table beside the engine's**, `app_parts`, and put back at each sync before the boluses are written, so nothing is worked out again for them. Past boluses get theirs once, in the pass that fills in their settings, which runs again for it.

## Not chosen

* **A longer line in the request log.** An app without this change could not read it, and would send no bolus until it was updated again. What it would add is written down already.

## Consequences

* A bolus sent from the watch before this, or after the phone's app restarted since its quote, has nothing written down but a pre-bolus's line. It is split by its carb ratio, and a size he changed does not show as changed. The watch does not say whether Correction was off when he also changed the size, so it is taken as on.
* On Overview and Day, some of a pre-bolus moves from Correction to Food, and the correction in a meal bolus from Food to Correction. Overview's Override still counts only sizes changed on the pump (ADR 328).
* A bolus he typed where the app worked out none has neither part, and counts as a Correction.
