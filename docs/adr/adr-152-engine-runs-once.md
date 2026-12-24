# ADR 152 — The engine calculates once, and only on screen

Status: accepted, 2026-12-21. Since #230 Kotlin works out all of Day from the store whenever it is shown, in a fraction of a second. So point 3 and "What a finished day's record says" no longer apply: no day is kept, and there is no fill. Day's reads take no turn. They are asked for while Harmonic is on screen, and one that has started ends off screen. The basal analyses of points 4 and 5 are Kotlin's too and cost little, so basal is one of Overview's light pieces (point 6): it counts today's readings, and nothing about it is kept by the finished days. Overview starts only on screen, and like Day's reads it ends off screen once started, so nothing is stopped partway as in point 2. Insights is Kotlin's too, and so is looking for changed settings to watch. It is worked out as often as before (`FinishedDays` in place of the digests of points 4, 5 and 7), and kept in the app's cache. Point 1 holds in Kotlin's writer, `StoreWriter`. Amends `adr-11-engine-answers.md` points 3, 4, 6 and 8, and replaces `adr-104-day-kept-by-rows.md` points 2, 3 and 5.

## Decision

1. **A sync writes only rows that differ from the stored ones** (`harmonic_data/feed.py`). A sync can hand over rows already stored: the day of pump history before its new records, and phone readings whose last write failed or that come after one held back for its future time (#194). The engine's upserts advance the store's revision for those too, so they are left out before the upsert. A sync that brings nothing new leaves the store and `HarmonicData.writes` alone.
2. **Nothing is calculated off screen.** `Turns` starts no piece while Harmonic is off screen. `harmonic_data/stopping.py` stops the running one by raising `Stopped` in its thread. Its piece goes back to its turn and the caller sees only a later answer. A calculation reads, and saves its answer in one transaction at the end, so a stopped one leaves nothing behind. Insights' read and the fill go on from the part they were in.
3. **A finished day is worked out ahead and kept.** A day is finished when the store holds data for a later one. Its record is kept by a digest of the finished rows it read (`harmonic_data/kept.py`): today's readings leave it current, a change to a row it read does not. It reads three days either side, so it is also worked out again as each of the next three days finishes, and then stays. `answers.Fill` works out every one that is missing, newest first, in the last turn (with Day open, before the other tabs' pieces), on one shared read of the history. The days either side of the open one are held ahead of a swipe.
4. **Insights and the basal analyses are worked out once a day**, and again when a finished day, a pump setting, a prompt's answer or today's logged carbs change (#310). Insights is also read again after a follow-up write. They are kept by a digest of all the finished days.
5. **What is kept says which answers and carbs the engine left out.** The engine leaves out a prompt's answer or a carb entry given after its newest reading, and counts it from the next one. A digest names the answers left out, and for the analyses over many days the carb entries too, so the record is older once a reading has passed them. A false low counts at once; naming it too costs one more calculation with the same result.
6. **What reads today is calculated for the tab that shows it.** Overview's light pieces and today's day are older after every reading. They are computed only while their tab is open, or when nothing is held. Day's frame follows every write, because every tab shows whether Day has a question.
7. **The digests come from one digest per date**, kept in the same file and tied to the store's revision. A write names the dates it changed. After a write that did not (or a crash between the two files), the revisions differ and every date is read again.
8. **The engine's repeated scans of a whole history are searches** (`harmonic_data/fast_scans.py`). Each replacement finds the same rows and hands them to the engine's own function, so the engine still decides every answer. The engine stays pinned and unmodified; the faster scans belong in it (harmonichq/harmonic), and this file goes once they are there.

## What a finished day's record says

The engine's answer for a finished day was compared at 16 later moments for 24 days of made-up history. It differs in two ways only, and both are kept right:

* **Yesterday's rest window settles by about 08:00 this morning.** So yesterday's record also reads this morning, three hours at a time until noon.
* **On one date the engine's findings are cut short.** They reach back exactly 30 days from the newest reading. The date that window starts inside shows part of its findings for that day, and all of them again the day after. A record made before that day is kept, so the phone shows the whole day's findings where the engine would show part. A record first made on that day is made again the next day.

`test_engine_runs_once.py` compares every other answer with the engine's own, worked out in a separate process without the phone's shortcuts.

## Costs and limits

* The basal analyses and Insights do not count today's readings until the day is finished, unless they are worked out during it.
* A Snooze or Done on a card whose suggestion today's readings have since changed is refused, as the engine requires. Insights is then read again and shows the present suggestion. With a read a day this happens more often than with a read every five minutes.
* The hourly capture of the pump's settings is a new row, so Overview's light pieces and today are calculated again after it while their tab is open. Finished days, Insights and the basal analyses are not.
* Overview's light pieces are still calculated after each new reading while Overview is open.
* The digests' windows mirror the pinned engine's reads, as in ADR 104. An engine update that widens a read needs them widened.
* A stopped basal analysis starts from the beginning on the next visit, so visits all shorter than it takes never finish it. Insights and the fill go on from where they were.
* A Snooze or Done is finished after he leaves, as it is a write he made.
* `Stopped` arrives between two Python steps, only while the calculation's own thread is calculating. One long SQLite read ends first.
