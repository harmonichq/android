# oref0 as an advisor

Issue #53. Harmonic runs OpenAPS oref0 on the phone to suggest microboluses (SMB) while
Control-IQ keeps running the pump. This page covers oref0 in the app, the inputs Harmonic
gives it, and how the phone turns its answers into suggested boluses. oref0 cannot dose:
nothing in `:harmonic-oref` can reach the pump or the bolus layer. Only his tap on Deliver
sends a bolus, through the bolus layer like any other.

## What runs

- **oref0 v0.7.1** (tag commit `69d76737eb84e338b7a794d0784011c161ffcc54`), MIT, unmodified.
  Only the files the advisor runs are vendored, at their paths in oref0's repository, under
  `harmonic-oref/src/main/resources/oref0/`.
- **Its libraries**, one file each, unmodified: lodash 4.17.21, moment 2.30.1 and
  moment-timezone 0.5.23 without its zone data (oref0 never names a zone). should.js
  13.2.3 is vendored for oref0's tests only.
- `harmonic-oref/vendor-oref0.sh` copies all of it from the published releases. Run it and
  `git diff` shows any difference from what is committed.
- **The JavaScript engine** is QuickJS through quickjs-kt 1.1.3 (ADR 53 in
  [`HARMONIC.md`](HARMONIC.md)).
- Harmonic's own JavaScript is two files: `require.js`, the little of Node oref0 needs
  (`require`, `console`, `process.stderr`), and `advise.js`, which turns Harmonic's inputs
  into oref0's shapes and calls oref0's IOB, meal and determine-basal steps in order.

## The interface

`Oref0.start()` loads oref0 once; `suggest(Oref0Inputs)` returns an `Oref0Suggestion`:
the SMB in units (0.0 for none), oref0's reasons string, eventual BG, the four prediction
curves (IOB, zero temp, COB, UAM), insulinReq, IOB, COB, the BG it worked from, and
`carbsReq`: the grams oref0 asks for, with the minutes its reason gives them, when its
forecast goes low within 45 minutes even with the basal cut to zero. oref0's
temp basal comes back as `informationalTempBasal`: the pump takes no temp basal from
Harmonic, so it is shown for understanding only.

`Oref0History.read(store, zone, from, to)` reads the engine's `harmonic.sqlite`, and
`inputsAt(now, settings, dexcom)` gives oref0's inputs at any moment inside it.

## Where each input comes from

All rows come from the engine's store. Its times are wall-clock times in the pump's zone, on
the phone's clock: the app moves every pump time onto the phone's clock as it writes it, through
the one `PumpClock` (`docs/adr/adr-86-pump-clock.md`). The pump's last bolus, asked at each
reading, goes through the same clock.

| oref0 input | Harmonic's data | Mapping |
| --- | --- | --- |
| Glucose | `cgm_readings` (the pump's CGM), plus the glucose feed's readings passed in (the pump's and Dexcom Share's) | A reading with no value is a gap and is left out, as is Dexcom's LOW or HIGH with no number. Two readings within 150 s are one reading seen by both sources; the earlier is kept. |
| Pump history: boluses | `bolus_events.insulin > 0` | Every bolus that delivered insulin, Control-IQ's automatic corrections included. `insulin` is what was delivered, so a stopped bolus counts what it gave. Given to oref0 as its `Bolus` record. |
| Pump history: basal | every `basal_events` row with a duration | Each row (`delivery_type`: Control-IQ's `algorithmDelivery`, its suspensions, `profileDelivery`, a manual `tempDelivery`) becomes a Nightscout-style `Temp Basal` at the rate the pump ran (`basal_rate`, the commanded rate) for `duration_mins`. oref0 subtracts the profile's rate at that time, so each row counts as `basal_rate − profile rate`, which is `commandedRate − profileBasalRate` while the pump's profile matches. A user suspension shows as rows at 0, so oref0 needs no suspend records. Gaps in the rows count as profile basal, as oref0 assumes. |
| Pump profile | `profile_settings` where `idp = active_idp` | The latest capture at or before the moment. `segments_json` gives each segment's start, basal rate, ISF, carb ratio and target; `dia_min` / 60 is oref0's `dia`. oref0 reads the segment of a time of day on the process's clock, so the advisor must run in the pump's zone (`HarmonicData.pumpZone()`). |
| Target | the segment's target | Tandem has one target, so oref0's `min_bg` and `max_bg` are both that target, through oref0's own 80–200 bound. |
| Carbs | `bolus_events.carbs` on boluses that delivered insulin, and `carb_entries.grams` | A cancelled bolus's carbs are left out: the store shows them entered again with the next bolus. Carbs logged on the watch or phone (manual and low prompts) count as entered; an unknown amount does not. |
| Current temp | the latest basal row | Running if it has not ended, as oref0 asks for it. |
| History window | the 12 hours before the moment | oref0 counts carbs for 6 h, and judges their absorption with 5 h of insulin before each reading. |

## How oref0 is set up

- `microBolusAllowed` is always true and autosens is neutral (ratio 1): Harmonic asks for
  SMB advice, and Control-IQ adjusts for sensitivity itself.
- `max_iob` and `max_basal` have no safe default, so the caller gives them (`Oref0Settings`).
  `max_basal` only shapes the informational temp basal.
- `Oref0Settings.ADVISOR`: `enableSMB_always` and `enableUAM` on, `bolus_increment` 0.05 U
  (the pump's smallest step), the `rapid-acting` curve. Everything else is oref0's default,
  including `maxSMBBasalMinutes` and `maxUAMSMBBasalMinutes` of 30, which cap one SMB at
  30 minutes of the current profile basal, and the 3-minute wait after any bolus.
- Settings → Suggestions gives Max on board (`max_iob`, 10.00 U until changed) and
  Largest (`maxSMBBasalMinutes` and `maxUAMSMBBasalMinutes`, 30). The phone sets
  `max_basal` to four times the profile's highest rate; it shapes only the temp basal,
  which is never sent.

## Suggested boluses on the phone

The design is locked in `docs/design/harmonic-app.md` ("Suggested boluses"), and its row and page
on Now in `docs/design/oref0-on-now.md`.
`Suggestions` (in `:harmonic-oref`) holds the rules; `HarmonicSuggestions` (in `:mobile`)
runs them while CommService runs.

- At each new reading, whatever the switches say, the phone asks the pump for Control-IQ's mode, its last bolus,
  its clock and whether a bolus is running, waits up to 5 seconds, then asks oref0. The
  pump's last bolus, moved onto the phone's clock, is added when the store's history (synced
  every 5 minutes) does not have it yet, so oref0's insulin on board always counts it.
- While Control-IQ's Sleep is on, or the pump has given no Sleep answer in 15 minutes, a
  suggestion shows on Now with no notification, so nothing reaches the watch; Carbs needed
  still notifies. If Sleep ends during a suggestion, its notification comes then, alerting once.
- Settings → Suggestions has a switch each for Boluses and Carbs. Off stops that card and its
  notification alone, and ends a live one; oref0 is still asked, for the Forecast row on Now (#166).
- oref0 is not asked while the pump is not connected, a bolus is requested and
  not yet delivered (on the phone, the watch or the pump itself), a bolus started while the
  pump was asked, the pump did not answer about its last bolus or whether one is running,
  its clock was not measured in the last hour, the store has no profile, or the newest reading
  with a number is over ten minutes old. Issue #85.
- No answer is all of oref0's refusals: an error, its own code failing, and an answer with no
  eventual BG. It gives that last one, with the cause only in its reason, for flat, noisy, late or
  just-calibrated readings. Each ends a live suggestion.
- An answer, the suggestion, Carbs needed and both notifications end ten minutes after the reading
  oref0 used, or once the pump is not connected. The screen drops an old one at once. The notifications go
  at the next look: every 30 seconds while the phone is awake, and at each pump message and reading.
  With the phone asleep and neither coming in, an old notification stays until it wakes; no alarm is
  set for it. Deliver checks the ten minutes again before it sends, so an old one sends nothing.
- Within 12 minutes of the last reading (one missed) both go on, silently; later they alert anew.
  They also alert anew after any reading oref0 gave no answer to, which ends both: one that came
  while the pump was not connected, however short the drop, or during a bolus, or an error.
- A dismissal is kept in memory: it is lost when Android restarts the app.
- Between readings, with no answer standing and nothing known to stop it, oref0 is asked again for
  its row alone while the app is open, at most every 30 seconds (after a bolus ends, or the pump comes
  back). That starts, changes and ends no suggestion, and notifies nothing.
- A bolus starting (the pump granting a bolus, starting one, or reporting one running)
  withdraws the live suggestion at once, from Now and the notification; an answer oref0 is
  working out at that moment is thrown away.
- A suggestion starts at 0.05 U; back-to-back readings with one are one run, updated in
  place; it ends when oref0 suggests nothing. Dismiss hides it until oref0 answers
  with no suggestion: a run that ends for want of an answer comes back dismissed. Deliver
  sends only the amount on screen, and ends the run.
- A bolus that came back Not sent (the pump refused it, or the bolus layer did) leaves the
  suggestion live to deliver again, unless a reading or another bolus came meanwhile. Sent from
  the notification, it is said in a notification of its own.
- The notification alerts when a run starts, updates silently, and goes when the run ends,
  is dismissed or is delivered. Its Deliver and Dismiss do what Now's do.
- Every offer, delivery, refused delivery (`notSent`), dismissal, withdrawal and lapse is a line in
  `files/harmonic-suggestions/runs.jsonl` on the phone, with oref0's answer at that moment.
- The Forecast row on Now (#177) shows the bolus suggested, or the carbs oref0 asks for, with Lowest
  (Harmonic's forecast, 5 to 120 minutes ahead) and oref0's carbs on board. A live card takes its place.
- The Forecast page behind it adds a short reason, Still needed (or oref0's Heading to and Low in for
  carbs), and what the answer used: blood sugar, Lowest, target, correction factor and the bolus insulin
  acting. Of oref0's own it shows only carbs on board; its reason text is not shown.
- With Forecast on chart on, Now's 3h and 6h charts draw Harmonic's forecast as one dashed line. None of
  oref0's forecasts is drawn.
- Carbs needed (#97) is oref0's carbsReq from the same answer, a run of its own with the same
  pauses; Low in is the minutes in oref0's reason ("15 add'l carbs req w/in 25m"). One he
  dismissed comes back, alerting, when oref0 asks for 10 g more than he dismissed. Its lines in
  `runs.jsonl` carry `"what": "carbs"`.

## What oref0 needs that Harmonic cannot supply

- **Its own temp basals.** oref0 assumes it sets the basal. Here Control-IQ does, and oref0
  only sees what Control-IQ already delivered. Its temp-basal output is informational, and
  its SMB sizing still assumes a low temp would follow where it asks for one.
- **Autosens** needs 24 h of oref0's own deviation history; it is left neutral.
- **Temp targets**: Tandem has none that Harmonic reads. Control-IQ's sleep and exercise
  activities change its own targets, not oref0's.
- **The pump's reservoir and its max basal** are not in the store.
- **Profile changes between captures**: the store captures the profile about hourly, so a
  change is seen up to an hour late. oref0 counts all basal in the window against the profile
  in force at the moment asked, not the one in force when each row ran.
- **The insulin curve and peak time** are not in the store; oref0's rapid-acting default is used.

## Checks

- `UpstreamTestsTest` runs oref0's own tests of the pieces the advisor runs (determine-basal,
  IOB, temp basals, meal history, basal lookup: 92 tests) in the app's QuickJS runtime. Every
  test that passes under Node must pass, and no other. `upstream-passing.txt` came from
  mocha 5.2.0 on Node 26 at v0.7.1; it was the same under three time zones. The tests build
  their history back from the time they run, and one IOB test fails at some times just after
  midnight, so the harness (`mocha.js`) pins their clock to noon on a fixed day. oref0's profile
  test fails under Node at v0.7.1 (7 of 7), so it is not run.
- `NodeAnswersTest` runs five made-up scenarios through the same loader and files under Node
  (`src/test/node/node-answers.js`) and in QuickJS, and requires equal answers.
- `Oref0DeviceTest` (in `:mobile`) runs those scenarios inside the app on the smoke test's
  emulator: `./gradlew :mobile:phoneDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.harmonichq.android.Oref0DeviceTest`.
- `Oref0Test` and `Oref0HistoryTest` check the advisor and the store reader through their
  interfaces, on made-up data.

## Cost

One suggestion takes about 1 s of one core on an M-series Mac in QuickJS (Node takes 25 ms
for the same call). Most of it is oref0's IOB step, which walks every 5-minute Control-IQ row
for each of its 48 forecast steps. The S22 is not measured yet; measure it before running
the advisor every 5 minutes there.

## The sanity check (piece 3)

`Oref0ReplayTest` asks oref0 every 5 minutes across a store's history, open loop, and writes
one JSON line per moment. It runs only when given a store; its comment has the command. The
report built from it is Connor's and stays on his Mac.
