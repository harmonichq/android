# ADR 179 — A pump history file that cannot be opened

Status: accepted, 2026-12-21.

## Context

ControlX2's pump history is one Room database. Room opens its file at the first query, so a failure to open it was thrown at whoever asked first: a live query on the main thread, or a job in the pump service. Neither caught it, so the process ended, at every start. With a newer version's file, a failed upgrade or a file the phone could not open, the phone could not hold a pump connection or send a bolus. A damaged file did not crash: Android deleted it without a word.

History is a record. Nothing in front of a bolus reads it, and the pump can be asked for it again.

## Decision

1. **The guard is where the file is opened** (`HistoryFile`, Room's open helper), so no reader has to handle a failure. It is the only one on opening.
2. **A damaged file is renamed beside itself, with its journals, and an empty one starts.** No build can read it, and the ordinary history fetch fills the new one from the pump. It is never deleted. A newly opened file is checked once (`quick_check`), because Android notices damage only where it reads (21 to 36 ms for 200,000 records on an emulator). A check that fails for any other reason is not damage.
3. **Any other file that will not open is left as it is, and history is kept in memory until the app starts again.** A newer version's file, a failed upgrade and a full disk are not damage: another build, or the same one with room, can open the file. Setting it aside would split a good history over two files that something would later have to merge.
4. **The file is tried once per start.** There is no retry while the app runs.
5. **A record that cannot be written marks history unavailable** until a history fetch has asked the pump for every missing record and has them. The pump service logs the failure and goes on, and that fetch asks for no more: the next one starts at the pump's next status. Records still missing after three such fetches are taken as gone from the pump, but only if they are at least 12 hours old by the pump's clock, as far back as the advisor counts insulin, and at least 2,500 records (some 18 hours) below the pump's newest. A newer one may be a bolus still acting, so history stays unavailable until it comes or turns old. The count is there because the pump's clock can be set ahead, which makes a recent gap look old.
6. **Whether history is whole is remembered across restarts**, by an empty file beside it (`.whole`) that is made when a fetch has every record and deleted when a record cannot be stored, history is kept in memory or a damaged file is set aside. Without that file history is not known to be whole. A full disk takes no more data, so a changed preference would be lost, but it still deletes a file (checked on an emulator with its disk filled).
7. **The advisor suggests nothing unless history is ready** (`HarmonicData.pumpHistoryReady`, asked in `AdvisorHistory.inputs`): the file is open, it has records and is whole, the last finished sync wrote them to the engine's store, and no record has failed to be stored since. The advisor reads that store, which looks the same when nothing new can reach it, so without this it would work from an old record of boluses.
8. **The app says it once**, in a notification ("Pump history notice" in `docs/design/harmonic-app.md`).

The pairing is in the app's preferences and Android's Bluetooth settings, not in this file.

## Consequences

* While history is in memory, each start asks the pump for its recent records again, and records older than the pump keeps are not shown.
* A failed upgrade keeps the advisor off until a fixed build is installed. That is the safe side.
* Damage that appears while the file is open ends the query that meets it, which can end the process once. The file is set aside at that moment, so the next start is clean.
* Suggestions wait for the first sync after a start. After a new install, the update to this version, a full disk, a run in memory or a damaged file they also wait for a fetch of the pump's missing records and a sync after it.
* A recent record that the pump never sends keeps suggestions off until it is that old, some 18 hours.
* Files set aside stay until someone removes them.

## Addition, 2026-12-30: version 5, an index by record type (#405)

Reads by record type went through every record the phone holds, about nine times for each five-minute reading. Version 5 adds an index on record type, pump and record number. The update makes the index and changes no record.

**The type is first, not the pump.** SQLite has no statistics for this file, and every read names the pump. An index that starts with the pump is therefore also taken for the reads by record number, which the history fetch makes all the time. Each would then go through the whole history: with 300,000 made-up records, finding the newest took 1,500,045 steps in place of 49. A test holds each of the app's reads to the index it should use. Only the debug web service's count by type is not in it.

**An older build and this file.** A build from before version 5 cannot open it. One that has this record's guard (#179) follows decision 3: it leaves the file as it is, keeps history in memory, says so in the notice, and suggests nothing (decision 7). The next build that knows version 5 opens the file with its records, and a fetch brings what the pump still has of the time between. There is no way back to version 4. A build from before #179 has no guard, and ends at every start with this file there. A build older than this one is therefore for an emergency only.
