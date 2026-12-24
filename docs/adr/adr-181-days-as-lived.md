# ADR 181 — Day keeps each reading by its moment, and draws a day in the order it was lived

Status: accepted, 2026-12-23. Adds to `adr-11-phone-data.md` and `adr-181-advisor-instants.md`, whose "Not chosen" left this open. Neither the engine's tables nor what suggests a dose changes. Since #230 Kotlin draws every day and the date picker, by the same rules and with the same answers (`harmonic-analysis`'s `day`); the engine still gives the findings.

## Context

The engine's store keys a glucose reading by the phone's wall clock. After a move west, or when clocks go back, the same times come round again and the later readings write over the earlier or remove them as copies. A move east leaves hours that never were, which Day drew as missing glucose. Connor chose the local time he lived each day in, drawn in the order he lived it.

## Decision

1. **Tables beside the engine's, in the same file** (`harmonic_data/lived.py`): each reading by its moment, the moment of each pump record and logged carb, when the phone's offset from UTC changed, and which of the engine's times were given a reading of known moment. A pump reading is known by its sequence number, so two with the same pump time and value stay two. They are written after the engine's own rows, by the same feeds. A reading's copies are told apart by the same rules, in moments.
2. **The engine's tables are written as before.** The engine is pinned and cannot hold two readings at one wall-clock time. So its findings, totals, tuning and date picker still work from what those tables hold, repeated hours included.
3. **Only a day the clock changed on is served from the new tables.** Every other day is the engine's answer, untouched, and is not worked out again after the update.
4. **The day is served as stretches**, each a run of the wall clock, and each item names its stretch. The chart lays them end to end (`DayAxis`). Where a move crossed midnight, a day has only the hours lived on it, and the line breaks where the other day came between.
5. **No zone is guessed.** A reading or record from before the phone kept its offsets gets no moment. On a day the clock changed it is drawn at its stored time, in the first stretch that has it.
6. **For drawing only.** `PumpClock.moments` never refuses a time, so nothing that counts insulin may read these tables. One exception (#323): when the phone's offset changed is also read to leave a bolus's settings empty near a clock that went back, never to work a value out (`adr-323-filled-settings.md`).

## Not chosen

* **Changing the key of the engine's table.** Every engine read would change with it, tuning included.
* **Keeping the 24-hour chart.** Two lines share the repeated hours, and the skipped ones look like missing glucose.

## Costs and limits

* Readings overwritten before this update cannot come back. On the day of the update itself, readings the phone stored before it can still be overwritten by a move later that day, except those the pump hands over again.
* A move counts from when the phone was next seen in the new zone, normally within five minutes. Daylight saving counts from its own moment. If the phone was off for over an hour across that moment and he later travels, the change then counts from when the phone was next seen.
* A move made before the phone has once measured the pump's clock, with its own clock right, is not kept: that day is drawn as before this change.
* A zone the phone was in only while the app was not running is never seen.
* A finding in a repeated hour goes with the bolus of its minute, or with the later pass when it has none.
* When the pump has no sensor signal while its clock is set back, readings it fills in afterwards can have two possible moments. The later is taken, so some of that gap can stay empty.
* In a repeated hour, a manual bolus of the same size and time as a suggested one or a pre-bolus also gets its name, as before.
* The date picker's small line on such a day is still the engine's.
* About 700 small rows a day are added to the store.
