# ADR 11 — Harmonic's data on the phone: the engine writes its own store

2026-12-17. Issue #11 (A9). The engine already runs in the app through Chaquopy (issue #10, `docs/phone-engine.md`).

Since the amendment of 2026-12-24, at the end, Kotlin writes the store, and the website's history can no longer be moved in.

## Decision

The phone keeps Harmonic's data in the engine's own SQLite store, `files/harmonic/harmonic.sqlite`, and only the engine's own Python writes it: `Store.upsert_*` for pump history and Dexcom readings, `Store.upsert_carb_entry` for logged carbs. The module is `:harmonic-data` (`com.harmonichq.data.HarmonicData`). The screens that compute with the engine read `HarmonicData.storeFile`.

The other way, mapping ControlX2's Room history into the store's tables from Kotlin, was turned down. It would be a second copy of the store's rules: `seqNum` keys, the pump's wall clock and `TIMEZONE_NAME`, a basal delivery's length from the gap to the next one capped at 10 minutes, the 0xFFFF "no rate" value, the bolus join on `bolusId`, carbs and carb ratio only on doses with carbs, and the revision counters every result is keyed by. Each of those has broken once on the website. One copy, the engine's, keeps both apps in step.

## How the pump's history gets in

The website reads Tandem Source events through tconnectsync; `ciq_autotune.tandemsource_map.events_to_rows` picks each event by its class name (`LidBasalDelivery`) and reads raw fields (`commandedRate`). The phone has the same pump events from Bluetooth, in ControlX2's history log, parsed by pumpX2 under other names. `PumpEvents.kt` renames each event and field to tconnectsync's and nothing more; `harmonic_data.feed` builds objects of those names and hands them to `events_to_rows`. A pump event has the same `seqNum` on both feeds, so the website's rows and the phone's land on the same keys.

The two parsers read the same 26-byte record in two layouts. Tandem Source keeps each 4-byte word from byte 10 on in reverse order, so tconnectsync's big-endian field at 16 is pumpX2's little-endian field at 14. Every field the engine reads lines up under that rule. pumpX2 does not read Exercise's planned minutes; `PumpEvents` reads them from bytes 20–21. Floats go across as the exact double of the pump's 32-bit value, as tconnectsync reads them.

Times: Python on Android has no zone database, so `zoneinfo` cannot load the pump's zone there, and the engine's `normalize_time` fails on any time tagged with a zone. The app therefore hands the engine only the pump's wall clock, which it stores as given, and works out every zone question with Android's own zone data (`PumpClock`):

- A pump event's `pumpTimeSec` is the pump's wall clock, moved onto the phone's clock since #86 (`docs/adr/adr-86-pump-clock.md`). It reaches `events_to_rows` as an arrow-like time: the wall clock for the row, and the instant (from `PumpClock`) for a basal delivery's length, so a delivery across a clock change still lasts five minutes.
- Dexcom's readings and logged carbs are instants; the app turns them into the wall clock in the pump's zone first.
- The phone's zone stands in for `TIMEZONE_NAME`.

The phone's readings (Dexcom's, or the pump's own as they arrive) go in through `upsert_cgm` wherever the pump's history has no reading of the same moment, and a pump reading replaces the phone's copy of it (amended 2026-12-17 and 2026-12-22, below).

`HarmonicData.start`, called from `CommService`, writes both every five minutes. Pump history is written a week at a time, each week with the day before it, so a delivery's length is never cut at a week's edge. The bolus requests of one day more go with it, so a bolus always meets its request (#170). Boluses that lost theirs before that get them back once, from the pump history on the phone, after the first sync that reads all of it. A bolus the pump recorded no settings on, as one sent from the app, gets those of the pump's profile (`adr-323-filled-settings.md`). Each pass writes every record ControlX2 stored since the pass before, whatever its pump time (amended 2026-12-17, below). The parts of a pass (pump history, then Dexcom's readings, then the pump's settings) do not depend on each other: one that fails is logged and tried again at the next pass (#183).

## The pump's settings (issue #58)

The website's fetch also captured the pump's settings every hour: Tandem Source's `settings.details` (every profile with its segments, which profile is active, and the Control-IQ sleep schedules), parsed by the engine's `parse_pump_settings` into a `profile_settings` capture. The engine finds a change the person made on the pump by comparing consecutive captures, so Insights watches a change only when captures exist on both sides of it.

The phone reads the same values from the pump over Bluetooth (`PumpSettingsDetails`, through the Tandem Source upload's read-only allowlist), builds the same shape in the pump's own units, and hands it to the same parser and capture write (`feed.record_settings`). It captures every hour, and at the next five-minute pass after ControlX2 stores a profile or sleep-schedule change record from the pump's history. The phone writes every table the website's fetch wrote; a test names them from the engine's own list.

## Moving the website's history

`harmonic_data.move.move_history` copies the website's export (a `sqlite3 .backup` of its database) into the phone's store, table by table, after the engine's own `Store.open` brings a private copy of the export to the phone engine's schema.

- Moved: every table the engine keeps: pump history, readings, settings captures, carbs and prompt answers, and every decision (Plan, Focus, Trial follow-ups, guidance, pattern reviews). Insights on the phone only matches the website with the decisions too.
- Left on the website: the Tandem Source password (its key stays on the server), the website's fetch status, the two revision counters (the phone keeps its own and advances them), and any table this app's engine does not know.
- Pump history, readings and settings captures merge by key; where both hold a key, the phone's row stays, except that a pump reading from the website replaces a phone reading at the same time (#201). Every other table must hold nothing on the phone that the website lacks, or the move refuses and writes nothing. A column the phone's engine does not know also refuses: update the app first.
- The check, printed per table: website rows, phone rows before and after, website keys missing on the phone, rows doubled, and keys where the phone kept its own row. It passes when nothing is missing or doubled. Running the move again copies nothing and prints the same check.

`compare_with_website` answers the system spec's A9 question, whether the phone's own feed gives what the website's does: it runs the phone's pump history through the engine into a store in memory and compares it with the export, key by key and column by column, for the days the phone holds. It writes nothing.

## Costs

- The app now carries Python and the engine: about 23 MB for arm64 (measured in `docs/phone-engine.md`). Python is packaged for arm64-v8a and x86_64 only, which covers the S22 and the Mac's emulators.
- The build fetches the pinned engine from GitHub (`gradle/harmonic-engine.gradle`, shared with the engine test) and needs `git`.

## Amendment 2026-12-17 (issue #57): one CGM line, and every record however late

Day for 16 Dec on Connor's S22 showed a full CGM line until about 9 AM, then scattered single readings. Nothing was missing from the store. Two things were wrong.

**Two clocks, one sensor.** The pump and Dexcom Share stamp each sensor reading on their own clocks, and on his phone Dexcom's time is about three minutes after the pump's. The engine treats readings less than two minutes apart as one slot. So each Dexcom reading fell into the slot of the pump's next reading, holding the value before it. Where the two values differed, the engine withheld the slot (ADR 519 in harmonic). The decision above assumed the two copies land seconds apart, and they do not.

- The store keeps the pump's readings, as Tandem Source and the website have them. Dexcom's readings are written only past the pump's newest reading, as kind `Dexcom`. A Dexcom reading less than four minutes after the pump's newest is taken as the same reading.
- When pump history reaches a stretch Dexcom filled, the pump's readings replace Dexcom's there.
- The engine has no write that removes readings. `harmonic_data.feed` deletes through the store's own write transaction and revision, so the answers that read them are computed again.
- Once, on the first pass after the update, the Dexcom readings already stored are taken out and written again under this rule.

**Late records.** Each pass used to start a day before the newest pump time it had stored. After a disconnect, ControlX2's fetcher stores the newest records first and the older ones after them. So any record that arrived more than a day older than the newest was never written. Each pass now writes every record ControlX2 stored since the last pass, by the time ControlX2 stored it, each with the day before it.

**ControlX2's fetcher** (`HistoryLogFetcher`) now fetches:

- every record since its newest one, however long the pump was away (before, only the newest 5,000);
- every hole in its last 5,000 records, which an interrupted fetch leaves below the newest;
- back to the website export's newest record, until ControlX2 holds it, so the first passes after a move fill the gap since the export.

## Amendment 2026-12-22 (issue #194): the phone's readings fill every stretch the pump has none for

Day and Overview had gaps where the phone held readings. Under the amendment above, the pump was taken to cover everything before its newest reading, so the phone's readings there were deleted and refused. A pass also asked the phone only for readings from 30 minutes before the newest one already handed over, so an older one that arrived late was never sent. This replaces the amendment above where they differ.

**Which readings give way.** A phone reading is the pump's own when the pump has a reading less than 4 minutes before it or less than 2 minutes after it. It is then left out, or deleted when the pump's comes later. Every other phone reading stays. A pump reading with no number (HIGH, LOW) counts.

- 4 minutes back: Dexcom can stamp a reading about 3 minutes after the pump does. So this finds the pump's copy, and not the reading before it.
- 2 minutes forward: the engine shows no value for differing readings less than 2 minutes apart. So this keeps a phone reading out of the pump's next one.
- Each write of pump history compares every phone reading in the store with every pump reading in it, because the move from the website stores pump readings without that write.

**What is handed over.** The phone numbers each reading as it stores it, always rising, and a better copy gets a new number. A pass hands over the readings numbered after a mark, and saves the next mark only after the engine took them. A reading timed after the phone's clock is held back, and the mark waits before it, so the readings after it are handed over again until its time comes. The first pass after the update hands over every reading the phone holds. So does a pass whose mark is higher than any number the phone's database gave out, as when Android deletes a damaged database. The mark stays on the phone, as that database does, so a new phone has none and hands over everything (amended by #187, [ADR 187](adr-187-backup.md)).

**A better copy.** The sensor's copy replaces Dexcom Share's on the phone, under its own time. So each reading handed over also deletes the store's other phone readings less than 150 seconds from it, the phone's own rule for one reading (151 in the store, whose times are whole seconds). This happens for a reading already stored too, because the app can stop between the write and the delete.

Only the phone's readings are ever deleted.

Accepted:

- At the end of a stretch the pump missed, a phone reading less than 2 minutes before the pump's next one is left out. When the phone's time is more than a minute early, so is the first reading after the pump's last one.
- After a westward change of time zone, or clocks going back, the later hour's phone readings replace the earlier hour's in the store. A phone reading of the later hour is also left out where the pump has one of the earlier hour.
- The mark starts over only when it is higher than every number the phone's database gave out. If that database starts again and holds more readings than that before the next pass that works, the ones numbered up to the mark are not handed over. A pass runs as the service starts and every five minutes. A restore no longer causes this (#187).
- The one-time step of #57 now removes only rows of the phone's kind. Dexcom's readings stored as the pump's kind before #57 stay, on an install that has not run that step yet.
- A reading handed over by the first pass that was taken in another time zone goes in at this zone's time, where the pump has none.

## Amendment 2026-12-23 (issue #230): the app reads the store through Python's SQLite too

Python carries its own copy of SQLite, and Android has another. Two copies in one process do not see each other's locks. On an emulator, reads through Android's beside Python's writes crashed the app; on the Mac, such a read found a sound file damaged, and Android's default is to delete a file it finds damaged. The evidence is in `docs/design/native-engine.md`, section 4.

- Every read of the live store by the app's Kotlin goes through `StoreReads`, which asks `harmonic_data.rows`. Nothing opens the live store with Android's `SQLiteDatabase`.
- One read sees the store at one moment. Before, each of its queries saw the store as it was at that query.
- A read that fails throws, and its callers treat it as they did a store that could not be read. A suggestion's read that takes over ten seconds counts as failed too: no suggestion.
- Turned down: keeping Android's SQLite with a handler that does not delete, which saves the file and not the app from the crash; and one lock around both, which would hold a suggestion for as long as an analysis runs.

## Amendment 2026-12-24 (issue #230): Kotlin writes the store

The decision above had the engine's Python write the store, so that its rules had one copy. The analysis is Kotlin's now, and Python is on its way out (`docs/design/native-engine.md`), so the rules move with it. `StoreWriter` writes every row, checked row by row against Python (section 6 there). The file, its tables and its version stay as they are, so the previous build can still open it.

- **One copy of SQLite at a time.** `LiveStore` is the only place that opens the live store. It is Python's until Python hands it over, and Android's from then on. Reads that are open through Python are waited for as it changes hands. This replaces the amendment above.
- **The hand-over** happens at the first write after the update. Python brings the store up to date, copies it to `files/harmonic/before-kotlin.sqlite` and checks the copy. Until that has worked Kotlin writes nothing, the app reads through Python as before, and each write tries again. So a full disk holds up new readings, boluses and logged carbs, and loses none of what the pump and the phone keep.
- **A mark** in the `harmonic-data` preferences says that it is done. The preferences go to a new phone with the store, so the two agree there. A phone with no history yet has no hand-over.
- **If the hand-over keeps failing**, the log says so each time (`Python could not hand the history over`). It says when it worked too (`Python handed the history over`), with the size of the copy. Now, bolusing and the pump work as before. Suggested boluses stop, as they do whenever new pump history cannot be stored. Logging carbs says that it failed. An answer to Day's question, and Snooze, Restore, Done and End Trial in Insights, say "Couldn't save", and what was tapped stays as it was. Day, Overview and Insights stay at the last data stored. Once it works, everything the pump and the phone recorded meanwhile is stored. Only the hourly copies of the pump's settings from that time are missing.
- **The copy is only for a damaged file.** Putting it back loses the carbs, answers and decisions entered since, and the copies of the pump's settings. The pump's history and the readings that the phone still holds are stored again. The app does not do it by itself. The steps are below.
- **The website's history can no longer be moved in.** `MoveHistoryActivity`, `moveHistory` and `compareWithWebsite` are gone, and ControlX2's fetcher no longer reaches back to the export's newest record. An older build can still do it.

**Putting the copy back.** Tried on 2026-12-24 on an Android 14 emulator, with a made-up history that Kotlin had written to. It needs a debug build on the phone and the phone on `adb`. Use `adb -s <serial>` where more than one device is there.

**Never uninstall the app for this.** That deletes the history and the copy, and there is no backup. The debug build must be signed with the same key as the app on the phone, and goes over it with `adb install -r`. If Android refuses it (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), stop: the build has another key.

Each step is one command:

1. Stop the app, so that nothing has the file open. It stays stopped until it is opened again.
```bash
adb shell am force-stop com.harmonichq.android
```
2. Check that the copy is there.
```bash
adb shell run-as com.harmonichq.android ls -l files/harmonic
```
3. Keep the damaged history beside it. `-wal` holds its last writes, and may not be there.
```bash
adb shell "run-as com.harmonichq.android sh -c 'cd files/harmonic && for e in \"\" -wal -shm; do [ -e harmonic.sqlite\$e ] && mv harmonic.sqlite\$e damaged.sqlite\$e; done; ls'"
```
4. Put the copy in its place. The copy itself stays.
```bash
adb shell run-as com.harmonichq.android cp files/harmonic/before-kotlin.sqlite files/harmonic/harmonic.sqlite
```
5. Take out the marks of what was stored, so that the pump's history, the readings since and the pump's settings go in again, and the kept answers, which can be of the damaged history.
```bash
adb shell "run-as com.harmonichq.android sh -c 'rm -rf cache/harmonic-answers shared_prefs/harmonic-glucose-mark.xml && sed -i -e /pumpAddedThroughMs/d -e /settingsCapturedAtMs/d -e /settingsChangeSeq/d shared_prefs/harmonic-data.xml'"
```
6. Clear the log, then open the app, with the pump connected.
```bash
adb logcat -c
```
7. Do not act on a suggestion until this prints a line: the copy can have older pump settings than the pump.
```bash
adb logcat -d | grep "HarmonicData: pump settings,"
```

- Turned down: a hand-over as the app starts, which would hold up its first screen for as long as Python takes; and reading through Python for good, which would keep Python in the app.
