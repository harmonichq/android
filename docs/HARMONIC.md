# Harmonic for Android

This repo is a fork of [ControlX2](https://github.com/jwoglom/controlX2) that is becoming Harmonic's phone app.
The system spec is [`docs/system-spec.md` in harmonichq/garmin](https://github.com/harmonichq/garmin/blob/main/docs/system-spec.md). The design is [`docs/design/harmonic-app.md`](design/harmonic-app.md).

The tabs he sees are Home, Glucose, Food, Insights and Trends, and Food only once SparkyFitness is connected (#431). The code and the older records keep their first names: Now, Day and Overview.

## Staying compatible with ControlX2

- Harmonic's screens, storage and watch link live in new modules and packages under `com.harmonichq`. Change ControlX2's files only to connect to them, in as few lines as possible.
- Keep ControlX2's package names, folders and module names, except for its interface, which is gone (see the ADR below). What the user sees is Harmonic: the app name, the icon and the application ID.
- Do not reformat, rename or tidy ControlX2's files.
- Their updates come in as their own pull request that merges `upstream/main`, with no other change in it. Merge it with a merge commit, never a squash, so Git remembers what has been taken.
- A fix for a ControlX2 bug starts on a branch cut from `upstream/main`, with nothing of Harmonic's in it. That branch is offered to ControlX2 and merged here. A fix to pump messages belongs in PumpX2 and works the same way.
- Nothing is sent to ControlX2 or PumpX2 without Connor's go-ahead.

## Never in this repo

Account data (an account's email, profile or sign-in details); passwords or tokens; the G7 sign-on key values (the three values from xDrip's key QR, which a build takes from the git-ignored `harmonic-g7/g7-keys.txt`) and the key a G7 sign-on derives; pump pairing codes and serial numbers; signing keys other than the shared `debug.keystore`. Tandem's app or its decompiled code. Connor's own glucose, insulin and carb data may be committed where the work calls for it (working rules, 2026-12-22).

## Working rules

- Connor is this app's only user, on his own t:slim X2, with his own data. Nothing ships untested, nothing is trusted until he has verified it on his phone, and nothing runs automatically: every dose takes his tap (issue #123).
- Agents use an emulator, made-up data and a fake pump. An agent may install on Connor's phone only after he approves that specific device and build. Use the verified install in `AGENTS.md`. Agents never pair with a real pump or send anything to one.
- 2026-12-17 Connor, on his real data: "the agents are authorized to test with my real data if needed. I don't want like a package of my real data making it into a Git repo, but I'm absolutely fine with using my real data to validate things, to build tests around. If there's a story in my real data that you want to reference, that's fine." Agents may read his real data locally, read-only, to validate a change and to design tests, and delete their copy when done. What they learn shapes the made-up fixtures; his data, and any file derived from it, is never committed. One exception, 2026-12-21, Connor: a model's fitted parameters and aggregate error figures that contain no reading, dose, time or identifier may be committed (`docs/adr/adr-175-pump-forecast-model.md`). Also by his word on 2026-12-21, summary figures about his dosing (counts, shares, units a day) may appear in decision records, with no individual reading, dose, time or setting. **Replaced 2026-12-22**, Connor: "I don't care what enters the repo." His own glucose, insulin and carb data may be committed where the work calls for it, with nothing that identifies him or the pump. What "Never in this repo" lists still never is.
- To test with the watch, link the emulator to the Connect IQ simulator: [`docs/watch-simulator.md`](watch-simulator.md).
- Every new or changed screen follows [`docs/design/process.md`](design/process.md). It says what a small fix needs, and what a new screen needs before Connor sees it and before it is built.
- The coordinator reviews and merges. Steps only Connor can do are listed in the spec.

## The pump's forecast record

After each fetch of the pump's history, `PumpForecastRecord` runs `harmonic-forecast` over the cycles the pump has recorded and adds one JSON line per cycle to `files/harmonic-forecast/pump-forecast.jsonl` on the phone: the cycle's sequence number and pump time, our 30-minute and 15-minute forecasts, the pump's, the differences, whether the model was warmed up, and whether the cycle holds a rejected reading or is one of the three after it. It is the standing check on the model ([`adr-175`](adr/adr-175-pump-forecast-model.md)): judge it by the warmed-up lines, and a difference that grows there means the pump's behaviour changed and the model needs refitting. A cycle above a record the phone is still missing is written once that record arrives, or once the pump has been asked for it three times on one connection or it is older than the phone asks for. A missing record or a change of the pump's clock starts the warm-up again. So does a basal record with no programmed rate, when the pump's profile gives none for that time either. Nothing reads the file, no dose may be calculated from it, and it is not in the problem report. It holds real glucose forecasts and the pump's id, so the file is never committed, and Android's backup and phone transfer leave it out ([ADR 187](adr/adr-187-backup.md)). It is never trimmed: about 75 KB a day.

## Whether Control-IQ is on

`ControlIqWatch` knows it with no screen open: on, off, or unknown until the pump has answered on the connection there is, and once that is over 11 minutes ago. It keeps each change and each gap (over 11 minutes with no answer) as a JSON line in `files/harmonic-control-iq/changes.jsonl` on the phone. Off all through a stretch means off now, no change to on in it, and no gap in it. The pump's history can show that Control-IQ was on in a gap, never that it was turned off. It cannot switch Control-IQ. See [`adr-219`](adr/adr-219-control-iq-state.md).

## Tuning rounds

`TuningRounds` runs a tuning round of any kind, one at a time, and keeps every round and reading in `files/harmonic-tuning/rounds.jsonl` on the phone. A bolus from any source, carbs the round did not ask for, Control-IQ back on, or the wearer ends it; a glucose level never does. What ended it is worked out from the pump's history, both carb logs and Control-IQ's changes, so a round that was running while the app was not ends at the right time. It can be judged once the pump has given its records up to then and said what Control-IQ is since; until then the round reads as ended and waiting. A round that ran its full course is ended by its kind. The round also keeps when Control-IQ was first on again after it. It shows nothing and sends the pump nothing; each kind of round is built on it and judges its own rounds. See [`adr-220`](adr/adr-220-round-skeleton.md).

`CarbRiseTest` is the first kind: the steps, the card, the notification on the Rounds channel, and the report that [`docs/design/tuning.md`](design/tuning.md) locks. It keeps what the round does not know in `files/harmonic-tuning/test.json`, step 1 included, so it goes on where it was after a restart. From Start until the round has ended and the pump says Control-IQ is on, no bolus is suggested; Carbs needed is not paused. It sends the pump only the question whether Control-IQ is on. When glucose is flat, has risen and has levelled off, and what is too much at Start, are numbers in `CarbRise`, with their reasons in [`adr-221`](adr/adr-221-carb-rise-test.md). Its start panel, its part of the slot and its report are in `harmonic-ui`'s `tuning` package. Start on Correction factor's page opens the start panel, and the running round and its report stand in Home's slot. It does not start while a round of another kind runs.

`OvernightBasalRound` is the second kind, with its offer at bedtime: Control-IQ off from bedtime to 6 AM, and what glucose does is the basal's. It keeps its own part in `files/harmonic-tuning/night.json`, and wakes the phone at bedtime, 3 AM and 6 AM. He goes to bed when Mute starts. `BedtimePump` asks the pump for its low alert, `OvernightBasal` has the numbers, and [`adr-223`](adr/adr-223-overnight-basal.md) their reasons. It sends the pump nothing but questions and names no dose. A night that reaches 6 AM or goes by itself is silent until his next bolus or carbs. Its start panel and report are in `harmonic-ui`'s `tuning` package, and Bolus says "Control-IQ Off" from any round's last step on. Its switch is on Basal's page and off until he turns it on; until then nothing is offered. On Home each kind of round is a `RoundOnNow` in `HarmonicApp`'s list, and its panels a `KindPanels`: another kind adds its own of both, and Home is not changed.

`CarbRatioRound` is the third kind: with Control-IQ off and glucose flat, he gives a bolus for 15 g or 20 g of fast carbs and eats them, and where glucose is 3 hours later says what ratio would have ended level. `TuningRounds` records it from that bolus, its own; the steps before are only in `files/harmonic-tuning/carb-ratio.json`. It names no dose and sends the pump only the question whether Control-IQ is on. `CarbRatio` has the numbers, and [`adr-224`](adr/adr-224-carb-ratio-round.md) their reasons and which way each mistake errs. What it shares with the overnight round is in `RoundParts`. Start on Carb ratio's page starts one. No round starts while one of another kind is there, from its Start until its report is answered and the pump says Control-IQ is on: `anotherRound`, where a new kind adds itself.

`OvernightCorrectionRound` is the fourth kind, offered at bedtime over 180 mg/dL once two overnight tests have shown that the basal holds: he gives a correction, turns Control-IQ off, and how far glucose has come down by 6 AM says what one unit does. The steps before Control-IQ is off are only in `files/harmonic-tuning/correction.json`; `TuningRounds` records it from then, with the bolus as its own. It names no dose and sends the pump only questions. Once its bolus is in, or may be, a round that goes sounds at once; before that, and at 6 AM, it is silent. `OvernightCorrection` has the numbers, and [`adr-225`](adr/adr-225-overnight-correction.md) their reasons and which way each mistake errs. `BedtimeOffer` is the offer of both overnight rounds, each with its own switch. While the overnight basal's offer stands, this one does not.

`AfterTestCorrections` works out a weak reading of the correction factor from the first bolus after each carb-rise test that counted. The fall and the units are kept once known. Whether it counts is judged again after every change to what is stored, so a changed carb entry changes it too. See [`adr-222`](adr/adr-222-after-test-corrections.md).

`TuningRoundsLink` turns the correction factor's stored readings into the value, range, suggestions and readings by source that Insights' Tuning tab and the setting's page show, by the method in [`adr-229`](adr/adr-229-correction-factor-estimate.md). The screens are [`docs/design/tuning-by-time.md`](design/tuning-by-time.md)'s: each setting by time of day, cut where the pump's value changes (`tuning()` in `TuningModel`, drawn by `DayChart`). It also gives Tuning the overnight tests, which are put with the engine's everyday nights in one range. It does the same with carb ratio's tests and everyday meals. Possible is how far the correction factor's own ± moves that range. Neither a loose correction factor nor lows hold a suggestion back ([`adr-283`](adr/adr-283-tuning-by-time.md)): `lows.py` has the engine keep the verdict it had before it looked at them, and they are shown beside it. The rest of Tuning's basal and carb ratio is the engine's, from everyday history: `insightsShown` (`harmonic-analysis`) gives every estimate made from at least 3 nights or meal runs, with whether it asks for a move, and every basal slot that asks for one, with no estimate where it has too few nights, but with the lows it rests on. It gives what each night and meal gave, for the dots and the lists of readings. Only those that ask become suggestions, one for each block of the day. Start of a carb-rise test is `HarmonicApp`'s `carbRiseTest`; while nothing is passed there, Correction factor has no row for it.

The engine keeps one Snooze and one Done for a whole setting. So it is told of a setting's only suggestion, and the phone keeps what he says of one of several, as it does for the correction factor's, in the preferences file `harmonic-tuning`. The engine then has no plan for that change; it still sees the change itself once the pump's settings are read. It keeps an answer to one of several by the setting, the time it starts, the programmed value and whether it raises or lowers, because the suggested value itself moves a little each day. One gap remains: a block that starts at another half hour than it did is a new suggestion, so a Snooze or Done on it is lost. A block of basal is one suggestion for each programmed rate and suggested value in it. A suggestion worked out for a value the pump no longer has in those hours is not shown. The fast carbs he chose are in that file too.

## What Android copies off the phone

Nothing of the app's goes to a cloud backup. A new phone set up from the old one gets the history, the marks that say how far it was read, the bolus request log, the records of suggestions, of the decision at each reading, pre-boluses, Control-IQ's changes and tuning rounds, a round of any kind that is running, and the settings; the sign-ins, the phone's glucose readings, the forecast record, the time of the pump's last answer about Control-IQ and the logs stay behind. So a new file or preferences file goes to a new phone unless `data_extraction_rules.xml` names it. Name it there when it is a log or a record no screen reads, a sign-in, or a mark about something that stays. The decisions (`harmonic-decisions/`) are the one exception: no screen reads them, but they go, because they cannot be made again and #375 and #311 need them ([ADR 386](adr/adr-386-decision-record.md)). See [`adr-187`](adr/adr-187-backup.md).

Backup, in Settings, is his own (#452): once a day, and when he asks, a copy of the history and settings goes to a folder he chose, in Google Drive or anywhere Android's folder picker reaches. It holds what goes to a new phone, less the pump's pairing and passwords, and is not encrypted. Restoring one saves the phone's own data to the folder first, then replaces it as the app restarts. No bolus is suggested until the pump has been asked for the newer records. See [ADR 452](adr/adr-452-drive-backup.md) and [the page](design/backup.md).

## His own records server

A server at his home can keep a copy of his records, for Claude to read over his own network (#438). Nothing is sent until the phone is paired with it. The server cannot change a record on the phone, and no part of it can reach a dose. See [`records-server.md`](records-server.md) and [ADR 438](adr/adr-438-records-server.md).

## ADR 45 — ControlX2 is a framework the app imports

Decided 2026-12-17. Connor: "Shouldn't we just treat it like a framework that we're importing?"

**Decision.** The app keeps ControlX2's engine and drops its interface. ControlX2's phone screens, their navigation, its launcher shortcuts, its setup screens, its notification shortcuts into those screens and its Wear OS app are deleted, not hidden. The app opens straight into Harmonic, and nothing in it leads to a ControlX2 screen.

**Kept, as the engine.** The background service (`CommService`) and its pump connection through PumpX2, pairing included as Harmonic's Pair pump drives it; bolus handling; the history-log fetcher, the database and the preferences; ControlX2's library modules (`shared`, `pumpcomm`, `clientcomm`, `db`), whole, even where only the removed screens or watch app used a piece of them.

**Moved out of the removed screens**, because kept code used them: the state hub (`DataStore`, now `com.jwoglom.controlx2.DataStore`), the pairing stages (`PumpSetupStage`), the log filter (`ShouldLogToFile`, now in `util`), the Dashboard's status reads and the setup screen's error rule (now private to `ControlX2PumpLink`), and the Bolus window's calculator calls (now private to `ControlX2Quotes`).

**Setup flags.** Harmonic's first launch sets them (`InsulinActionsOn`): terms accepted and the service on, as FirstLaunch's Agree did; app setup done, since Harmonic's defaults are its setup; pump setup done when Harmonic's pairing connects. Harmonic shows no terms screen: the app is Connor's own.

**Why.** Two apps in one meant every ControlX2 screen had to keep building, and much of what breaks on the AGP 9.1 / SDK 37 / Compose upgrade is ControlX2's own interface. Harmonic already replaced what Connor uses.

**Merging ControlX2's updates.** Its engine fixes still merge as before. A change upstream to a deleted area arrives as a delete-versus-modify conflict; resolve it by keeping the deletion:
- `mobile/src/main/java/com/jwoglom/controlx2/presentation/**` (the phone screens);
- `wear/**` (the watch app and its complications);
- `mobile/src/main/res/xml/shortcuts.xml` and the shortcut strings;
- `mobile/src/test/snapshots/**` and the tests of the removed screens;
- `mobile/src/main/java/com/jwoglom/controlx2/util/AppVersionCheck.kt` and `VolleyQueue.kt` (its update check, #309).

Check each such conflict for a change to a piece that was moved out (the pairing stages in `PumpSetup.kt`, the status reads in `Dashboard.kt`, the calculator calls in `BolusWindow.kt`, the error rule in `PumpSetupStageDescription.kt`) and copy it to the piece's new home by hand. `DataStore.kt` and `ShouldLogToFile.kt` were moved whole, so Git follows them.

## ADR 53 — oref0 runs in QuickJS

Decided 2026-12-17, for the oref0 advisor (issue #53).

**No longer in force, 2026-12-22 (#190).** oref0 and QuickJS are removed ([ADR 190](adr/adr-177-forecast-suggestions.md)). The module is now `:harmonic-suggestions`, which works suggestions out in Kotlin; its tests run with `./gradlew :harmonic-suggestions:test` ([`suggestions.md`](suggestions.md)). What follows is the decision as it was made.

**Decision.** oref0's JavaScript runs in QuickJS, through quickjs-kt 1.1.3 (Apache 2.0), in a plain Kotlin/JVM module, `:harmonic-oref`.

**Why.**
- The same engine runs in the app and in ordinary JVM unit tests: quickjs-kt publishes QuickJS for Android and for the JVM (macOS, Linux, Windows), and Gradle picks the right one for each. So oref0's own tests run, unmodified, in the app's engine on every `./gradlew test`, with no emulator.
- It is synchronous JavaScript in the app's own process, with no WebView. oref0 needs nothing more: no browser APIs, no network, no files.
- It is small: about 1 MB of native library per ABI.

**Not chosen.**
- `androidx.javascriptengine` runs in a sandboxed WebView process. It needs a WebView that supports it, every call crosses processes asynchronously, and it does not run on the JVM, so oref0's tests could only run on a device.
- HarlonWang's quickjs-wrapper publishes no native library for the JVM.
- Rhino or GraalJS would run tests on the JVM but are not what runs on the phone, or are too large for it.

**Cost.** QuickJS is an interpreter: one suggestion takes about 1 s of CPU on an M-series Mac, against 25 ms in Node. quickjs-kt also moves the app's kotlinx-coroutines from 1.9.0 to 1.11.0.
