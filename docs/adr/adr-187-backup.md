# ADR 187 — What Android copies off the phone

Status: accepted, 2026-12-22. Both rulings were asked for on issue #187 and accepted there as recommended. The second was extended in the review of #204: the records of suggestions and pre-boluses go too. On 2026-12-28 Connor added the record of decisions (#386). Since #452 he can also turn on backups of his own to a folder in his Google Drive ([ADR 452](adr-452-drive-backup.md)); ruling 1 stands for what Android copies by itself.

## Context

Android can copy an app's data to the Google account (cloud backup) and straight to a new phone during its setup (transfer). Both took everything the rules did not name. The rules named the sign-ins, the phone's glucose database and the forecast record. So the engine's store, the pump history, the bolus request log, the records and the debug logs all went to the cloud.

Some of these files describe each other. The "harmonic-data" preferences say how far the pump's history was read into the store, and `pumpdata_historylog.whole` says the history beside it is complete ([ADR 179](adr-179-history-file.md)). Such a mark without its data makes the app skip records with no error.

## Decision

1. **A cloud backup holds nothing of the app's.** It is health data on someone else's computer. Keeping only the settings would save a few minutes of setup, but somebody would have to keep a list of which settings files are safe, and the marks are among them. Cost: after a lost phone he pairs again and sets the settings again. The pump's own history can be loaded again, as far back as the pump keeps it. Everything older is gone, and so are the carbs, answers and decisions entered on the phone. (Until #230 the website's export could be loaded again too.)
2. **A new phone gets the history and the settings together**: the engine's store, the pump history with its marker and any files set aside as damaged, the bolus request log, the records of suggestions and pre-boluses, and the settings. Those two records are history: Day reads from them which boluses were suggested and which were pre-boluses, and Now reads the pre-bolus still waiting for its meal. Without them Day would split past insulin differently on the new phone, and the waiting pre-bolus would be forgotten. It then starts with everything he entered. Letting nothing go was turned down: it would cost the same as a lost phone. What stays behind: the sign-ins, the phone's glucose database and its mark, the forecast record, which no screen reads, the debug logs, the problem report, and `LocalStateSyncBus` and `MobileClientState`, which hold the last pump and glucose values. The record of decisions ([ADR 386](adr-386-decision-record.md)) goes although no screen reads it: it cannot be made again, and a new phone before March would lose what #375 and #311 are to be judged by. It costs about 0.2 MB a day.
3. **The mark of how far the phone's readings were handed to the engine has a preferences file of its own**, `harmonic-glucose-mark`, which stays behind with the readings it counts. A new phone finds no mark and hands over every reading it holds. An install from before this does so once, which changes no row stored already in the same time zone. Readings handed over in another zone go in again at this zone's time, where the pump has none, as at ADR 11's first pass.
4. **The transfer's rules name what stays, not what goes.** His own backups read the same rules. Android takes either form, and they fail in opposite ways when somebody adds a file later. With a list of what goes, a new data file is left behind while its mark goes with the settings: the mark without its data that must not happen. Python's own `chaquopy.xml`, which says which of its files are unpacked, is one already. With a list of what stays, the two go together. Cost: a new record or log goes to the new phone until it is named. It goes to his own phone, not to the cloud.
5. **Android 11 and earlier have one set of rules for both ways**, so there nothing goes to a new phone either.

## How the rules work

Read in Android 37's source (`FullBackup.BackupScheme`, `BackupAgent`) and seen on an emulator with that version.

* `<exclude domain="..." path="."/>` leaves out a whole domain. A rule for `root` does not reach `file`, `database` or `sharedpref`, nor the `device_` domains, so the rules name all nine.
* A name must be the whole name of a file or folder. There are no patterns.
* For a database Android also leaves out its `-wal` and `-journal`, but not its `-shm`, so that one is named. While it writes a preferences file it keeps the old one as `.bak`, and a full debug log is trimmed through a `.tmp`. Those are named too.
* The debug logs have fixed names, one pair for each `setupTimber` call that writes a file: `MUA` (the activity) and `MWC` (the service). A new one needs its own rules, and no test says so.
* The rules hold on a restore too. This version puts nothing back from a cloud copy made before it.

`BackupRulesTest` runs Android's own walk over the app's folders with these rules. Robolectric does not read `dataExtractionRules` from the manifest, so the test sets it. The emulator runs covered that link.

## Not chosen

* **`allowBackup="false"`.** On Android 12 and later, phones from some makers [still transfer the app's data](https://developer.android.com/identity/data/autobackup#EnablingAutoBackup), and then the rules decide. It would also stop the transfer that ruling 2 wants on the others.

## Limits

* Setting up a real new phone from an old one was never tried. The emulator's runs used Android's backup test tool.
* A transfer to an iPhone (Android 16 QPR2 and later) has a section of its own, which these rules do not have. Android 37's source then follows `backup_rules.xml`, so nothing goes; Android's documentation says that a missing section lets everything go. This was not run.
* Copies in the cloud from before this change. With Android's test transport, the next backup is refused as empty and the old copy can no longer be restored. Google's own was not checked.
* The settings that go include the pump's pairing (`PumpState`), a Nightscout password (`controlx2`) and a debug API password (`WearX2`) if one is set, as they did before.
* The rules also let the website's export and the move's report go, where a move left them in the app's external files, and a debug build's dry run of the Tandem Source upload. On the emulator Android took the move's report but did not put it back. The other two were not tried.
