# Moving the analysis from Python to Kotlin

Status: plan for [Retire the website and run Harmonic's analysis natively on Android (#230)](https://github.com/harmonichq/android/issues/230). The table in section 5 says which pieces are built. Checked against `main` at `4b422e00` and the engine at its pin, `6d97b688`.

The app keeps its screens and its answers. The Python engine (`ciq_autotune`) and the app's Python around it (`harmonic_data`) are replaced by Kotlin in 23 pieces, one pull request each. The work matches about 19,000 lines of Python at most.

Three rules shape the order:

* **Readers move first and writers move last.** Python stays the only writer of the history until every answer comes from Kotlin. Until then, going back is installing the previous build.
* **All writers move in one switch.** Two copies of SQLite in one app do not see each other's locks (section 4).
* **The port copies the engine, oddities included.** Known problems are listed in section 6 and fixed afterwards, on their own.

## 1. What Kotlin asks Python for

Every call goes through `harmonic-data`. The analysis runs only while the app is on screen. The feed also runs with the screen off.

**Answers** (`Engine.kt` → `harmonic_data/answers.py`, until piece 11: all of them are Kotlin's since, and the file is gone)

| Call | Returns | Used by |
| --- | --- | --- |
| `overview`, until piece 9 | Outcomes for 14, 30 and 90 days; until pieces 6 and 7 Time of day, Meal size and Insulin too | Overview |
| `basal`, until piece 11 | 48 half hours: programmed rate, estimate, whether and which way to move | Overview's basal chart |
| `status`, until piece 10 | First and latest day, target range, open questions | Day's frame, and the question badge on every tab |
| `day`; from piece 5 to piece 10 `findings` | One day's chart, carb entries, findings, and the basal rate it began with; from piece 5 its findings alone | Day |
| `navigator`, until piece 5 | One month of days | Day's date picker |
| `Fill`, until piece 10 | Nothing; works out finished days ahead of time, and until piece 5 months | Day |
| `new_engine`, from piece 11 to piece 18 `kept.forget` | Nothing; forgets kept answers after an engine change | Insights |

**Insights** (`EngineInsights.kt`, `HarmonicData.kt` → `harmonic_data/server.py`)

| Call | Returns or writes | Used by |
| --- | --- | --- |
| `Read`, `saved`, until piece 18 | Suggestions, basal slots, carb ratio blocks, evidence for each pattern, watched and past changes | Insights, with its Tuning tab |
| `follow`, `state`, from piece 18 | Writes the watched changes; says whether Insights must be worked out again | Insights |
| `snooze`, `restore`, `done`, `end_trial` | Writes the decision | Insights |
| `answer_prompt` | Writes the answer, and its carbs | Day |

**Feed** (`HarmonicData.kt` → `harmonic_data/feed.py`)

| Call | Writes | Used by |
| --- | --- | --- |
| `record_pump_history`, `record_glucose` | New pump events and readings, every 5 minutes, in the background | Everything |
| `record_settings` | The pump's profiles, hourly and when they change | Everything |
| `log_carbs`, `change_carbs`, `take_out_carbs` | Carb entries | Now, Day, tuning rounds |
| `log_watch_carbs` | Carbs from the watch, once each | Watch |
| `repair_boluses`, `fill_boluses`, `forget_glucose` | One-time repairs of older rows | Nothing on screen |

**Other calls.** `stopping.allow` lets the app stop a long calculation. `move.py` copied in the website's history, for one tool that was started over adb (`MoveHistoryActivity`). `harmonic-engine-bench` is a separate test app.

**What reaches a dose or a suggestion.** Suggested boluses, Carbs needed, carbs on board and the watch never read an analysis answer. They do read rows that Python wrote: boluses, basal, carbs and profiles, through `AdvisorHistory` and `SuggestionHistory`. Tuning rounds read carb entries and the profile the same way. The feed is therefore the part of this port that can reach a suggestion. Insights' own suggestions reach the pump only when Connor programs them by hand.

## 2. What is dropped

These were found by tracing which lines run for every call above, on made-up histories and on a real one. A line that did not run is not proof that it never can, so each piece checks its own part again.

* **Focus.** The phone has no Focus card and no way to start one. The engine only checks whether one is active. The logic goes. The table stays, because the previous build expects it.
* **The website and its server:** the web routes, sign-in, stored credentials, the t:connect download, the reports, and the command line.
* **Research tools:** backtest, replay, pattern sweep, admission.
* **Unused answers:** the scenarios list, the outcomes trend page, single-event evidence, the consolidated profile, and the wording the phone replaces with its own. Of a before-and-after comparison, only its figures, verdicts and curves are read; its reasons, its lists of meals and nights, and the second curve by the clock are not worked out.
* **Python-only machinery:** the FastAPI stand-in, the derived-answers file, `shared_reads.py`, `fast_scans.py` and `stopping.py`. Kotlin reads the rows once and stops with its coroutine.
* **The website import** (`move.py`, `MoveHistoryActivity`). It was not on any screen, and its Kotlin went with piece 21. A website export can no longer be loaded into the app.

No screen loses anything.

## 3. What Kotlin already has

| Already in Kotlin | Use it for |
| --- | --- |
| `PumpClock` (`harmonic-clock`) | Pump time, phone time and zones |
| `PumpEvents`, `PumpHistorySync` | Decoding pump events; they can go straight to rows |
| `SettingsCapture`, `SentBoluses`, `SuggestionRecord`, `PreBolusRecord` | Profiles, and whose bolus is whose |
| `ReadingStore` (`harmonic-glucose`) | Which readings are the same reading |
| `SuggestionHistory` (`harmonic-suggestions`) | Reading boluses, basal, carbs and profile segments from the store |
| `EngineJson`, `InsightsJson`, and the types in `harmonic-ui` | The shape of every answer |
| `Turns` | One calculation at a time, with the visible screen first |

**Insulin curves stay separate.** The suggestions and the forecast each have their own model of insulin, and so does the engine. They give different numbers on purpose. Merging them would change a suggestion or an analysis.

## 4. The history database

**Before the switch.** The engine's `Store` created `harmonic.sqlite`, changed its schema and wrote every row, all from Python. The app's Python added seven small tables beside the engine's. Kotlin only read, and through Python (`StoreReads`). Calculated answers sit in separate files and can be thrown away. There is no cloud backup ([ADR 187](../adr/adr-187-backup.md)), so carbs, answers and decisions entered on the phone exist nowhere else.

**The problem piece 1 fixed.** Python carries its own SQLite, and Android has another. The app read the live store through Android's in six places while Python wrote it. Two copies of SQLite in one app do not see each other's locks:

* On the Mac, both copies got the write lock at once, and one saved row was lost.
* On the Mac, a read by one copy, while the other saved and tidied the file, ended with "database disk image is malformed". Android's default response to that error is to delete the database, even when it was opened only for reading.
* On an emulator, reading through Android's SQLite while Python wrote, over and over, crashed the whole app inside Python's SQLite within two seconds (a bus error). The same loop with both sides in Python's SQLite ran for 45 seconds, 48,000 reads and 2,500 writes, with no error.

The loop is far busier than the app is. Nothing shows that any of this has happened on Connor's phone.

**How the history carries over:**

1. The file, its tables, its columns and its version number (393) do not change. Kotlin takes over the same file.
2. Until the writer switch, Kotlin never opened the live file with Android's SQLite. Suggestions and rounds read it through Python's SQLite. They waited a little while an analysis runs: on an emulator, with ten months of made-up history, a suggestion's read took 8 ms alone, and 88 ms (at most 263 ms) beside an analysis. Readings are five minutes apart, so this did not matter. A suggestion's read that takes over ten seconds counts as failed.
3. Kotlin keeps its calculated answers in a new file. The previous build does not see it.
4. The app copies the store once before Kotlin's first write, checks the copy, and keeps it.
5. The previous build's Python opens a store that Kotlin has written to, gives the same answers, and goes on writing to it.
6. Kotlin opens the store with write-ahead logging on, without Android's extra table, and with an error handler that never deletes. Room is not used, because it checks for a schema of its own.

**How the switch works (piece 21).** `LiveStore` is the only place that opens the live history. At the first write after the update, Python brings the history up to date, copies it and checks the copy (`handover.py`). Then the file is Android's for good, and Python does nothing more. Until that has worked, Kotlin writes nothing and the app reads through Python as before. The next write tries again. The details are in [ADR 11](../adr/adr-11-phone-data.md), under 2026-12-24.

* **Run on Android itself.** The other tests of Kotlin's writers use Android's own database code with SQLite from the Mac. `StoreWriterDeviceTest` runs every write on an Android 14 emulator, has the app's Python open what Kotlin wrote and go on, and hands an older history over: `./gradlew :harmonic-data:phoneDebugAndroidTest`. Android 8, the oldest version the app installs on, is not tested: the app is only for Connor, whose phone runs a recent Android.
* **A history from an older version** can come from a phone transfer, or from an app that skipped updates. Until piece 22 the hand-over brings it up to date. After that it must first be opened by the last build that carries Python, and the app must say so instead of showing an empty history.
* **What Insights is kept by.** Python kept a digest of every day beside the store. Kotlin's writer says instead whether a write changed a finished day, a setting, carbs or an answer (`FinishedDays`), and Insights is worked out again then. After every write in the tests that changed Python's digest it says so too. It also did after 33 of the 2,111 writes that did not, and Insights is then worked out once more than needed.

Going back is then always the same step: install the previous build over the new one, without uninstalling. The saved copy is only for a damaged file, because restoring it loses what was entered since.

## 5. The pieces

Size is lines of Python to match, not counting tests: **S** under 400, **M** 400 to 1,000, **L** over 1,000. The figures are the most that can be needed, because they count whole functions when any line ran.

New analysis code goes in a new plain Kotlin module, `harmonic-analysis`, with no Android in it. Each piece has its own package there. When a piece moves an answer to Kotlin, it also takes that part out of the app's own Python, so nothing is worked out twice.

| # | Piece | Size | What changes in the app | Main files | Needs |
| --- | --- | --- | --- | --- | --- |
| 1 | One SQLite on the live history | S | Built. Nothing visible; the risk in section 4 goes | `StoreReads`, `rows.py`, `AdvisorHistory`, `TuningRounds`, `HarmonicData` | – |
| 2 | Python's arithmetic in Kotlin, and the comparison tool | S, 300 | Built. Nothing visible; the log has the times of section 7 | `harmonic-analysis`, its tests, `saved_answers.py`, `Turns` | – |
| 3 | Rows, settings and their history | M, 930 | Built. Nothing yet | `analysis/rows` | 1, 2 |
| 4a | Shared rules: insulin, carbs, meals, false lows, treated lows, rest at night, glucose at a time | M, 940 | Built. Nothing yet | `analysis/rules` | 3 |
| 4b | Estimates and their ranges, safety limits, harm from lows, clean windows | L, 1,000, part of it counted in 11 and 12 before | Built. Nothing yet | `analysis/estimates` | 4a |
| 5 | Day's chart, date picker, clock-change days, kept answers | M, 950 | Built. Day's chart and picker | `analysis/day`, `EngineDay`, `answers.py` | 4a |
| 6 | Time of day and Insulin | S, 270 | Built. Two Overview cards | `analysis/overview`, `EngineOverview`, `answers.py` | 5, for a day's insulin totals |
| 7 | Finding meals; Meal size | M, 870 | Built. One Overview card | `analysis/meals`, `EngineOverview`, `answers.py` | 4a |
| 8 | The other detectors | M, 750 | Built. Nothing yet | `analysis/detectors` | 4a |
| 9 | What caused each high and low; Outcomes | L, 1,980 | Built. One Overview card | `analysis/causes`, `analysis/overview`, `EngineOverview`, `answers.py` | 7, for late boluses, and 8 |
| 10 | Day's findings and questions, and filling past days | M, 680 | Built. All of Day, and the badge. Past days are not filled: a day is worked out when it is shown | `analysis/day`, `EngineDay`, `answers.py` | 5, 9 |
| 11 | Basal analysis | L, 1,370 | Built. Overview's basal chart | `analysis/basal`, `analysis/overview`, `EngineOverview`, `answers.py` | 4b |
| 12 | Carb ratio: which meals count | L, 1,840 | Built. Nothing yet | `analysis/carbratio` | 4b |
| 13 | Carb ratio: the estimate and the suggestion | L, 1,080 | Built. Nothing yet | `analysis/carbratio` | 12 |
| 14 | Patterns, and the order of suggestions | L, 1,550 | Built. Nothing yet | `analysis/insights` | 9, 11, 13 |
| 15 | Evidence behind each pattern | M, 920 | Built. Nothing yet | `analysis/evidence` | 9, 14 |
| 16 | Before-and-after comparisons | L, 1,130 | Built. Nothing yet | `analysis/changes` | 12 |
| 17 | Watched and past changes, and the part of the day of an old basal change | L, 1,250 | Built. Nothing yet | `analysis/changes` | 16 |
| 18 | Insights reads Kotlin's answers | S, 250 | Built. Insights and Tuning | `EngineInsights`, `InsightsJson`, `server.py` | 15, 17 |
| 19 | Writers for pump, glucose and settings, turned off | L, 1,400 | Built. Nothing yet | new `data/store/StoreWriter` | 3 |
| 20 | Writers for carbs, answers and decisions, turned off | M, 600 | Built. Nothing yet | `StoreWriter`, `analysis/changes` | 19, and 14 and 17 for the decisions |
| 21 | **The writer switch** | S | Built. Kotlin writes everything; Python only hands the history over, once | `HarmonicData`, `LiveStore`, `FinishedDays` | 10, 11, 18, 20 |
| 22 | Remove Python | M, mostly deletion | A smaller app | build files, docs, tests | 21, and time in use |

**What can run together.** The last column was checked on 2026-12-23 against what each part of the engine calls. Once 4a is there, three lines of work can go on side by side:

* **Causes:** 5, 7 and 8 in any order, 6 after 5, then 9 and 10.
* **Settings:** 4b, then 11 and 12 side by side, then 13.
* **Writers:** 19, then the carbs and answers of 20. This needs only 3, so it can start now.

They meet at 14. Then 15, and then 18 and 21. Three things differ from the first version of this plan:

* **Day's questions moved from 8 to 10.** The app does not ask about a high that a low explains, and piece 9 works that out.
* **The carb ratio (12) needs neither finding meals (7) nor basal (11).** It groups meals by rules of its own. What it shares with basal is now 4a and 4b.
* **Before-and-after comparisons (16) need only 12.** They count nights with 4b's steady time and meals with 12's runs. What caused each high and low (9) was for Focus, which is dropped. The carb ratio's estimate (13) is not used.

Piece 14 orders what 11 and 13 find. It can be built beside them on Python's answers and joined up when they land.

At most two pieces run at once, because of the Mac's memory, and one full test run at a time. Pieces that share `EngineOverview` or `EngineDay` can be built together but merge one at a time. The edits there are small.

**The large pieces.** Pieces 9 and 12 are the largest. Each is one body of rules that cannot be shown to be right in halves. If the first week of either says otherwise, split it at its tests, not at the screen.

**The long gap.** Nothing on Insights changes from piece 12 to piece 17. Each of those pieces is still compared with Python as it lands.

**In piece 18, Python still writes.** Snooze and Done carry a fingerprint of the card, and Python refuses one that does not match. Kotlin must produce the same fingerprint, byte for byte. Python also still updates the record of watched changes when Insights refreshes, so Insights gets its full speed only at piece 21.

**Changes the phone already makes to the engine** move with the piece that owns them: lows never hold back a suggestion (11 and 12), boluses sent from the app (6), filled-in settings, food and correction parts, and wrong profile numbers (19), clock-change days (5 for reading, 19 for writing), and the rule that an estimate needs three samples (18).

## 6. Checking that the answers are the same

One tool runs Python and Kotlin on the same database, at the same moment, and compares every field the app reads.

```bash
./gradlew :harmonic-analysis:compareEngines -Pdatabase=<file> -PcutOff=-,2026-12-05 -Pdays=7
```

* `cutOff` lists days. The store is compared as it was when each one ended; `-` is the store as it is. A row changed since the cut-off keeps what it holds now. Trials ended by hand are open again and a Done is forgotten, so compare those with `-`.
* `days` is how many days of Day to compare, back from the newest, or the dates themselves. A date the store does not have is refused.
* It names each field that differs and how often, never a value. It ends with an error when a field differs, when Kotlin fails, and when none of the app's answers that are in Kotlin was compared.
* It reads the database only, and works on a copy that it deletes. Give it a copy of the phone's history, not the live file.
* It needs Python 3.14 on this Mac, the version in the app.

**Adding a piece.** The piece adds its answers, or the parts of one that it has so far, to `KOTLIN` in `CompareEngines.kt`. The tool then compares them, and so does a test, with Python's saved answers. The fields are listed in `app-fields.txt`. A test fails when the app reads a field that is not in the list.

A piece that no answer of the app shows by itself, such as the rows, is compared in all that it gives, and must be identical, or within the allowance below at the places it names. It adds itself to `PIECES`, in `Pieces.kt` and in `engine_answers.py`, with Python's half in `harmonic-analysis/src/test/python/<piece>_answers.py`. Its answers for the whole made-up history are saved with the rest.

**Tolerance**

| Field | Must be |
| --- | --- |
| Counts, dates, words, order, whether and which way to move, fingerprints | Identical |
| Every number the engine rounds | Identical |
| Numbers it does not round | Within one part in a billion |

The small allowance is for the last bits of functions such as `exp`, which differ between maths libraries. Nothing else needs one. The random draws behind each range use a fixed seed, so Kotlin repeats the same draws. A difference inside the allowance still fails if it changes a decision or a rounded number.

Piece 2 has to copy four Python habits exactly: rounding halves to even on the true binary value, its random generator, its more accurate `sum`, and its text form of numbers in fingerprints.

**Histories**

* **Made up, in the repo.** `made_up_history.py` already makes a history at real volume. It grows to cover clock changes, missing data, false lows, a setting change with its follow-up, and each phone fix. The Python answers are saved beside it, so the check outlives Python. `made_up_cases.py` writes it and says which day has what. `./gradlew :harmonic-data:saveAnswers` saves it with Python's answers for three moments, in `harmonic-analysis/src/test/resources/saved`. A test fails when Python no longer gives the saved answers.
* **Connor's own, on this Mac only.** It is compared at the latest day and at earlier cut-off days, so that one history gives many cases. The tool prints which fields differ and never prints values. Nothing from it is committed.

**Not in the made-up history yet.** Each is added by the piece that first needs it:

* a card snoozed. Piece 14's comparison snoozes every card itself, and reads the history with glucose and settings changed too, so that more is suggested
* a carb ratio that is suggested to change (piece 13)
* the findings for stacked corrections and for too much insulin at a meal (piece 9 compared them on random histories and has unit tests, but the saved history has none)

**Writers** are checked row by row: both write the same day's events into two copies, and every table must match. Repeated and out-of-order events are included. Suggestions are then worked out from both copies and must be identical. The check for pieces 19 and 20 is `StoreWriterTest`: `feed_stories.py` writes down every table after each write that Python makes, and Kotlin repeats the writes.

`ReplayTest` is the check of the switch itself (piece 21). It takes a whole history apart into what the pump and the phone handed over, and lives it again through both writers (`replay.py`). Python and Kotlin take turns on one file, as when the previous build is installed again and then this one. Each turn begins with the file as a killed app left it, some writes are cut off anywhere in the write-ahead log, and one history is from an older version. After every write all tables must be the same. So must the suggestions at every new reading, and now and then what the app's Python answers. The test lives nine made-up days. For all of the made-up history, or a real one, run it with `-Pharmonic.replay="<file> [options]"`. With `small=<a folder on a small disk image>` it also writes to a full disk.

Kotlin's writer differs from Python's in five ways, all on purpose:

* **Each write is one transaction.** Python takes a few, so a stop could leave the first of them. A stop now leaves the history as it was, and the next sync brings the same events again.
* **It opens only a history the app's Python has brought up to date.** It refuses an older one, and leaves its rows as they are. Section 4 says what happens to an older one.
* **It refuses a figure that is not a number.** Python stores none in its place.
* **It does not save what the app never reads.** Of a change that ended, it saves how, when and the verdicts, and not the figures or the reasons. Of a suggestion marked as done, it saves the change, and not the rest of the card or the profile. It does not link a change to the suggestion it came from, or keep the answers to repeated requests. A Focus, which only the website could start, stays as it is. The previous build refuses a record without some of these parts, so those say `not_recorded`. In the check, Python goes on from such records after every write.
* **It looks at the watched changes only when asked.** Python also looks around each answer to one of Day's questions, after some snoozes, and each time Insights opens. The app calls `lookAtChanges` each time before Insights is worked out.

**What a decision saves.** `StoreWriter` has `snooze`, `restore`, `done`, `endWatched` and `lookAtChanges`. The last one finds new changes to watch, ends those that are over and settles what is marked as done. `done` and `snooze` are given the fingerprint of the card that was on screen. They work out the suggestions again in the same write, and refuse where the card has changed since. The time kept with what a comparison goes by is when it was saved, where Python has the time of the last record. Nothing reads it.

**Differences in what caused a high or a low, on purpose**

* Python gave only part of the findings of the day that the last 30 days start in, and all of them the day after. The app kept that day's findings from the day before, so it showed them whole ([ADR 152](../adr/adr-152-engine-runs-once.md)). Kotlin keeps nothing, so it works them out whole.
* Stacked corrections and over-treated lows are judged by one rule each, where Python had several ([ADR 347](../adr/adr-347-stacked-corrections.md)):
  * Insulin still at work is that of every bolus before the second correction, for food too, and not its own.
  * Every stacked pair in an episode is judged, and the last that brought on a low counts. A cancelled bolus that gave no insulin is in no pair.
  * Stacking counts from the first correction of its run, and not from one hours before.
  * A low starts an episode of its own only where it is judged to have been treated with too much, with the stop at the next meal.
  * Day tells a low that stacked corrections brought on, whatever cause their episode was given.

  No answer that the app reads differs in the made-up history. Two of the pieces do: `causes` for 14 lows and `detectors` for two rows. `OnPurpose.kt` names them one by one, and the test fails on any other difference. `compareEngines` knows none of them, so on another history it can end with an error where these rules matter.

**An extended bolus counts whole, on purpose.** Python counted only the part given at once, spread over the whole time ([ADR 324](../adr/adr-324-extended-boluses.md)). So the made-up history has none, and `compareEngines` finds differences on a history that does.

**Known problems, copied as they are**

* A carb ratio change never gets Better or Worse ([#311](https://github.com/harmonichq/android/issues/311)). The figure it is judged by is in no comparison.
* Carbs and answers entered after the newest reading are ignored until the next reading.
* An answered question can come back until the next write.
* Snooze and Done are refused when today's readings have changed the card since it was drawn.
* A site change that runs over midnight is an event on both days.
* A rise in glucose in the first hour of a night's rest stays in the rest, though the engine's own description says that it is cut off. A reading with no value counts as a reading there.
* Two corrections up to an hour apart with a meal, or the start of a high, between them can be in two episodes. They are then judged neither as stacked nor each alone.
* Of two lows in one episode that stacked corrections each brought on, Day tells only the last.
* A snoozed carb ratio comes straight back where the block that is to change runs past midnight.
* A pattern with both a habit and a new carb ratio behind it asks for the one with the higher priority. The engine's own description says that the carb ratio wins where the two are too close to tell apart, but it is never given the ranges to tell that by.
* A suggested carb ratio is rounded to 0.1 g, also from 10 g up, where the pump takes whole grams.
* A low that was answered as not real counts for nothing, but its readings are still drawn in the evidence behind a pattern.
* Python counts missed meals twice, once judged up to the next episode and once by all that follows. Where the two counts differ it has no evidence for them, and the whole of Insights fails. Kotlin draws them by the second count.
* Times are kept as wall-clock times, so in the hour that repeats in autumn a later event can replace an earlier one. The phone corrects this for Day only.

A new oddity found on the way gets an issue and a line here.

## 7. Speed and battery

Times on this Mac, for a real history of many months:

| Work | Python |
| --- | --- |
| Overview's four cards | 1.1 s |
| Basal, each window | 5.9 to 6.6 s |
| One day | 0.4 s |
| Insights, full read | 9.9 s |
| Filling all past days, which Kotlin does not need | 7.7 s |

These are not phone times. They show where the time goes: 5.3 of the 5.7 s in one 30-day basal run is the carb ratio estimate, which Overview does not show. Piece 11 leaves it out, so basal is worked out with Overview's other cards after each reading, and no longer once a day.

**Before and after, on the phone:**

* **Opening Insights.** The app shows kept answers at once and then refreshes them. The two times to compare are from the tap to the first cards, and from the tap to fresh answers. The app's log has a line when each calculation ends, with its working time, its processor time and how long after the tap on its tab that was: `Harmonic engine: Insights ended after 9100 ms, 8700 ms of processor time, 9400 ms after the tap on Insights`. It also has a line for the first answer on screen after a tap, and for the first current one: `Harmonic engine: Insights on screen, older, 310 ms after the tap on Insights`. With no `older` line, the first answer to come was already current, or older ones were there at the tap. With neither line, current ones were there at the tap. Since piece 10 Day has none of these lines, as its answers take no turn.
* **Same conditions.** Use the same phone, a release build compiled as `AGENTS.md` says, the same history, and kept answers cleared. Take the middle of five runs. A test phone or emulator with the made-up history gives the repeatable figure.
* **Battery.** Android's battery percentage for one app is too coarse to credit to this change. Measure the app's processor seconds per day, split into feed, analysis and the rest, over three ordinary days before and three after. After each five-minute sync the log has all three, counted since the app started: `HarmonicData: processor time since the app started: feed 5200 ms, analysis 81000 ms, the whole app 140000 ms`. The counts begin again when the app restarts, so add the last line of each run. Android's battery page is a cross-check only.

No target is promised. A piece that is slower than Python does not ship.

## 8. The end

**Removing Python (piece 22)** takes out Chaquopy, `gradle/harmonic-engine.gradle`, the Python sources and tests, `harmonic-engine-bench`, and the import tool. The saved answers from section 6 stay as Kotlin's tests. `AGENTS.md`, `docs/phone-engine.md` and the decision records are updated.

It waits until piece 21 has been in daily use for two weeks, with no difference found and no restore needed. After it, the previous build still carries Python, so going back still works.

**App size.** The release at `be0a7959` is 74.5 MB, and 38.6 MB of that is Python for two processor types. About 36 MB remains, plus the new Kotlin, which has not been measured.

**Archiving `harmonichq/harmonic`.** Every build downloads the engine from it, so it stays public and reachable until piece 22 is on `main`. Archiving keeps it readable, so older versions of the app can still be built. Deleting it or making it private would break them. Before archiving:

1. Connor deals with the uncommitted work in the local copy.
2. Its open issues are closed, or moved here if they concern the analysis.
3. Links to it in this repo point at fixed commits.
4. Its readme says that the work continues here.
5. The website's server is stopped, and one last export of its database is kept privately.

## 9. Risks, most serious first

1. **A wrong row changes a suggestion.** A lost or doubled bolus, a wrong carb entry or a wrong profile changes insulin on board. *Guard:* pieces 19 and 20 are compared row by row while turned off, and suggestions from both must be identical. `SuggestionHistory` keeps checking rows against the pump's own log and refuses on a mismatch. Carbs have no such second record, so they get the most tests. Connor still sends every bolus.
2. **The history is damaged or deleted.** Until piece 1 this risk was there every day (section 4). *Guard:* piece 1, there is never more than one kind of writer, and the store is copied before the switch.
3. **A wrong analysis answer leads Connor to program a wrong setting.** *Guard:* decisions and rounded numbers must be identical on both histories before a screen changes over.
4. **Going back fails after the switch.** *Guard:* the previous build is tested on a store that Kotlin has written to, before piece 21 merges.
5. **The analysis changes during the port.** Five fixes to it landed in the week of this plan. Each one after piece 3 has to be written twice. *Guard:* the hold below.
6. **The histories miss a case.** Two histories agreeing is not proof. *Guard:* earlier cut-off days, and made-up cases for each branch that neither history reaches.
7. **The port stops halfway.** The app then carries both engines and is larger. *Guard:* every piece leaves a working app, so stopping costs size and not function.

## Decision

**Changes to the analysis are on hold until piece 21, except a fix that affects safety.** The coordinator decided this on 2026-12-23. Connor was told, and can call it off. The open problem above, #311, waits. #324 affects suggested doses and is fixed in Kotlin alone. The alternative was to keep fixing, write each fix in both languages, and accept a longer port.
