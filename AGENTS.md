# ControlX2 – Repository Guide

**This fork is becoming Harmonic's phone app. Read `docs/HARMONIC.md` first; it wins where the two disagree.**

This document summarizes the structure, design, and common workflows inside the ControlX2 project. It is intended to help future AI agents orient themselves quickly when making changes.

## High-level architecture
- The project is an Android multi-module Gradle build. `mobile` is the app: ControlX2's engine (background service, pump connection, bolus handling, history log) under Harmonic's screens from the `harmonic-*` modules. `shared`, `pumpcomm`, `clientcomm` and `db` are ControlX2's libraries. ControlX2's own phone screens and its Wear OS app were removed; ControlX2 is a framework the app imports (see the ADR in `docs/HARMONIC.md`).
- The app depends on the external PumpX2 libraries (`pumpx2-android`, `pumpx2-messages`, `pumpx2-shared`) for the Tandem pump protocol, alongside Android Jetpack (Compose, Room, DataStore) and Google Play Services for Wearable messaging.
- `harmonic-suggestions` works out suggested boluses (`ForecastSuggestion`), Carbs needed (`CarbsRequired`) and carbs on board (`CarbsOnBoard`) from Harmonic's own forecast at each reading, and the figure on the Bolus panel's compare step. It cannot dose: `HarmonicSuggestions` shows the suggestions on Home and in a notification, and only his Deliver sends one. Some of its formulas are copied from OpenAPS oref0 v0.7.1, which the app no longer runs. It is a plain Kotlin/JVM module, so its tests run with `./gradlew :harmonic-suggestions:test`. See `docs/suggestions.md`.
- `harmonic-g7` is the Dexcom G7's sign-on and messages, ported from xDrip+: xDrip's sign-on (libkeks) in Java under `com.harmonichq.g7.keks`, and a `G7Session` per connection that takes the sensor's bytes and returns the writes to make, with no Bluetooth of its own. It is a plain Kotlin/JVM module, so its tests run against a fake sensor with made-up keys (`./gradlew :harmonic-g7:test`). The G7 key values are never committed: a build takes them from the git-ignored `harmonic-g7/g7-keys.txt`. See `docs/g7-direct.md`.
- `harmonic-forecast` is a model of the pump's own 15-minute and 30-minute glucose forecasts, fitted to the forecasts Control-IQ writes to its history: one `PumpForecast` that takes each controller cycle's readings, insulin and carbs and returns both forecasts and a line on to two hours. `harmonic-suggestions`'s `ForecastSuggestion` works out a suggested bolus from that line, for his Deliver only (`docs/adr/adr-177-forecast-suggestions.md`); nothing that sends a pump command may depend on it. It is a plain Kotlin/JVM module that depends on no other, and its test compares it with the reference's answers for made-up cycles (`./gradlew :harmonic-forecast:test`). See `docs/research/control-iq-forecast-model`.
- `harmonic-analysis` is the analysis in Kotlin, which takes over from the Python engine piece by piece (#230). It is a plain Kotlin/JVM module that depends on no other: each answer is a function of the store's rows, and its tests run with `./gradlew :harmonic-analysis:test`. `harmonic-data` asks it for the answers it has (`Analysis`). `:harmonic-analysis:compareEngines` compares the two engines on one database, and a test does on a made-up history whose Python answers are saved. See `docs/design/native-engine.md`.
- `harmonic-meals` asks his own SparkyFitness server to estimate a meal he describes, and saves the meals he approves there (#410). It also finds the meals he has eaten before, which need no estimate (#416), and asks Claude which part of his words is one of them, a recipe of his or a food he has saved (#456), and how he changes a past meal (#419). Claude is sent the names, foods and amounts of those meals and recipes, the names, brands and servings of those foods, and no carbs or other figures. For his own meals, recipes and foods it answers with which of them he means and how much, and the app works out the carbs. A dish of a restaurant he names that he has not saved is looked up in the food databases SparkyFitness reaches, and else by Claude on the web; that estimate is the only figure of a model's that Claude gives, and it stays marked as one (#456). It cannot dose: Meal, on Home and in Bolus and Log carbs, shows him every figure, and only his approval fills Carbs, once the meal is saved or, by another tap, when the save fails (#443). It also keeps his candies and writes what he logs, on the phone or the watch, to his food diary, from a waiting list until SparkyFitness has it (#427). Food reads a day's food and calories there, shows SparkyFitness's own figures, and corrects, moves and deletes foods there; none of it reaches a dose or changes the carbs in Harmonic (#431). It keeps a record of each meal he approves, and of the bolus or carb entry it fed, that nothing reads yet (#453). It is a plain Kotlin/JVM module, so its tests run against a fake server (`./gradlew :harmonic-meals:test`). SparkyFitness's address and both API keys are typed in Settings and never committed. See `docs/meals.md`.
- `harmonic-sync` and `harmonic-server` send his records to a server at his home, where Claude reads them over MCP (#438). `harmonic-sync` has the list of what is sent (`TABLES`, `FILES`), which nothing outside it may widen, and `RecordSync`, which offers each part by its digest and sends those the server lacks. `HarmonicRecords` in `mobile` pairs the phone by the server's QR code and runs it (Settings, Records server). `harmonic-server` is the server, and no part of the app: it keeps the phone's tables in SQLite, answers with `harmonic-analysis`, and can neither change a record nor reach the phone or a dose. Both are plain Kotlin/JVM modules, and their tests run the one against the other with made-up records (`./gradlew :harmonic-sync:test :harmonic-server:test`). A change to a table or a file that is sent is a new `FORMAT`. This repository is public: nothing about his home network goes in it. See `docs/records-server.md`.
- `harmonic-watch` is the link to Harmonic's watch app over Garmin Connect: `WatchLink` answers its messages, and `ConnectIqWatch` runs it. It also takes a meal he speaks into the watch (#430): `WatchSound` turns the sound into words with Android's speech recognizers, in memory only, and `WatchMeals`, which the app implements over Meal's own `SpokenMeals`, works them out, saves the meal and hands out its carbs once. A bolus still comes only from his Deliver. See `docs/meals.md`.
- The mobile app runs a long-lived `CommService` that speaks Bluetooth to the pump. `MainActivity` fills the `DataStore` (`MutableLiveData` fields) from the service's messages, and Harmonic's links (`ControlX2PumpLink`, `ControlX2Now`, `ControlX2Quotes`) read it for Harmonic's screens.

## Build & dependency notes
- Global Gradle config in `build.gradle` defines versions (`controlx2_version`, `pumpx2_version`, `compose_version`, `kotlin_version`, etc.) and optionally switches PumpX2 dependencies between Maven Central/JitPack vs. locally published artifacts via the `use_local_pumpx2` property.
- `mobile/build.gradle` applies the Compose and `hu.supercluster.paperwork` plugins, depends on ControlX2's library modules and the `harmonic-*` modules, and includes Play Services Wearable, Room and Compose.
- Signing defaults to the provided debug keystore unless overridden with `RELEASE_*` system properties.
- **On Connor's Mac every build is signed with one key**, the Mac's Android debug key (`~/.android/debug.keystore`), which is the key the app on his phone has. `~/.gradle/gradle.properties` there sets the four `systemProp.RELEASE_*` lines for it, so a release build installs over a debug one and the other way round. Android refuses an update signed with another key, and the only way past that is an uninstall, which wipes the pump pairing, the sensor and the history: never uninstall the app to get a build on. `scripts/verify.py` counts that file among a full pass's inputs.
- To work on PumpX2 protocol messages you often need the PumpX2 repo checked out locally; follow the README’s instructions if you need to publish new jars/aar into `~/.m2` and flip `use_local_pumpx2`.

## Running & testing
- Android Studio remains the easiest path: open the repo, select the `mobile` run configuration, and click **Run** to install on a connected device or emulator. Agents use an emulator and a fake pump for tests. For Connor’s phone follow the approved update procedure below.
- Command-line builds:
  - `./gradlew :mobile:assembleDebug` produces an installable debug APK.
  - `./gradlew :mobile:installDebug` deploys directly to a connected device over ADB.
  - After each install or update of a release build over ADB, run `adb shell cmd package compile -m speed -f com.harmonichq.android`. ADB leaves the app uncompiled, and until Android compiles it its screens draw less smoothly (#157).
  - `./gradlew :shared:lintDebug` runs lint on the shared code; `:mobile:lintDebug` catches Compose/manifest issues in the app.
  - `./gradlew :<module>:testDebugUnitTest --tests '*SomeTest'` runs the tests a change touches, while you work on it.
  - `./gradlew :mobile:connectedDebugAndroidTest` runs instrumentation tests; requires an attached device/emulator with the service enabled.
- **Before a push:** test in proportion to what the change can break. Work on a clean final commit with current `origin/main` included. During development use Gradle directly.
  - **Small changes** (screens, wording, pictures, tests) need the tests and pictures they touch. Run `python3 scripts/verify.py targeted :mobile:testDebugUnitTest --tests '*SomeTest'` with the relevant task and filter. For several tasks, list them together without filters, e.g. `python3 scripts/verify.py targeted :harmonic-forecast:test :harmonic-suggestions:test`. For pictures use `:harmonic-ui:verifyRoborazziDebug`. For documentation alone use `python3 scripts/verify.py targeted --docs`.
  - **Risky changes** (doses, when a tap sends one, tuning arithmetic, pump commands, stored history or a library those use) need the tests and pictures they touch too, recorded the same way, and an independent review. `scripts/full-suite.sh` runs once before a phone update, not on each pull request (Connor, 2026-12-30). It includes the release APK, module tests, Python engine, picture checks and workflow tests.
  - Say what ran and on which commit in the PR. The commands save local results under the common Git directory across worktrees. GitHub runs Android tests only for version tags and manual runs. Those runs do not grant local approval.
- **Before a merge** check the independent review, describe the risk and confirm the selected tests cover the change. When authorized, run `python3 scripts/verify.py merge PR REVIEWED_SHA` in the reviewed checkout. Use the full commit ID. This checks the recorded run and pins the squash to the reviewed head. If main moved ahead, incorporate it and repeat review and testing.
- **Before a phone update** preview the candidate from clean, current main with `python3 scripts/verify.py install SERIAL`. The phone must be connected: the preview reads the installed app, changes nothing, and refuses when its signing key differs from the candidate's. Show Connor the device and build. Only after his explicit approval repeat the command with the printed `--approved` value, which identifies the device, main commit and exact APK. Only the release APK from a full local pass qualifies. An identical squash can reuse it if the local inputs match. The APK still identifies the original tested commit. For changed inputs or missing evidence, run `scripts/full-suite.sh` here first. The command refuses a build made without the sensor keys, so run both the suite and the install from a worktree that has `harmonic-g7/g7-keys.txt`.
  - If the installed build is unknown or diverges, stop. Explain what could be lost and get Connor's explicit resolution for that installed APK and the proposed build before adding `--resolve INSTALLED_SHA256`. Never infer approval from an earlier install.
  - The command checks the phone's records before and after the update and requests speed compilation. A failed precheck blocks installation. If a step fails, the command names every step that failed and which build the phone holds. Report both and investigate before retrying.
  - Android lets nobody read the files of a build that is not a debug build, and the command only installs such builds. Their records are therefore not checked. The command says `NOT CHECKED` and goes on. Tell Connor so when you ask for his approval, and never report those records as checked (#397).
  - These checks apply to the local commands. Direct GitHub merges, Android Studio and raw ADB bypass them. Agents must use the verified commands for these operations. Keep local results and APKs private.
- Command-line prerequisites when running inside the Codex container (fixes `SDK location not found` failures), for Codex runtime environment (repo-local, non-root):
  - `.codex/setup.sh`: installs command-line tools + SDK packages, accepts licenses, writes `local.properties`.
  - `.codex/build.sh`: runs `./gradlew :shared:compileDebugKotlin :mobile:compileDebugKotlin --console=plain` with the same repo-local SDK env.
  - `.codex/test.sh`: runs `./gradlew testDebugUnitTest --console=plain` with the same repo-local SDK env.
- Harmonic's screens are previewed and pictured in `harmonic-ui`'s own tests with fake links; see `docs/HARMONIC.md`.
- When PumpX2 artifacts change, clear Gradle caches with `./gradlew --stop && ./gradlew clean` or `./gradlew build --refresh-dependencies` before rebuilding so the new protocol definitions flow through to both apps.

## `shared` module
- Holds code shared between phone and watch:
  - `CommServiceCodes` enumerates the message types that `CommService`’s handlers understand.
  - Serializers (`PumpMessageSerializer`, `InitiateConfirmedBolusSerializer`, `PumpQualifyingEventsSerializer`) bridge PumpX2 message objects to JSON/byte blobs suitable for Wear messaging, notification extras, or persistence.
  - Enum wrappers (`BasalStatus`, `CGMSessionState`, `UserMode`) give more meaningful display strings.
  - Utility helpers (`SendType`, `UnitsRenderer`, `TimberUtil`, `DebugTree`) centralize formatting, logging configuration, and message routing into Timber. `setupTimber` is used by both apps to pipe PumpX2’s `L` logging callbacks through Timber with file logging gates via `ShouldLogToFile` (mobile) or verbose toggles.
  - `SendType` determines whether pump commands should be sent freshly (`STANDARD`), bust the cached response, re-use cached data, or trigger debug prompts. Respect these when adding new message flows so caching keeps working.

## `mobile` module
### Entry points & global state
- `MainActivity` shows Harmonic's shell (`HarmonicApp`) and nothing of ControlX2's. It initializes logging, sets what ControlX2's setup screens used to set (`InsulinActionsOn`), starts `CommService`, and turns the service's messages into `DataStore` updates (pairing stages, pump state, bolus calculator answers).
- `DataStore` (mobile) is a `MutableLiveData` hub for pump, CGM, and bolus state. UI layers observe it; service and message handlers update it. It also logs every mutation via Timber (heavy logging in production).
- `PumpSetupStage` is where pairing has got to; Harmonic's pairing (`ControlX2PumpLink`) reads it.
- `Prefs` wraps shared preferences and controls feature toggles (service enablement, pairing, insulin delivery actions, connection sharing, verbose logging, history-log auto-fetch). Always update prefs via this helper to keep behaviour consistent.

### Background service (`CommService`)
- Extends `WearableListenerService` and runs inside the phone app even when the UI is closed.
- Internally owns two `Handler` subclasses:
  - `PumpCommHandler` manages a `TandemPump` instance for real pump communication. It handles scanning, pairing (including `PumpFinder` hand-off), sending commands, caching recent responses (`lastResponseMessage`), bulk command routing, cache busting, bolus handling (with safety checks to require confirmation unless below threshold), and periodic refresh tasks.
  - `PumpFinderCommHandler` is a lighter handler that uses `TandemPumpFinder` to discover pumps during initial setup.
- Message routing:
  - Wear ↔ Phone path strings follow a convention (`/to-phone/...` for watch→phone, `/to-wear/...` for phone→watch, `/from-pump/...` for pump→clients). The service re-broadcasts pump responses to both the phone UI and wear app using `sendWearCommMessage`.
  - `CommServiceCodes` values map to handler operations (start/stop, send command, cached command, pump finder, debug dumps, etc.). When adding new service actions, add enum cases and handle them in the relevant handler.
- Bolus flow: `confirmBolusRequest` builds a signed payload stored in prefs, sends notifications for user confirmation, and eventually routes to `sendPumpCommBolusMessage`. `BolusNotificationBroadcastReceiver` listens for notification actions, validates signatures via `InitiateConfirmedBolusSerializer`, and forwards commands (or cancellation) to the pump.
- `HistoryLogFetcher` coordinates background retrieval of pump history logs (with `LruCache`, concurrency control via coroutines + `Mutex`, and DB persistence).
- Service also listens to BLE state broadcasts, maintains a persistent notification summarizing pump status, and saves recent pump data into `DataClientState` (so a ControlX2 watch app, none of which ships here, could access last-known values via DataClient/SharedPreferences).

### Listening for the watch (`ListeningService`)
- A service of the microphone kind alone (#430), started by `MainActivity` on screen. It opens no microphone: Android lets a recognizer read the watch's recording with the screens closed only while it runs. It stands under `CommService`'s notification with the same number, and ends with it (`HarmonicWatch.stop`). Keep it apart from `CommService`: nothing about the microphone may stop the pump's service.

### Data persistence & DB layer
- `HistoryLogDatabase` is a Room database storing `HistoryLogItem` entities keyed by sequence ID + pump SID. `HistoryLogDao` exposes typed queries for counts, ranges, and latest logs, while `HistoryLogRepo` provides coroutine/Flow wrappers. The screens read their records through `latestRecords` (`HistoryForScreens.kt`), which reads at most every five minutes while the app is away (#403); `HistoryLogViewModel` is ControlX2's and unused, and would read again for every stored record.
- `HistoryLogFetcher` uses the repo to detect missing IDs and issues batches of `HistoryLogRequest`s until the DB is filled.
- Harmonic's store (`harmonic/harmonic.sqlite`) is written by `StoreWriter` (`harmonic-data`, `com.harmonichq.data.store`) through `HarmonicData`, and read through `StoreReads`. Only `LiveStore` opens the live file: Python hands it over once, at the first write after the update, and must never open it again (#230, `docs/adr/adr-11-phone-data.md`). Its tables do not change, so that the previous build can still open it.
- An extended bolus is one row of `bolus_events`, whole: `PumpRows` joins its later part from the pump's types 59, 280 and 21 (#324, `docs/adr/adr-324-extended-boluses.md`).
- Harmonic sends one from the Bolus panel or the watch and stops one from Now or the watch, through `BolusRequests`: his Deliver only, and never a suggestion. `HarmonicSuggestions` waits until the pump's history has its later part.
- `StoreWriterTest` holds `StoreWriter` to what the app's Python (`feed.py`, `server.py`) writes, until Python goes (`docs/design/native-engine.md`, piece 22). A change to a write needs the same change in both, except extended boluses, which Python does not join.
- A history file that cannot be opened never reaches a reader: `HistoryFile` (`com.harmonichq.history`, in `db`) sets a damaged one aside or keeps history in memory for the run. See `docs/adr/adr-179-history-file.md`.
- `db/util/Converters` handle `LocalDateTime` ↔ epoch conversions.

### Backups
- `HarmonicBackup` (`com.harmonichq.android`, #452) copies the history and settings once a day to a folder he chose, usually in Google Drive, and puts a copy back. `Backup` makes and restores one, `BackupFolder` is the folder. What a copy holds is what `data_extraction_rules.xml` lets go to a new phone, so a new file is in it unless named there. `HarmonicApplication` finishes a restore before anything opens a file: never open one of the app's files earlier than that. A stored file that changes so that an earlier app cannot read it needs a higher `Backup.FORMAT`. See `docs/adr/adr-452-drive-backup.md`.

### UI
- ControlX2's Compose screens (FirstLaunch, PumpSetup, AppSetup, Landing and its sections, the bolus and temp-rate sheets) and its launcher shortcuts were removed. Harmonic's screens live in `harmonic-ui`; do not add screens under `com.jwoglom.controlx2`.

### Messaging helpers & utilities
- `DataClientState` writes summarized pump data into the Wearable `DataClient` (key/value pairs) for ControlX2's Wear OS complications, which no longer ship here.
- `AppVersionInfo` holds the app's version for the debug HTTP API.
- `ShouldLogToFile` gates file logging based on prefs.
- `LaunchCommServiceBroadcastReceiver` exists as a stub (currently no-op) if you need to bootstrap the service from broadcast events (e.g., BOOT_COMPLETED).

## Messaging patterns & helper enums
- Message paths:
  - Phone UI ↔ service: Harmonic's links call `sendMessage` or `sendPumpCommands` (with `SendType`), which go through the message bus to `CommService`.
  - Phone service → UI/watch: `CommService` uses `sendWearCommMessage` to broadcast pump events (`/from-pump/...`) and service state updates.
- When introducing new pump operations, decide whether they should bypass cache (`BUST_CACHE`), request cached data (`CACHED`), or just send raw commands. Update the corresponding command list constants so the periodic refresh logic keeps them in sync.
- `CommServiceCodes` + handlers are the authoritative map of what the service understands. Always add new codes there and ensure both handlers deal with them if needed (e.g., PumpFinder vs PumpComm).

## Debugging & logging
- Timber is globally configured via `setupTimber` with a custom `DebugTree` that can write to files (`debugLog-*.txt`) when enabled. File logging path is `/data/user/0/com.harmonichq.android/files/`; a release build's logs come through Settings → Send a problem report.
- ControlX2's Debug screen was removed with its other screens. Harmonic's problem report (Settings → Send a problem report) shares the logs; the debug HTTP API (`HttpDebugApiService`) stays.
- `ShouldLogToFile` uses prefs to restrict which tags are persisted; keep tags consistent (e.g., `L:Messages`, `CommService`) to benefit from existing filters.

## Versioning
- Build metadata is provided by the Paperwork plugin (`build_time`, `build_version`) and shown in the UI via `VersionInfo` components.
- The app does not check for updates: ControlX2's check, which told its server about the phone and the pump, was removed (#309).

## Safety toggles & preferences
- Insulin delivery (bolus) actions are disabled by default: `Prefs.insulinDeliveryActions()` must return true before bolus commands are forwarded. UI surfaces and notifications respect this, so any new insulin-affecting feature must check the same preference.
- Connection sharing (`Prefs.connectionSharingEnabled()`) toggles whether the service enables PumpX2 features that coexist with the official t:connect app. Preserve this behaviour when altering pairing/connection flows.
- Many screens abort their refresh loops if `Prefs.serviceEnabled()` is false—keep this guard in mind when adding new polling coroutines to avoid busy loops when the service is stopped.

## Additional development tips
- LiveData observers in `DataStore` log aggressively. When adding new fields, follow the same pattern (initialize `MutableLiveData`, optionally seed a default, and add `observeForever` logging if useful).
- When creating new pump commands, prefer using PumpX2 request builders (`CurrentBatteryRequestBuilder`, etc.) to ensure correct opcode/cargo formatting.
- Respect the message throttling/caching logic (`CacheSeconds`, `lastResponseMessage` map). Clearing the cache too aggressively can increase BLE load and battery consumption.
- `HistoryLogFetcher` uses coroutines with `Mutex` to serialize fetch ranges. If you adjust fetch sizes/timeouts, update the constants (`InitialHistoryLogCount`, `FetchGroupTimeoutMs`) thoughtfully.

## Cursor Cloud specific instructions

### Environment prerequisites
- The VM has JDK 21 pre-installed, which satisfies AGP 8.13.2's JDK 17+ requirement.
- Run `.codex/setup.sh` to bootstrap a repo-local Android SDK at `.android-sdk/`, accept licenses, install required packages (`platforms;android-35`, `platforms;android-36`, `build-tools;35.0.0`, `platform-tools`), and generate `local.properties`.
- The helper scripts are self-contained and use `python3` directly (no extra `python` symlink step is required).

### Running builds
Before any Gradle command, export the SDK environment variables (or source them from the helper scripts):
```
export ANDROID_SDK_ROOT="/workspace/controlX2/.android-sdk"
export ANDROID_HOME="/workspace/controlX2/.android-sdk"
export PATH="/workspace/controlX2/.android-sdk/cmdline-tools/latest/bin:/workspace/controlX2/.android-sdk/platform-tools:$PATH"
export GRADLE_USER_HOME="/workspace/controlX2/.gradle-home"
```
Then use the standard commands documented in the "Running & testing" section above.

### Key gotchas
- This is an Android-only project — there is no web frontend, backend server, or Docker dependency. The "hello world" verification is a successful `assembleDebug` producing APK files, since running the app requires an Android device or emulator.
- `compileSdk` is 36; ensure platform 36 is installed (the current `.codex/setup.sh` handles this automatically).
- The root `build.gradle` reads `local.properties` eagerly at configuration time. If `local.properties` is missing, Gradle will fail immediately. Always run `.codex/setup.sh` first.
- Roborazzi screenshot tests: record with `./gradlew :harmonic-ui:recordRoborazziDebug`, verify alone with `./gradlew :harmonic-ui:verifyRoborazziDebug`. Golden images are stored in `harmonic-ui/src/test/snapshots`. The check passes over color differences too small to see, so that the Mac and GitHub agree on the same goldens.
- The docs site shows some of those pictures, drawn from real cases. After a redesign, redo them as `docs/site-pictures.md` says.

## Claude Code cloud sandbox specific instructions

The Claude Code cloud sandbox bootstraps the Android SDK and Robolectric offline JARs automatically before the agent starts, by running `.claude/cloud-setup.sh`. After that script completes:

- The Android SDK lives at `/home/user/controlX2/.android-sdk` with `build-tools;35.0.0`, `platforms;android-35`, and `platforms;android-36` pre-installed and `package.xml` files in place.
- `local.properties` is written with `sdk.dir=/home/user/controlX2/.android-sdk` and `use_local_pumpx2=false`.
- Robolectric instrumented JARs are pre-placed in `~/.robolectric/` and `CI=true` is exported so `mobile/build.gradle` activates Robolectric offline mode (no test-time downloads needed).
- `ANDROID_HOME` and `ANDROID_SDK_ROOT` are exported to `/home/user/controlX2/.android-sdk` via `$CLAUDE_ENV_FILE` and `~/.bashrc`.

### Running builds and tests
No manual env exports are needed. From the repo root:
```bash
./gradlew :mobile:compileDebugKotlin
./gradlew :mobile:testDebugUnitTest --tests "com.jwoglom.controlx2.CommServiceIntegrationTest"
./gradlew :mobile:testDebugUnitTest
```

### If the SDK appears missing
If a Gradle command reports "SDK location not found" or `$ANDROID_HOME` looks wrong (e.g. resolves to a literal `$REPO_ROOT/.android-sdk`), the session env drifted from what `.claude/cloud-setup.sh` writes. Re-run the bootstrap from the repo root:
```bash
bash .claude/cloud-setup.sh
```
The script is idempotent — it re-asserts env vars in `$CLAUDE_ENV_FILE` and `~/.bashrc`, prints a `WARNING` if the running env still doesn't match the installed SDK path, and reinstalls any missing SDK components. If you see the warning, the platform-level session env is overriding the script's write and needs to be fixed at the cloud-config level rather than in the repo.
