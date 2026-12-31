# ADR 324 — An extended bolus counts whole, when it was given

Status: accepted. Decided for Connor by his coordinating session on 2026-12-31.

## Context

An extended bolus gives part of its insulin at once and the rest evenly over a time he sets. The pump writes the end of the part at once (type 20) as it writes the end of any bolus. The later part is in other records: its start (59), how much of the whole has been given, about every five minutes (280), and its end (21). Harmonic read only type 20, so it left out the later part everywhere, and could suggest insulin that was already on its way.

## Decisions

1. **One bolus, one row.** The later part is added to the row of its bolus, at the time the bolus began. While it runs the row has what was given so far and no completion. One stopped early has what it gave. One with nothing at once has the row of its type 59 record. The store's tables do not change ([ADR 11](adr-11-phone-data.md)): `extended` is 1 once the later part is in the row, and `completion_t` is when it ended, or up to when it is known.
2. **Insulin counts when it was given.** Insulin on board, the forecast, suggestions and Carbs needed take the pump's pieces of some five minutes. The analysis spreads the later part evenly up to its end.
3. **Suggestions go on while one runs.** What it is still to give comes off what is needed, in full, and takes room under Max on board. The rule can only make a suggestion smaller. Carbs needed counts it only as it goes in, since he can stop it. All of its carbs count from the start.
4. **A piece of the later part is not a new bolus.** It starts no wait and withdraws nothing.
5. **It belongs to the day it began.** Its units are not split at midnight.
6. **Earlier ones are corrected once,** from the pump's records on the phone. Where those are gone, the row keeps the part it has. The pump's code for an extended bolus with `extended` 0 marks it as incomplete, and its meal says nothing of the carb ratio.

## Consequences

- Hours after one has ended, the forecast can be a little higher than when its later part was left out, and a suggestion with it. The model of the pump's forecast rises late after any insulin, and the later part now counts there as every other bolus does. With 10 U, 6 of them over 2 hours, that was 6 mg/dL three hours after the end: 0.05 U of a suggestion at a correction factor of 40, 0.10 U at 20.
- After an outage the pump's newest records come first. Until the bolus's start is on the phone, what it had given counts at its first progress record (280) that is.
- If the pump's record of the end never reaches the phone, the part still to come counts for 12 hours. Suggestions are then too small, not too large.
- If the pump says that it is delivering all through the later part, there are no suggestions until it ends. PumpX2 does not say what the pump answers then.
- The replay of old suggestions (`SuggestionHistory.read`) works from the store's rows, so it has the whole bolus at the time it began.
- Python counted only the part at once. The made-up history that Kotlin is held to it by has no extended bolus.
