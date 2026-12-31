# ADR 452 — His own backups, in a Google Drive folder

Status: accepted, 2026-12-30. Connor asked for it on issue #452: "user can opt in to automatic backups, and can restore if needed". He locked the page ([design/backup.md](../design/backup.md)) with the copies not encrypted, and with passwords and the pairing left out.

## Context

After a lost phone the carbs, answers and decisions he entered are gone, and so are all records older than the pump keeps ([ADR 187](adr-187-backup.md), 1). That ruling stays: Android's own silent cloud backup still takes nothing. This one he turns on himself, and he sees its copies.

Some files describe others. A mark that says records were read, without those records, makes the app skip them with no error. A restore must leave no such mark.

## Decisions

1. **The folder is chosen in Android's own folder picker.** The app needs no Google sign-in and no key, and reaches that one folder and nothing else in his Drive. Google Drive offers folders there from Android 11 on, so earlier versions have no Backup row. This was read in Google Drive 2.26.502's code. It was not run with a signed-in account.
2. **A copy holds what goes to a new phone, and the app reads that list from the same rules** (`data_extraction_rules.xml`). A new file goes in unless it is named there. Left out besides: the pump's pairing (`PumpState`, `WearX2`, `harmonic`), a Nightscout password (`controlx2`), Python's unpacked files, and the history as it was before [the native engine](../design/native-engine.md) (`before-kotlin.sqlite`). `WearX2` mixes ControlX2's settings with the pairing and a password, and Harmonic sets what it needs of them itself, so the whole file stays behind.
3. **A copy is one zip file, not encrypted.** A passphrase he forgets makes every copy worthless, and the files are wanted for research. Whoever can open the folder can read them; the page says so.
4. **One is made each night and when he asks. The newest 7 that this phone made are kept.** The app deletes no file it did not make, so a new phone's copies push out none of the old phone's.
5. **The settings are copied first, then the databases, then the rest.** A mark can then only be older than its data: some records are read twice and none is skipped. The settings folder is looked at ten times, a hundredth of a second apart, since one look can miss a file that Android is replacing. Each database is copied with SQLite's `VACUUM INTO`, which gives one view of it while the app writes. A history set aside as damaged ([ADR 179](adr-179-history-file.md)) is copied as it is.
6. **A restore replaces and does not merge.** Two histories cannot be merged without deciding which of two answers to one question stands. What he entered since the copy is in the copy that is made first (7).
7. **Nothing on the phone changes until the copy is read, checked and the phone's own data is saved to the folder.** Checked are each file's sum, that no file is missing, that each database is sound, and that no later version of the app made it. If any of it fails, nothing is restored. Nor is anything while a Harmonic bolus is in progress, since he could not cancel it while the app restarts.
8. **The swap runs as the app starts, before anything opens a file** (`HarmonicApplication`). It goes in steps, each marked, so a stop anywhere is finished by the next start.
9. **Three marks are deleted by a restore**: that no pump record is missing, how far the phone's readings were handed over, and when the pump last answered about Control-IQ. No bolus is suggested until the pump has been asked for what the copy lacks. The answers kept in the app's cache go too: they are kept by the store's revision number, which goes back.
10. **The phone's own bolus requests, pre-boluses and meal record ([ADR 453](adr-453-meal-record.md)) stay, after the copy's.** A bolus must never be sent twice, and a waiting pre-bolus must still come off its meal. The bolus stays known, so the meal it was for stays too: it cannot be worked out later.
11. **Carbs entered on the watch since the copy do not come back.** The phone keeps those requests too (10), and hands every one to the history at each start. So a restore first notes them all in the copy's history as taken. Otherwise carbs he had removed or corrected would return at their first grams, and suggestions would count them. This is what the page says of all carbs entered since: they are only in the copy saved first.

## Consequences

- A line of the meal record from after the copy can name a carb entry that the restore took away. The history gives that number to a later entry. A reader must check the entry's `created_at` against the line's `t`.
- Google Drive can answer with a list it is still loading. The app does not wait for the rest, so a folder with copies may look empty at first. To be watched at the first try on his phone.
- A copy made while the app is still reading an older stretch of the pump's history can lack part of it, older than what the app asks the pump for again.
- If the phone's storage is full during the swap, the app does not start until there is room. It then finishes the swap.
- On a new phone he pairs the pump, signs in and chooses the folder again.
- The phone's own glucose readings, the sensor and the sign-ins stay as they are at a restore.
- The version number in a copy (`Backup.FORMAT`) must be raised when a stored file changes so that an earlier app cannot read it. The two databases have versions of their own. No test says so.
- A copy that Drive takes and then fails to upload is not noticed until it is restored, when it is refused.
- A phone whose store Python has not handed over yet ([ADR 11](adr-11-phone-data.md)) makes no copy until the app's first write to it.
