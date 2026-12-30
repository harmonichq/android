# ADR 427 — Candy, and what he logs in his food diary

Status: accepted. Connor locked the design on 2026-12-29 ([design/candy.md](../design/candy.md)).

## Context

Connor treats a low with candy and wants to log it once: carbs in Harmonic, food in SparkyFitness. The log must be quick on the watch and must count even when his server cannot be reached.

## Decisions

1. **Harmonic's carb log is written first, and SparkyFitness after it.** A waiting list on the phone holds each entry until SparkyFitness says it has it. The other order would make a low's log wait for a server.
2. **The phone writes to SparkyFitness for both devices.** The watch only says which candy and how many. The key stays on the phone.
3. **An entry's id comes from the log's request.** SparkyFitness takes a repeated id as the same entry, so the phone tries again without asking what is there.
4. **The watch sends grams as well as the count, and Harmonic logs those grams.** What he saw on the button is what is logged, also when the phone's list has changed since. An older watch app sends grams alone and works as before.
5. **A candy keeps its own name and figures on the phone.** Correcting one does not touch a food in SparkyFitness that other entries use. Each entry carries the figures as they were when he logged it.
6. **Harmonic keeps whole grams and the diary keeps the exact figures.** The two can differ by less than half a gram. Connor was shown this before he locked it.

## Consequences

- If the app is killed between the two writes, the diary lacks that entry. The other order could lose the carbs, which is worse.
- Changing or removing carbs on Day leaves the diary as it was. He changes it in SparkyFitness.
