# Harmonic's engine on the phone

Issue #10 asks whether Harmonic's Python engine can run inside the phone app, fast and small enough, with answers equal to a computer's. This is the test and its findings. The S22 numbers are still to come: emulator times are not phone times.

## Answer

The engine runs on Android unchanged, and its answers equal the computer's exactly. Every one of the 19 pieces the app's tabs read matches, at 42, 126 and 378 days of history.

Recommendation: run the whole engine on the phone, if the S22 check below passes. On the emulator, a year of synthetic history (378 days) takes 25 s for everything the tabs read, in the background while the last results stay on screen, and the Overview's cards are ready after the first 6 s of it. Use the home server only if the S22 fails the check. Two engine changes below would cut the time by about half without changing any answer; they are worth making either way.

Connor's own history may cost more than synthetic history of the same length, because his data has more events per day. Nothing here measured his data.

## How the engine gets into the app

- **Python:** [Chaquopy](https://chaquo.com/chaquopy/) 17.2.0 runs CPython inside the app. It is MIT-licensed. It supports Android Gradle plugin 7.3 to 9.5 (this repo uses 8.13.2), Python 3.10 to 3.15, and Android 7.0 (API 24) and up (this repo's minimum is 26). The test uses Python 3.14, the same minor version as the computer it compares against. Python 3.12 and later run on 64-bit ABIs only, which covers the S22 (arm64-v8a).
- **The engine needs nothing else.** Harmonic's core is standard-library only (`pyproject.toml` lists no runtime dependencies), and Chaquopy ships the whole standard library, `sqlite3` included. FastAPI, `tconnectsync` and `cryptography` are not needed to compute results.
- **No engine source is copied into this repo.** The build fetches one pinned commit of `harmonichq/harmonic` from GitHub and extracts `ciq_autotune/` and the synthetic database from it with `git archive`. The pin is `6d97b68852aef284efffec4dcfa3c2b0a3b6f1c2` (harmonic `main`, 2026-12-18). `-Pharmonic.engineRef=<commit>` moves the pin. `-Pharmonic.engineDir=<path>` reads the same commit from a local clone instead of GitHub; the clone's working tree is never read. The fetch lives in `gradle/harmonic-engine.gradle`, shared with `:harmonic-data` (issue #11), so both carry the same pin.
- **No zone database on Android.** Python there cannot load a zone with `zoneinfo`: the engine's `pump_zone()` is `None` (its clock falls back to the phone's), and `normalize_time` fails on a time tagged with a zone. `:harmonic-data` hands the engine wall-clock times only; see `docs/adr/adr-11-phone-data.md`.
- **Licence of the engine:** Harmonic's own repository is PolyForm Noncommercial 1.0.0. The copy the app carries is also offered under GPLv3; see [`docs/adr/adr-124-gplv3.md`](adr/adr-124-gplv3.md).

### What it adds to the app

| Part | Size in the APK |
| --- | --- |
| Python runtime for arm64-v8a (native libraries) | 16.3 MB |
| Python standard library, shared part | 5.4 MB |
| The engine and the test harness, compiled | 1.1 MB |
| Synthetic database and reference answers (test only) | 0.2 MB |

An arm64-only build of the real app would grow by about 23 MB. Each extra ABI adds about 16 MB more. Native libraries are stored uncompressed, so this is also roughly the installed size.

## The test

The test app is its own module, `:harmonic-engine-bench` (package `com.harmonichq.enginebench`, its own application ID). It is only part of the build when asked for with `-Pharmonic.engineBench=true`, so the normal build neither configures it nor downloads Chaquopy.

It runs the same 19 engine calls the harmonic server's warm pass makes for the five tabs (`warm_roster` in `ciq_autotune/api.py`), in the same order, on Harmonic's synthetic database (`mockups/qa-e2e.synthetic/harmonic.sqlite`):

- **Overview:** the glucose profiles, Meal size and insulin cards (each one call for all three windows), outcomes at 14, 30 and 90 days, and the analysis at 14, 30 and 90 days.
- **Insights** (the web Queue and Changes): the pooled 30-day analysis, the scenarios, the exposures, the findings, the guidance, the case files and the Trial roster.
- **Day:** the navigator, the latest day and the day before.

It calls the engine directly. The server's cache, its derived-results file and FastAPI are left out; they decide when to compute, not what.

**Safe opening.** The committed synthetic file is older than the pinned engine's schema, so the engine cannot read it read-only. The test never opens that file itself. It copies it to private storage and lets `Store.open` migrate the copy, which is harmonic's own QA recipe; every piece then reads the copy query-only.

**Equal answers.** The build runs the same harness on the computer's Python 3.14 against the same engine and database, and ships SHA-256 hashes of each answer (as canonical JSON) in the test app. The phone hashes its own answers and compares. One field is blanked before hashing: `generated_at`, the wall-clock time of the run. Two runs on the same computer differ only in that field.

**Longer history.** The synthetic file holds only 42 days of glucose (10,080 readings), so its 90-day results read the same days as its 30-day ones. The test can also repeat that history 3 or 9 times further back in time (126 or 378 days), still made only of synthetic rows, and compares those answers with the computer's too.

**Memory.** Each run is one memory pass, then N timing passes. The memory pass turns on Python's `tracemalloc`, which slows Python down, so its times are not used. "py MiB" is the peak memory Python itself allocated for that piece. "rss MiB" is the whole app process's peak resident memory, reset before each piece where Android allows it (it did on the emulator).

## Results

Measured 2026-12-16 on an Android emulator (API 37, arm64-v8a, 4 GB, one virtual CPU) on an Apple-silicon Mac, and on the Mac itself with CPython 3.14.7. **Emulator times are not phone times.** The emulator shares the Mac with two other sessions' builds and emulators: its first 42-day run took 28.1 s, its later ones 5.8–7.6 s. The S22 run below is the number that decides.

Every answer matches the computer at every history length, in the memory pass and in every timing pass.

### The whole roster (all 19 pieces, one pass)

| History | Emulator, median (all passes) | Mac, best of 2 | App's peak memory (emulator) | Python's own peak (largest piece) |
| --- | --- | --- | --- | --- |
| 42 days | 6.5 s (6.3–7.6, 5 passes) | 3.3 s | 276 MiB | 22.6 MiB |
| 126 days | 13.3 s (13.1–14.6, 3 passes) | 7.5 s (busy Mac) | 351 MiB | 47.4 MiB |
| 378 days | 25.3 s (24.9–26.9, 3 passes) | 13.3 s | 453 MiB | 75.3 MiB |

The app already holds 180 MiB before the engine computes anything (the Android runtime plus Python). The engine work is single-threaded: CPU time equals wall time within 3%.

### By screen, emulator, median pass

| History | Overview's cards and outcomes (6 pieces) | Insights (7 pieces) | The four analyses | Day (3 pieces) |
| --- | --- | --- | --- | --- |
| 42 days | 0.9 s | 1.9 s | 4.1 s | 0.7 s |
| 126 days | 2.6 s | 3.3 s | 7.2 s | 1.7 s |
| 378 days | 5.6 s | 6.7 s | 10.4 s | 4.3 s |

(Insights includes the pooled 30-day analysis, which is also counted with the analyses.)

### Every piece, emulator, 378 days (median of 3 passes)

```
378 days of synthetic history
Python 3.14.8 on aarch64, SQLite 3.53.4
3 timing passes; median seconds
piece                       time  py MiB rss MiB  same as computer
open and migrate copy       0.21     1.0     192  -
time-of-day 14/30/90        0.57    39.9     326  yes
meal-size 14/30/90          1.00    60.7     411  yes
insulin 14/30/90            0.70    34.0     336  yes
outcomes 14                 1.01    55.6     402  yes
outcomes 30                 1.06    55.6     402  yes
outcomes 90                 1.21    55.6     403  yes
analysis 30 pooled          2.20    60.3     406  yes
scenarios 30                1.10    55.6     411  yes
exposures 30                1.05    55.6     411  yes
findings                    0.00     0.9     287  yes
guidance                    0.01     2.2     288  yes
case files                  1.19    55.6     418  yes
trials                      1.04    56.1     412  yes
analysis 14                 1.68    56.6     413  yes
analysis 30                 2.37    60.3     419  yes
analysis 90                 4.05    75.3     454  yes
navigator                   0.15     5.4     343  yes
latest day                  2.00    59.7     427  yes
day before                  2.05    59.8     420  yes
all pieces                 24.66
Every answer matches the computer.
```

The 42- and 126-day tables are in the pull request.

## What is slow, and why

Profiled with `cProfile` on the Mac, where the same Python code runs about 2× faster than on the emulator. The shares carry over; the seconds do not.

1. **Turning stored text timestamps into dates.** The store keeps every time as text, and `parse_t` turns each into a `datetime` with `strptime`, which is slow in Python. Every piece that reads glucose reads and parses the whole history, whatever its window. At 378 days, parsing is 74% of Meal size (1.3 of 1.8 s), 62% of 90-day outcomes (1.4 of 2.3 s) and 77% of the Day screen's latest day (4.3 of 5.6 s, which parses the whole history twice to draw one day). This is why cost grows with the length of history, not with the window shown.
2. **Reading the same rows again and again.** One pass reads the whole glucose history 30 times and the basal history 27 times. With the faster parse in place, those reads are still 4.7 s of the 14.3 s profiled at 378 days (33%).
3. **The bootstrap behind each confidence interval.** Each interval resamples its data 1,000 times, drawing one random number at a time in Python. The four analyses build 160 intervals and draw 6 million numbers: 2.75 s of the 14.3 s profiled at 378 days (19%), and about a third of one 42-day analysis.
4. **Basal analysis** is the largest single analyzer: 2.9 s of a 5.3 s profiled 90-day analysis at 378 days, most of it the three costs above.

Memory is not the limit Python suggests: Python's own peak is 75 MiB at 378 days, but the app's resident memory reaches 453 MiB, because the process starts at 180 MiB and Python keeps memory it has freed for reuse. A foreground app on the S22 (8 GB) can hold that. A background job that large is a likely target when Android needs memory, which is one more reason to compute while the app is open.

## Engine changes this suggests (not made)

The test changes nothing in the harmonic repo. These belong there, as their own pull requests:

1. **Parse stored timestamps with `datetime.fromisoformat`** in `parse_t` (`ciq_autotune/events.py`), keeping `strptime` for anything that is not exactly `YYYY-MM-DD HH:MM:SS`. Measured in scratch on the Mac: the full roster at 378 days went from 13.3 s to 7.8 s (−41%), and at 42 days from 3.25 s to 2.48 s, with every answer still equal.
2. **Read each table once per pass.** The 19 pieces read the whole glucose history 30 times and the basal history 27 times. A per-revision, in-memory copy of the parsed rows, shared across the pieces of one pass, removes most of that. This changes no answer.
3. **Draw the bootstrap's random numbers without `randrange`'s overhead** (`_bootstrap_ci` in `ciq_autotune/uncertainty.py`), taking the same draws from the same seed so every interval stays the same. Measured: −0.3 s at 378 days on the Mac. Small; only worth it once 1 and 2 are in.

Fewer bootstrap iterations would be faster still, but would change the intervals Harmonic shows, so that is a model decision, not a speed fix.

## The S22 check (Connor)

This is the one run on real hardware. It installs a separate test app (`com.harmonichq.enginebench`, shown as "Harmonic engine test"). The app asks for no permissions, has no Bluetooth code, and never talks to the pump or to ControlX2.

1. Build the test app on the Mac (the `Run it` section below).
2. Find the S22's serial with `adb devices`, then install with `adb -s <S22 serial> install harmonic-engine-bench/build/outputs/apk/debug/harmonic-engine-bench-debug.apk`.
3. Open "Harmonic engine test" on the phone, keep the screen on, and tap "378 days of history, 3 timing passes". Wait for "Every answer matches the computer." (about one to three minutes).
4. Tap "42 days of history, 5 timing passes" and wait for it too.
5. Pull the results with `adb -s <S22 serial> pull /sdcard/Android/data/com.harmonichq.enginebench/files/` and attach the JSON files to issue #10.

**Time passes** when, at 378 days: every line says "yes", the whole roster's median is at most 60 s, and the first six pieces (the Overview's cards and outcomes) add up to at most 10 s.
**Time fails** when any line says "NO", the app crashes or is closed by Android, or the whole roster takes more than 120 s. Between 60 and 120 s, land engine changes 1 and 2 below and run the check again before choosing the server.

### Battery over a day

1. Charge the S22 to 100% and unplug it in the morning.
2. During the day, open "Harmonic engine test" three times, a few hours apart, and tap "378 days of history, 3 timing passes" each time. Each tap computes the whole roster four times, so the day holds 12 full computes, more than a day of opening the app after new data.
3. In the evening, open Settings → Battery → View details (battery usage since the last full charge) and read "Harmonic engine test"'s share.

**Battery passes** at 3% or less of the battery for the day. **Battery fails** above 5%. Between 3 and 5%, compute only when the app is opened and the data has changed, lightest screen first, and measure again.

For scale: 12 computes of about 30 s each at 2–3 W on one big core is about 0.2–0.3 Wh, 1.5–2% of the S22's 14 Wh battery. That figure is an estimate, not a measurement.

## How the app should use it

- Compute on the phone when the app opens and new data has arrived, on a background thread, never blocking a screen.
- Keep showing the last results until the new ones are ready, as the server does (ADR 566). Store each result with the data revision it was computed from.
- Compute in the server's order, lightest first: the Overview's cards and outcomes, then Insights, then the Overview's other windows, then Day.

Day, Overview and Insights now do this: see `docs/adr/adr-11-engine-answers.md`.

## Run it

```bash
./gradlew -Pharmonic.engineBench=true :harmonic-engine-bench:assembleDebug
```

The build machine needs `git` and `python3.14` on its path (or `-Pharmonic.buildPython=<path>`). On this Mac, Gradle also needs `JAVA_HOME` set to Android Studio's bundled JDK: the default Homebrew JDK 27 is too new for this Gradle.

The app has three buttons: 42, 126 and 378 days of history. From adb, run `pm clear com.harmonichq.enginebench` and then `am start -n com.harmonichq.enginebench/.EngineBenchActivity --ei copies 9 --ei runs 3` to run 378 days with 3 timing passes. Clearing first matters: without it, Android can hand the new request to the previous run's screen, which ignores it. Clearing also deletes earlier result files, so pull them first. Each run writes a JSON file to `/sdcard/Android/data/com.harmonichq.enginebench/files/` and logs its table under the `HarmonicBench` tag.
