# oref0 as an advisor

Issue #53. OpenAPS oref0 is in the app, but nothing in the running app asks it. A suggested bolus is worked
out from Harmonic's own forecast, not oref0's ([ADR 177](adr/adr-177-forecast-suggestions.md)), and so are
Carbs needed, carbs on board and the Bolus panel's comparison (ADR 190, in the
same file). Only the tests ask oref0, to set Harmonic's rules beside it. This page covers oref0
in the app, the inputs Harmonic gives it, and how the phone makes suggested boluses of them. oref0 cannot dose:
nothing in `:harmonic-suggestions` can reach the pump or the bolus layer. Only his tap on Deliver
sends a bolus, through the bolus layer like any other.

## What runs

- **oref0 v0.7.1** (tag commit `69d76737eb84e338b7a794d0784011c161ffcc54`), MIT, unmodified.
  Only the files the advisor runs are vendored, at their paths in oref0's repository, under
  `harmonic-suggestions/src/main/resources/oref0/`.
- **Its libraries**, one file each, unmodified: lodash 4.17.21, moment 2.30.1 and
  moment-timezone 0.5.23 without its zone data (oref0 never names a zone). should.js
  13.2.3 is vendored for oref0's tests only.
- `harmonic-suggestions/vendor-oref0.sh` copies all of it from the published releases. Run it and
  `git diff` shows any difference from what is committed.
- **The JavaScript engine** is QuickJS through quickjs-kt 1.1.3 (ADR 53 in
  [`HARMONIC.md`](HARMONIC.md)).
- Harmonic's own JavaScript is two files: `require.js`, the little of Node oref0 needs
  (`require`, `console`, `process.stderr`), and `advise.js`, which turns Harmonic's inputs
  into oref0's shapes and calls oref0's IOB, meal and determine-basal steps in order.

## The interface

`Oref0.start()` loads oref0 once; `suggest(SuggestionInputs)` returns an `Oref0Suggestion`:
the SMB in units (0.0 for none), oref0's reasons string, eventual BG, the four prediction
curves (IOB, zero temp, COB, UAM), insulinReq, IOB, COB, the BG it worked from, and
`carbsReq`: the grams oref0 asks for, with the minutes its reason gives them, when its
forecast goes low within 45 minutes even with the basal cut to zero. oref0's
temp basal comes back as `informationalTempBasal`: the pump takes no temp basal from
Harmonic, so it is shown for understanding only.

`SuggestionHistory.inputsNow(store, log, clock, now, glucose, settings)` gives oref0's inputs now, or a
failure whose message says why there are none. The app reads its own rules' inputs with this one. `read(store, zone, from, to)`
with `inputsAt(now, settings, dexcom)` is the replay's: it takes the store's times as one zone's.

## Where each input comes from

The store's times are the phone's wall clock when each row was written, with no offset, so after a
change of zone or daylight saving they no longer say when a row was (issue #181). The advisor
does not use them for what the pump delivered. It dates each bolus and basal row by the connected
pump's own record with the same sequence number, in ControlX2's history log, and the pump's offset from
UTC as the phone measured it (`PumpClock.inSequence`; `docs/adr/adr-181-advisor-instants.md`).

| oref0 input | Harmonic's data | Mapping |
| --- | --- | --- |
| Glucose | the glucose feed's readings, which hold instants (the pump's, the sensor's and Dexcom Share's) | A reading with no value is a gap and is left out, as is Dexcom's HIGH, which has no number; its LOW, which has none either, is passed as 40 (#177). Two readings within 150 s are one reading seen by both sources; the earlier is kept. |
| Pump history: boluses | the pump's bolus records with insulin above 0; `bolus_events` must agree with them | Every bolus that delivered insulin, Control-IQ's automatic corrections included. The amount is what was delivered, so a stopped bolus counts what it gave. Given to oref0 as its `Bolus` record. |
| Pump history: basal | the pump's basal records, one every five minutes; `basal_events` must agree with them | Each record (`delivery_type`: Control-IQ's `algorithmDelivery`, its suspensions, `profileDelivery`, a manual `tempDelivery`) becomes a Nightscout-style `Temp Basal` at the rate the pump ran (the commanded rate) until the next record, 10 minutes at most. The store's `duration_mins` is not used: a move west shortens it. oref0 subtracts the profile's rate at that time, so each row counts as `basal_rate − profile rate`, which is `commandedRate − profileBasalRate` while the pump's profile matches. A user suspension shows as rows at 0, so oref0 needs no suspend records. Gaps in the rows count as profile basal, as oref0 assumes. |
| Pump profile | `profile_settings` where `idp = active_idp` | The latest capture. `segments_json` gives each segment's start, basal rate, ISF, carb ratio and target; `dia_min` / 60 is oref0's `dia`. oref0 reads the segment of a time of day on the phone's clock and the pump runs it on its own, so the segments are moved by the difference between the two. |
| Target | the segment's target | Tandem has one target, so oref0's `min_bg` and `max_bg` are both that target, through oref0's own 80–200 bound. |
| Carbs | `bolus_events.carbs` on boluses that delivered insulin, and `carb_entries.grams` | A cancelled bolus's carbs are left out: the store shows them entered again with the next bolus. Carbs logged on the watch or phone (manual and low prompts) count as entered; an unknown amount does not. They have only the phone's wall clock. |
| Current temp | the latest basal row | Running if it has not ended, as oref0 asks for it. |
| History window | the 12 hours before the moment | oref0 counts carbs for 6 h, and judges their absorption with 5 h of insulin before each reading. |

Three more come with these for Harmonic's forecast, and oref0 is given none of them: whether carbs came
with a bolus, and the share of that bolus delivered (`insulin` over `requested_insulin`); the profile's
rate in each basal record; and whether the pump rejected a reading, from its history type 428, matched
to the reading within 150 s.

### When the history cannot be dated

Nothing is suggested, and the Bolus panel's compare step gives the reason:

| Reason | When |
| --- | --- |
| Could not read the pump's history | The store or the history log cannot be read, there is no profile, or a store row has no record from the connected pump with its amount. |
| Could not date the pump's history | The pump's offset was never measured; a new phone first measured it in the last 12 hours and the pump has records from before that; a record is over a minute in the future; a record can be over a minute newer than it is dated; or a basal record would be counted against another hour's scheduled rate. |
| Could not date the logged carbs | The phone's clock can have read the time of logged carbs twice, or in either of two zones, and one of the moments is in the last 12 hours. |

A record from before the update that brought this is dated as it was then: by the drifts, in the zone
the phone was in at its first measurement after the update. A change of zone or daylight saving after
that measurement moves no such record. One shortly before the update does stop suggestions: after a move
east or the start of daylight saving until what the pump did before it is 12 hours old, and after a move
west or the end of daylight saving for about 12 hours after the update.

The phone keeps each offset of the pump's clock with the first and last time it measured it. A record
takes an offset only for the time the pump can have had it: after the last measurement of the one before
and before the first of the one after. The pump's own order settles the rest. So a clock set back stops
suggestions only until the pump has written its next record and the phone has asked its time, and one
set forward does not stop them, unless:

- the profile has more than one basal rate, and a record falls under another rate on the phone's
  clock than on the pump's: up to 12 hours. A trip or daylight saving can do this without a set clock.
- the clock was set by a few minutes, or back while the pump's records have a gap as long: up to 12 hours,
  and the amount it was set.
- it was set wrong and put right within minutes, between two measurements: about 12 hours after it was put
  right, and the amount it was set forward.
- it was set more than once while the phone was away (over 15 minutes with no measurement): up to 12 hours,
  and the amount it was set.

Records missing for over 15 minutes while the phone was away can hide such a clock. They stop suggestions
until the phone has fetched them; if it never does, for up to 12 hours and the length of the gap.

When the phone's clock goes back, after a move west or at the end of daylight saving, carbs logged within
that many hours of it can stop suggestions for up to 12 hours. So can carbs logged between a change of
zone and the next measurement of the pump.
After a new pump or a history import it takes 38 hours and the phone's offset from UTC: 30 at UTC−8, 47 at UTC+9.

## How oref0 is set up

- `microBolusAllowed` is always true and autosens is neutral (ratio 1): Harmonic asks for
  SMB advice, and Control-IQ adjusts for sensitivity itself.
- `max_iob` and `max_basal` have no safe default, so the caller gives them (`SuggestionSettings`).
  `max_basal` only shapes the informational temp basal.
- `SuggestionSettings.ADVISOR`: `enableSMB_always` and `enableUAM` on, `bolus_increment` 0.05 U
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
`Suggestions` (in `:harmonic-suggestions`) holds the rules; `HarmonicSuggestions` (in `:mobile`)
runs them while CommService runs.

- At each new reading, whatever the switches say, the phone asks the pump for Control-IQ's mode, its last bolus,
  its On board, its clock and whether a bolus is running, waits up to 5 seconds, then works
  out whether carbs are needed (`CarbsRequired`) and the bolus (`ForecastSuggestion`). oref0 is not asked. The
  pump's last bolus, moved onto the phone's clock, is added when the store's history (synced
  every 5 minutes) does not have it yet, so the bolus insulin still acting always counts it.
- While Control-IQ's Sleep is on, or the pump has given no Sleep answer in 15 minutes, a
  suggestion shows on Now with no notification, so nothing reaches the watch; Carbs needed
  still notifies. If Sleep ends during a suggestion, its notification comes then, alerting once.
- Settings → Suggestions has a switch each for Boluses and Carbs. Off stops that card and its
  notification alone, and ends a live one; both are still worked out, for the Forecast row on Now (#166).
- Nothing is worked out while the pump is not connected, a bolus is requested and
  not yet delivered (on the phone, the watch or the pump itself), a bolus started while the
  pump was asked, the pump did not answer about its last bolus or whether one is running,
  it did not tell its clock's time when asked for this reading, the history cannot be dated (above), or the
  newest reading with a number is over ten minutes old. Issue #85.
- There is no Carbs needed and no bolus without the pump's own On board asked for at this reading, or while
  the forecast is not warmed up: about 7.5 hours after a gap of over three hours in the readings. When Carbs needed
  cannot be worked out, for these or any other reason, no bolus is worked out either. Nor is one offered while carbs are needed, dismissed or not.
- The Forecast row and page read No answer, with the cause, when the readings or the history could not be read, or
  Carbs needed or the forecast could not be worked out. Unchanged glucose, a jump and the other refusals of `ForecastSuggestion` are No bolus.
- An answer, the suggestion, Carbs needed and both notifications end ten minutes after the reading
  they stand on, or once the pump is not connected. The screen drops an old one at once. The notifications go
  at the next look: every 30 seconds while the phone is awake, and at each pump message and reading.
  With the phone asleep and neither coming in, an old notification stays until it wakes; no alarm is
  set for it. Deliver checks the ten minutes again before it sends, so an old one sends nothing.
- Within 12 minutes of the last reading (one missed) both go on, silently; later they alert anew.
  They also alert anew after any reading with no answer, which ends both: one that came
  while the pump was not connected, however short the drop, or during a bolus, or one that could not be worked out.
- A dismissal is kept in memory: it is lost when Android restarts the app.
- Between readings, with no answer standing and nothing known to stop it, the answer is worked out again for
  the row alone while the app is open, at most every 30 seconds (after a bolus ends, or the pump comes
  back). That starts, changes and ends no suggestion, and notifies nothing.
- A bolus starting (the pump granting a bolus, starting one, or reporting one running)
  withdraws the live suggestion at once, from Now and the notification; an answer being
  worked out at that moment is thrown away.
- A suggestion starts at 0.05 U; back-to-back readings with one are one run, updated in
  place; it ends when there is nothing to suggest. Dismiss hides it until a reading has nothing to
  suggest: a run that ends for want of an answer comes back dismissed. Deliver sends only the
  amount on screen, and ends the run.
- The pump writes that it rejected a reading some minutes after the phone has it. When a fetch of its
  history brings that for the reading the standing answer came from, the answer is worked out again, so the row
  and the chart do not keep it. That ends a live suggestion, with a `readRejected` line kept.
- A bolus that came back Not sent (the pump refused it, or the bolus layer did) leaves the
  suggestion live to deliver again, unless a reading or another bolus came meanwhile. Sent from
  the notification, it is said in a notification of its own.
- The notification alerts when a run starts, updates silently, and goes when the run ends,
  is dismissed or is delivered. Its Deliver and Dismiss do what Now's do.
- Every offer, delivery, refused delivery (`notSent`), dismissal, withdrawal and lapse is a line in
  `files/harmonic-suggestions/runs.jsonl` on the phone, with the
  forecast behind the amount: `lowest`, `stillNeeded`, `bolusInsulinActing` and `line`, the 24
  points from 5 to 120 minutes, and the `bloodSugar`, `target` and `correctionFactor` it used.
- The Forecast row on Now (#177) shows the bolus suggested, or the carbs needed, with Lowest
  (the lowest point of Harmonic's forecast, 5 to 120 minutes ahead) and carbs on board (`CarbsOnBoard`). A live card takes its place.
- The Forecast page behind it adds a short reason, Still needed (the insulin Lowest calls for), or for carbs
  Heading to and Low in, and what the answer used: blood sugar, Lowest, target, correction factor,
  the bolus insulin acting and the carbs on board.
- With Forecast on chart on, Now's 3h and 6h charts draw Harmonic's forecast as one dashed line. None of
  oref0's forecasts is drawn.
- Carbs needed (#97, #190) is oref0's arithmetic on Harmonic's forecast, a run of its own with the same
  pauses. Heading to is glucose less what the pump's On board will take off it, or the forecast's lowest point
  when that is under 40 and lower, and reads "<40" under 40; Low in is when the forecast goes under the low threshold. One he
  dismissed comes back, alerting, when a reading asks for 10 g more than he dismissed. Its lines in
  `runs.jsonl` carry `"what": "carbs"` and what the grams came from: `lowInMinutes`, `headingTo`, `bloodSugar`,
  `onBoard`, `carbsOnBoard`, `carbsEntered`, `line`, `lowThreshold`, `basalRate`, `correctionFactor` and `carbRatio`.
- The Bolus panel's compare step (#123, #190) shows Harmonic's own figure beside the pump's: the carbs entered
  over the carb ratio in force, plus Still needed, worked out afresh with the pump's On board asked for as the step
  opens. The carbs are only priced; the forecast and the carbs on board never see them. With no answer the step gives
  the reason and no number. A bolus sent from the panel keeps it in `runs.jsonl` (`"what": "panel"`) under
  `harmonic`: `required`, `carbRatio`, `carbsOnBoard` and the figures an offer keeps, or `error`. Until #190 that
  was oref0's answer, under `oref0`.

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

- `CarbsRequiredOracleTest` gives the vendored oref0's own starting figure, minutes and carbs to
  `CarbsRequired`, which must come to the same grams.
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
- `InputsNowTest` changes the phone's zone, daylight saving and the pump's clock under a made-up
  pump, and has a case for each reason nothing is suggested.
- `Oref0Test` and `SuggestionHistoryTest` check the advisor and the store reader through their
  interfaces, on made-up data.

## Cost

One suggestion takes about 1 s of one core on an M-series Mac in QuickJS (Node takes 25 ms
for the same call). Most of it is oref0's IOB step, which walks every 5-minute Control-IQ row
for each of its 48 forecast steps. The app never asks, so the phone does not pay it.

## The sanity check (piece 3)

`Oref0ReplayTest` asks oref0 every 5 minutes across a store's history, open loop, and writes
one JSON line per moment. It runs only when given a store; its comment has the command. The
report built from it is Connor's and stays on his Mac.
