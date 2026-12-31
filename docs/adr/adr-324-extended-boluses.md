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

## Sending and stopping one

Harmonic sends one from the Bolus panel or the watch, by his Deliver alone, and stops one from Now or the watch ([extended-bolus-send.md](../design/extended-bolus-send.md), and the watch's own `docs/design/extended-bolus.md` in harmonichq/garmin). It never suggests one. [ADR 7](adr-7-bolus-requests.md) holds: one id, one bolus.

1. **The message** has the part at once as its total, type 12 (8 standard and 4 extended), the later part in thousandths and its seconds. That is as Tandem's own app sends it, by two captures in PumpX2. Both have no carbs.
2. **With carbs** the type is 13 and the food is the whole dose. No capture shows one, so this follows how an ordinary bolus has them. A pump that does not take it refuses it, and the panel says Not sent.
3. **It is in progress for its part at once only.** The pump may or may not say that it is delivering during the later part, and PumpX2 does not show which. So the later part holds back no other bolus of Harmonic's. A pump that says it is busy still does.
   - For a meal's carbs ([meals.md](../meals.md)), one begun before the meal was saved is no bolus given since, if its part at once was over by then. If that part still went in, it counts, like any other bolus.
4. **Stopped only on the pump's word.** During the later part the last-bolus answer still has the part at once as complete, so that is no proof of a stop. A stop needs a last-bolus answer of type 4, or one that says stopped, or the pump's own "canceled" with the bolus no longer running. The units come from that answer, which has each part by itself: for one of type 4 the part at once is added. Without such an answer none are said. An answer with the bits of both parts (12 or 13) has been seen in no capture. It is no proof of a stop unless it says stopped, and its units are taken as all of the bolus.
5. **Suggestions and Carbs needed wait for the pump's record.** Only its history has what is still to come. From Deliver to the first progress record (280) nothing is worked out. If the pump gave no answer, the wait ends once the phone has every record since and none is of that bolus. The pump is asked for its newest records at each reading, no more often. It always ends with the time asked for.
6. **Up to 8 hours, unchecked.** Tandem gives 8 hours for Control-IQ+, and 2 hours on a Mobi before software 7.9. The app does not read the software. A pump that refuses the time gives nothing.
7. **The pump's separate extended-status question is not used.** PumpX2 has only empty samples of its answer.
8. **A progress record's "asked for now" is taken to be all of the part at once,** a correction included. PumpX2 does not say so. If it leaves the correction out, what is still to come reads that much too small.
9. **The watch sends the later part in hundredths, as it showed it,** and the bolus layer refuses a split the pump does not take. It offers one only to a phone whose state says `features` 2, as an older one would give all of it at once. A message with only half of the split is ignored whole.
10. **What runs is worked out once** (`runningExtended`), for Now and the watch, from the pump's history. One stopped from either is gone from both at once: the bolus layer's log says so before the history does.

No test shows what a real pump does with carbs in one, or answers during the later part. The first real one should be small and watched on the pump's own screen.
