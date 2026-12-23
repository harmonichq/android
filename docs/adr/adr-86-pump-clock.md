# ADR 86 — One pump clock: every pump time corrected for the pump's drift

2026-12-17. Issue #86, after #85 corrected the pump's clock for oref0 alone. The advisor no longer reads the store's times, and what Now and the watch show keeps its moment when the phone's zone changes: see `adr-181-advisor-instants.md`.

## Context

The pump dates everything by its own wall clock, and that clock drifts. On 2026-12-17 Connor's ran 2.5 minutes slow: a bolus delivered at 17:19 was dated 17:17. Dexcom's readings and the phone's own events (carbs he logs, the settings captures) are on the phone's clock, so the pump's events sat minutes off from them on Day, Overview and Insights, on Now and on the watch.

## Decision

One `PumpClock`, in the plain Kotlin module `:harmonic-clock`, moves every pump time onto the phone's clock. `HarmonicData.pumpClock(context)` gives the app's one clock, and every part of the app that reads a pump time reads it through that clock:

- The store: `PumpEvents` writes each event's time, and a CGM reading's own time, on the phone's clock. Day, Overview, Insights and the engine's inputs read the store as written.
- Now: the last bolus, the recent boluses and the sensor's end.
- The watch: every bolus time it is sent.
- oref0: the pump's last bolus. It reads the store as written; its private copy of the clock (#85) is gone.

The correction happens when the store writes a row, with the drift measured at that time, not when each reader reads it. The engine reads the store directly, so a correction at read time would have to be made again in Python for every screen.

**Measuring.** `CommService` asks the pump for its clock at every five-minute refresh, and oref0 still asks at each reading. Each answer is measured on arrival against the phone's clock (`HarmonicData.pumpClockRead`). Only fresh replies reach that point; cached ones take another path.

**A row is always moved the same way.** The clock keeps each drift it found from the pump time it found it at, and moves a time by the drift found last before it. A later measurement moves only what the pump dates after it. This matters because the store writes the last day again at every sync, and keeps the pump's readings by their time: a reading moved differently the second time would be stored twice. A new drift is kept only when it differs from the last by 10 seconds or more. Bluetooth's delay and the pump's whole seconds wobble each measurement by a second or two.

**Rows already in the store stay as written**, on the pump's clock. They are never moved, and no correction is guessed for them: the drift at their time was never measured. Times the pump gives before the first measurement are taken as given, so the day before this change reaches the store unmoved too. oref0 looks back 12 hours, so its inputs are on the phone's clock 12 hours after the first measurement. The pump's last bolus, the one #85 was about, is corrected from the first measurement on.

**With no recent measurement**, the last drift still holds: it moves seconds a day. With none ever, times are taken as the pump gives them. oref0 keeps #85's rule and is not asked unless the clock was measured within the hour.

**When Connor sets the pump's clock**, the next measurement finds the new drift. Times the pump dates from the new time on follow it.

## Not changed: the Tandem Source upload

The upload sends Tandem the pump's own records and the pump's own clock, unmoved. Tandem's uploader does the same: each record carries the pump's local time, and the upload carries the pump's clock (`pumpDateTime`) beside the computer's (`browserTimeUtc`). Tandem works out each event's real time itself (`estimatedDateTime`, whose offset from the pump's time varies record by record). Moving the times before upload would correct the drift twice. Evidence: `tandem-upload-discovery/docs/ledger.md`, entries A1, U3 and U7.

## Consequences

- `pumpTimeSec` in a pump record now means the pump's time on the phone's clock, still as seconds since 2008 on the wall clock.
- `compareWithWebsite` compares the phone's history unmoved, because the website's history is on the pump's own clock.
- Moving the website's history into the store (`moveHistory`) writes it as Tandem Source gives it, on the pump's clock, like the rest of the store's history before this change.
