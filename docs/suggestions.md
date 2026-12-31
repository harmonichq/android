# Suggestions

Harmonic suggests small boluses beside Control-IQ, says when carbs are needed, and shows its own figure
beside the pump's on the Bolus panel. It works all three out itself, from its own forecast
([ADR 177 and ADR 190](adr/adr-177-forecast-suggestions.md)). This page covers what is worked out and when,
where each formula came from, the inputs, and how the phone makes suggestions of the answers. None of it can dose:
nothing in `:harmonic-suggestions` can reach the pump or the bolus layer. Only his tap on Deliver
sends a bolus, through the bolus layer like any other.

Some of the formulas are copied, in Kotlin, from OpenAPS oref0 v0.7.1 (tag commit
`69d76737eb84e338b7a794d0784011c161ffcc54`; MIT, [its license](../licenses/oref0-LICENSE.txt)). The app ran oref0 itself, in a
JavaScript engine, until 2026-12-22 (issues #53 and #190). It is no longer in the app or its tests.

## What is worked out

At each reading, in this order:

1. **Carbs on board** (`CarbsOnBoard`).
2. **Carbs needed** (`CarbsRequired`): the grams to eat and how soon glucose goes low.
3. **The bolus** (`ForecastSuggestion`): an amount to suggest, or the first reason there is none.

On the Bolus panel's compare step: the carbs entered over the carb ratio in force, plus a correction, worked out
afresh with the pump's On board asked for as the step opens. The correction is what the forecast's lowest point calls
for, less only the bolus insulin acting that carbs on board do not need (#295). It aims at the target the pump's
calculator gave for the quote on show, not the profile's (#376). It has no floor, so it goes under zero
when more comes off than the lowest point calls for (#243). Connor's words, 2026-12-23: "Let it go negative".

Each gives an answer, an answer of none, or no answer with its cause. Settings → Suggestions gives Max on board
(10.00 U until changed) and Largest (30 minutes of basal until changed), as `SuggestionLimits`.

## Where each formula came from

Lines are oref0 v0.7.1's. `lib/` is left off its file names.

| Formula | From | Known differences from oref0 |
| --- | --- | --- |
| The forecast's line, 5 to 120 minutes | Harmonic's own (`harmonic-forecast`, [ADR 175](adr/adr-175-pump-forecast-model.md)) | It replaces oref0's low forecast (`determine-basal/determine-basal.js` lines 862 and 912) and its eventual BG under target (line 930). |
| Glucose and its three changes (`GlucoseStatus`) | `glucose-get-last.js` | No calibration records, device or noise (lines 27 to 30, 32 and 82): Harmonic's readings have none. |
| Basal rate and target now (`Scheduled`) | `profile/basal.js` lines 15 to 29, `profile/targets.js` lines 70 to 81 | The rate is the one in force now; oref0's meal step left an earlier one just after a change (`determine-basal/cob.js` line 144). A time no segment covers, or a value that is not a finite number, gives no answer. |
| Correction factor now (`Scheduled`) | rounded as `determine-basal.js` line 340 | None. |
| Carb ratio now (`Scheduled`) | the pump's profile, as it is | The bounds and rounding of `profile/carbs.js` are not used. They were not when the app ran oref0 either. |
| The low threshold (`Scheduled`) | `determine-basal.js` line 329 | None: one target stands for both ends of oref0's range. |
| When a reading says nothing about glucose (`ForecastSuggestion`) | `determine-basal.js` lines 150, 174, 178 and 187 | The newest reading itself is checked for a sensor's error value, and one with no value stops too. Both are Harmonic's own. |
| The other refusals (`ForecastSuggestion`) | lines 166, 870 to 879, 1045, 1072, 1076, 1100 and 1143 | Max on board is held against the pump's own On board. A rejected newest reading and carbs needed at the same reading stop a bolus too, which are Harmonic's own. The wait after a bolus always applies. |
| Still needed (`ForecastSuggestion`) | Harmonic's own | |
| Bolus insulin still acting (`ForecastSuggestion`) | Harmonic's own, on a curve fitted to the pump's records | |
| The amount: capped, halved, held to Largest, rounded down to 0.05 U (`ForecastSuggestion`) | lines 1058 to 1100 | The cap uses the pump's own On board. Carbs on board is not added. |
| Carbs needed (`CarbsRequired`) | Harmonic's own (issue #214) | |
| Carbs on board (`CarbsOnBoard`) | Harmonic's own (issue #185); the digestion curve is Hovorka's two-stage gut model | Only bolus insulin counts. In place of the least absorption of 8 mg/dL every five minutes, each entry runs out on the digestion curve. No 120 g cap. |
| When no carbs count as on board (`CarbsOnBoard`) | `meal/total.js` lines 114 to 119, `determine-basal/cob.js` lines 43 to 122 | None. |
| The compare step's figure | Harmonic's own | |

The ADR gives the reason for each difference, and the oref0 checks that were not copied.

## On board on Home, as bolus and basal

The pump gives one On board figure: every bolus, Control-IQ's automatic ones too, plus basal above or below the profile, and
never less than 0. `InsulinOnBoard` tells it apart for Home (#388): the bolus still working, and the basal that
Control-IQ gave above the profile's rate or held back below it. It is worked out when carbs on board are, from the same inputs, and needs no
glucose reading. It is only shown: nothing that sizes or sends a dose uses it.

- **The curve** is Harmonic's own, fitted to the pump's On board on the first half of Connor's history. It runs 300 minutes and is slower than the forecast's.
  On the second half the two together were 0.05 U off the pump at the median and 0.19 U at the 90th percentile.
- **They add up to the pump's figure** as Home writes them: bolus is Harmonic's, and basal is the rest. While the pump shows 0.00, basal is
  Harmonic's own, but at least as far under zero as bolus is over it.
- **A last bolus the pump has reported** and the two do not count yet joins bolus in full.
- **Not known:** the pump has given no figure, the two were worked out over 10 minutes ago or are dated over a minute ahead of the phone's clock, or they are over 0.50 U from the pump's
  figure (`NowModel.insulin`).
- **Where it shows:** Home shows the pump's one figure until a tap on On board opens the two, and always while they are not known (#409).

## The inputs

`SuggestionHistory.inputsNow(store, log, clock, now, glucose, settings)` gives the rules' inputs now, or a
failure whose message says why there are none. The app uses this one. `read(store, zone, from, to)`
with `inputsAt(now, settings, dexcom)` is the replay's: it takes the store's times as one zone's.

The store's times are the phone's wall clock when each row was written, with no offset, so after a
change of zone or daylight saving they no longer say when a row was (issue #181). The app
does not use them for what the pump delivered. It dates each bolus and basal row by the connected
pump's own record with the same sequence number, in ControlX2's history log, and the pump's offset from
UTC as the phone measured it (`PumpClock.inSequence`; `docs/adr/adr-181-advisor-instants.md`).

| Input | Harmonic's data | Mapping |
| --- | --- | --- |
| Glucose | the glucose feed's readings, which hold instants (the pump's, the sensor's and Dexcom Share's) | A reading with no value is a gap and is left out, as is Dexcom's HIGH, which has no number; its LOW, which has none either, is passed as 40 (#177). Two readings within 150 s are one reading seen by both sources; the earlier is kept. Each is marked when the pump rejected it, from its history type 428, matched within 150 s at each moment that record can be from. Both are dated by the pump's offset from UTC, so neither moves when the phone's zone does (#181). A rejected reading the feed kept in the wrong place earlier is matched there too, by its value. |
| Boluses | the pump's bolus records with insulin above 0, or an extended one's start; `bolus_events` must agree with them | Every bolus that delivered insulin, Control-IQ's automatic corrections included. The amount is what was delivered, so a stopped bolus counts what it gave. An extended one counts what it gave at once at its start and the rest in the pump's pieces of some five minutes, each at its own time; what it is still to give is an input of its own (#324). |
| Basal | the pump's basal records, one every five minutes; `basal_events` must agree with them | Each record (`delivery_type`: Control-IQ's `algorithmDelivery`, its suspensions, `profileDelivery`, a manual `tempDelivery`) runs at the commanded rate until the next record, 10 minutes at most. The store's `duration_mins` is not used: a move west shortens it. The forecast takes off the profile's rate recorded with it, or, where the pump recorded none (65535, #327), the rate the profile captured by then schedules for that time; with neither, nothing is suggested. A user suspension shows as rows at 0. |
| Pump profile | `profile_settings` where `idp = active_idp` | The latest capture. `segments_json` gives each segment's start, basal rate, correction factor, carb ratio and target. The rules read the segment of a time of day on the phone's clock and the pump runs it on its own, so the segments are moved by the difference between the two. |
| Carbs | `bolus_events.carbs` on boluses that delivered insulin, and `carb_entries.grams` | A cancelled bolus's carbs are left out: the store shows them entered again with the next bolus. Carbs logged on the watch or phone (manual and low prompts) count as entered; an unknown amount does not. They have only the phone's wall clock. Those with a bolus carry the share of it delivered (`insulin` over `requested_insulin`), for the forecast; those of an extended bolus that runs count whole, since the rest of its insulin counts too (#324). Until the store has a bolus, its carbs come from the pump's own records, as its insulin does. |
| History window | the 12 hours before the moment | The forecast warms up on some 7.5 h, and carbs count for 6 h, each judged with the bolus insulin before it. |

### When the history cannot be dated

Nothing is suggested, and the Bolus panel's compare step gives the reason:

| Reason | When |
| --- | --- |
| Could not read the pump's history | The store or the history log cannot be read, there is no profile, a basal record has no programmed rate and no profile was captured by then, or a store row has no record from the connected pump with its amount. |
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

## Suggested boluses on the phone

The design is locked in `docs/design/harmonic-app.md` ("Suggested boluses"), and its row and page
on Home in `docs/design/oref0-on-now.md`.
`Suggestions` (in `:harmonic-suggestions`) holds the rules; `HarmonicSuggestions` (in `:mobile`)
runs them while CommService runs.

- At each new reading, whatever the switches say, the phone asks the pump for Control-IQ's mode, its last bolus,
  its On board, its clock, whether a bolus is running and whether insulin is stopped, waits up to 5 seconds, then works
  out whether carbs are needed (`CarbsRequired`) and the bolus (`ForecastSuggestion`). The
  pump's last bolus, moved onto the phone's clock, is added when the store's history (synced
  every 5 minutes) does not have it yet, so the bolus insulin still acting always counts it. The pump's
  number tells it from another bolus close by (#326); where either has no number, one within two minutes is the same bolus.
- That answer has no carbs. So when a bolus ended in the last 10 minutes and the phone has not fetched the pump's record of it, the
  phone asks the pump for its history and waits up to 3 seconds more. Its carbs then count with its insulin, in the forecast, Carbs needed,
  carbs on board and the compare step. If the record does not come in time, the insulin counts alone: carbs on board has the carbs
  as soon as the record is fetched, and the rest at the next reading or compare step.
- While it is muted (Settings → Suggestions → Mute), a suggestion shows on Home with no notification, so nothing reaches the watch. Carbs needed
  still notifies, unless Mute carb notifications is on too. Mute runs from Start up to End by the phone's clock, and the pump's Sleep has no part in it (#377).
  A suggestion that still stands at the first reading after End notifies then. It alerts then if it has not before. So does Carbs needed.
- After the update to Mute, the phone asks the pump at each reading for its Sleep schedules until it answers, or until he sets Mute himself. Mute then starts once
  from the one that is on and starts last between 6 PM and 3 AM, if it lasts 12 hours or less: on, with its times. With none it stays off. Later changes on the pump do not move it.
- A reading at which the pump does not say its activity has no suggestion at all, not a muted one (#376; "Exercise", below).
- Settings → Suggestions has a switch each for Boluses and Carbs. Off stops that card and its
  notification alone, and ends a live one; both are still worked out, for Lowest on Home's chart (#166).
- Neither is worked out while the pump is not connected, a bolus is requested and
  not yet delivered (on the phone, the watch or the pump itself), a bolus started while the
  pump was asked, the pump did not answer about its last bolus or whether one is running,
  it did not tell its clock's time when asked for this reading, the history cannot be dated (above), or the
  newest reading with a number is over ten minutes old. Issue #85.
- There is no bolus without the pump's own On board asked for at this reading. Carbs needed does not use it (#214). There is
  neither while the forecast is not warmed up: about 7.5 hours after a gap of over three hours in the readings. When Carbs needed
  cannot be worked out, for this or any other reason, no bolus is worked out either. Nor is one offered while carbs are needed, dismissed or not.
- While an extended bolus runs, what it is still to give comes off what is needed in full, and off the room under Max on board. So the record's `bolusInsulinActing`
  has it too, while the Forecast page shows it as a row of its own. Carbs needed counts it only as it goes in. A piece of it is not a bolus that was just given (#324, `docs/adr/adr-324-extended-boluses.md`).
- After Harmonic sends an extended bolus, nothing is suggested, and no Carbs needed is worked out, until the pump's history has its later part. The Bolus panel's Harmonic column then says
  "Waiting for the pump's record of the extended bolus". It ends at the latest with the time asked for (#324).
- While insulin is stopped on the pump no bolus is suggested, and Carbs needed goes on (#379; "A stopped pump", below).
- While Control-IQ's Exercise is on no bolus is suggested, and Carbs needed goes on (#376; "Exercise", below).
- While a pre-bolus is pending a suggested bolus aims at that one's own target, and Carbs needed is silent, until its Finish or another bolus is sent (#399; "After a pre-bolus", below).
- Lowest on Home's chart reads No answer, and the Forecast page No answer with the cause, when the readings or the history could not be read, or
  Carbs needed or the forecast could not be worked out. Unchanged glucose, a jump and the other refusals of `ForecastSuggestion` are No bolus.
- An answer, the suggestion, Carbs needed and both notifications end ten minutes after the reading
  they stand on, or once the pump is not connected. The screen drops an old one at once. The notifications go
  at the next look: every 30 seconds while the phone is awake, and at each pump message and reading.
  With the phone asleep and neither coming in, an old notification stays until it wakes; no alarm is
  set for it. Deliver checks the ten minutes again before it sends, so an old one sends nothing.
- Within 12 minutes of the last reading (one missed) both go on, silently; later they alert anew.
  They also alert anew after any reading with no answer, which ends both: one that came
  while the pump was not connected, however short the drop, or during a bolus, or one that could not be worked out.
- A dismissal is kept in memory: it is lost when Android restarts the app, and a suggested bolus can then come back from the same reading.
- Between readings, with no answer standing and nothing known to stop it, the answer is worked out again for
  the row alone while the app is open, at most every 30 seconds (after a bolus ends, or the pump comes
  back). That starts, changes and ends no suggestion, and notifies nothing.
- A bolus starting (the pump granting a bolus, starting one, or reporting one running)
  withdraws the live suggestion at once, from Home and the notification; an answer being
  worked out at that moment is thrown away.
- A suggestion starts at 0.05 U; back-to-back readings with one are one run, updated in
  place; it ends when there is nothing to suggest. Dismiss hides it until the next reading (#381): if
  that still suggests insulin it is a new run, with that reading's amount, and alerts on the phone and the watch. The same
  reading worked out again, or an ending for want of an answer, brings nothing back. Deliver sends only the
  amount on screen, and ends the run. A dismissed one can still be delivered, from the Forecast page alone (#366), until that next reading.
- The pump writes that it rejected a reading some minutes after the phone has it. When a fetch of its
  history brings that for the reading the standing answer came from, the answer is worked out again, so the row
  and the chart do not keep it. That ends a live suggestion, with a `readRejected` line kept.
- A bolus that came back Not sent (the pump refused it, or the bolus layer did) leaves the
  suggestion live to deliver again, unless a reading or another bolus came meanwhile. Sent from
  the notification, it is said in a notification of its own.
- The notification alerts when a run starts, updates silently, and goes when the run ends,
  is dismissed or is delivered. Its Deliver and Dismiss do what Home's do.
- Garmin Connect copies both notifications to the watch, where they also have Open, which opens the watch app on that
  suggestion. Only while an older watch app says that it posts its own do they stay on the phone (ADR 316).
- The watch app (#316) is sent the forecast's line and Lowest, carbs on board, the live suggestion and Carbs needed, each
  only while Home has it (`SuggestionsOnWatch`; the messages are in `docs/system-spec.md` in the garmin repo). The forecast
  goes whatever Forecast on chart says. Deliver and Dismiss there do what Home's do, and its Log carbs also answers
  Carbs needed. He can change the dose there first: one that differs from the suggestion is kept as `asked` on its line.
- Every offer, delivery, refused delivery (`notSent`), dismissal, withdrawal and lapse is a line in
  `files/harmonic-suggestions/runs.jsonl` on the phone, with the
  forecast behind the amount: `lowest`, `stillNeeded`, `bolusInsulinActing` and `line`, the 24
  points from 5 to 120 minutes, and the `bloodSugar`, `target` and `correctionFactor` it used. While an extended bolus runs, `extendedToCome` is the part of `bolusInsulinActing` it is still to give (#324).
- Home's chart marks Lowest (the lowest point of Harmonic's forecast, 5 to 120 minutes ahead), which opens the Forecast page. Carbs on
  board (`CarbsOnBoard`) stand beside the reading, worked out at each one, also while a bolus pauses the forecast (#238),
  and again as soon as carbs are logged or taken out on the phone, connected or not, or the pump's history is fetched, if the pump
  has answered in the last ten minutes; otherwise at the next reading. The forecast does not count logged carbs, then or later (ADR 177).
- The Forecast page gives the bolus suggested, or the carbs needed, with a short reason, Still needed (the insulin Lowest calls for), or for carbs
  Low in, and what the answer used: blood sugar, Lowest, target, correction factor,
  the bolus insulin acting, what an extended bolus is still to give (#324), any missed basal (#378) and the carbs on board. While that bolus or those carbs are current, dismissed or not, Deliver or Log
  stands under the amount (#366). Log goes once carbs were logged for them, until that entry is taken out or lowered on Glucose.
- With Forecast on chart on, Home's 3h and 6h charts draw Harmonic's forecast and mark its Lowest. The first 30 minutes are blue, with dots at 15 and 30: the model's copy of the pump's own two forecasts (#209).
- Carbs needed (#97, #190, #214) is worked out from Harmonic's forecast alone, a run of its own with the same
  pauses. It asks when the forecast goes under the low threshold within 45 minutes, for the grams that lift its Lowest
  back to it at the correction factor and carb ratio. Low in is when the forecast goes under the low threshold.
  One still up after a bolus is worked out again with the row and the chart, or goes when they ask for none, without alerting. One he
  dismissed comes back, alerting, when a reading asks for 5 g more than he dismissed. Carbs he logs while it is up, on the
  phone or the watch, dismiss it too, until that entry is taken out or lowered on Glucose: then it comes back, alerting, at the next reading that
  still asks for carbs (#317). Its lines in
  `runs.jsonl` carry `"what": "carbs"` and what the grams came from: `lowInMinutes`, `lowest`, `bloodSugar`,
  `carbsOnBoard`, `line`, `lowThreshold`, `correctionFactor` and `carbRatio`.
- The Bolus panel's compare step (#123, #190, #243) shows Harmonic's own figure beside the pump's, worked out afresh with
  the pump's On board asked for as the step opens: the carbs entered over the carb ratio in force, plus Harmonic's correction,
  (Lowest less the target of the pump's calculator, #376) over the correction factor, less the uncovered insulin: the bolus insulin acting, less carbs on board
  over the carb ratio, never under zero (#295). With carbs on board not known, all the acting insulin comes off. The carbs of a
  bolus stopped partway count here by the share delivered, since he may be entering the rest now; Home's carbs on board has them in full. A Finish always
  takes off what is still acting of its own pre-bolus, and only the other insulin is set against carbs on board. Still needed
  takes all the acting insulin off, whatever the carbs. The correction can be under zero; Still needed, on the card and the
  Forecast page, cannot. The total stops at 0, and the correction shown is then cut so the column adds up.
  Each column adds up on screen: Carbs plus Correction is Insulin. A pre-bolus has no carbs, and the pump's correction goes
  down to the pre-bolus's own target. A Finish takes what is left of the pre-bolus, and of what was suggested below target since (#399), off the pump's dose; Harmonic's acting
  insulin already counts it, so its cell is blank.
  - Harmonic's bolus insulin acting, before the carbs' share, is every bolus, automatic ones too, and no basal, on the forecast's curve, which
    ends at 225 minutes. The pump takes off its On board: boluses and basal above or below the programmed rate, fading more
    slowly (Tandem gives 5 hours). So the two differ, most after a recent bolus.
  - Harmonic's carbs are shown as its total less its correction, so they can be 0.01 U from the pump's, which rounds down.

  The carbs are only priced; the forecast and the carbs on board never see them. With no answer the step gives
  the reason and no number. A bolus sent from the panel keeps it in `runs.jsonl` (`"what": "panel"`) under
  `harmonic`: `required`, `correction` (as shown, so it can be under zero), `uncovered` (lines without it took off all of `bolusInsulinActing`), `carbRatio`, `carbsOnBoard` and the figures an offer keeps, or `error`. Until #190 that
  was oref0's answer, under `oref0`.

## A stopped pump

While insulin is stopped on the pump, by him or by an alarm, the pump cannot give a bolus, so none is suggested (#379).

- The pump sends its home screen when that changes and is asked for it at each reading. Its basal icon says Suspend while insulin is
  stopped. That ends a live suggestion at once, and from then Deliver sends nothing, on the phone or the watch. If the phone has not heard
  of the stop yet, the pump itself refuses the bolus, which comes back Not sent.
- Suggestions come back at the first reading after insulin is back, alerting anew, one he dismissed before the stop too (#381).
- Carbs needed, its alerts, the forecast, carbs on board and the Bolus panel go on.
- **When the pump does not say** at a reading whether it is stopped, by no answer or a home screen with no basal icon, no bolus is suggested at that reading. A suggestion the pump may not be
  able to give is worse than one five minutes late. The other answers a bolus needs work the same way.
- The Forecast page reads No bolus, with the figures and no reason, as in a tuning round. Home shows nothing.

**Control-IQ setting basal to zero is not a stopped pump.** The pump has a different icon for that (zero basal), and Basal-IQ's own
suspend has another. Its log tells the two apart as well: a basal record's source is 0 (suspended) for a stop and 3 (Control-IQ) for
Control-IQ's zero. In 18 months of Connor's history, 226 of 229 runs of source 0 began within 6 minutes of a "pumping suspended" record, and
3 of 1,960 runs of Control-IQ's zero did. The store calls source 0 "algorithmDelivery (control-iq suspension)", which is the wrong name: those
rows are his stops. The app reads the icon and not the log, since the log comes up to five minutes late.

The icon's meanings are Tandem's own app's. One recorded pump exchange has a stopped pump showing Suspend. None recorded shows the
icon while Control-IQ holds basal at zero.

## Basal missed while it was stopped

The first suggestion after a stop he made himself can make up a part of the basal it missed (#378, `MissedBasal`). It is still one
suggestion with one Deliver, and nothing is sent without his tap. The rule, when it adds nothing and what it does not cover are in
[design/missed-basal.md](design/missed-basal.md).

- **Missed basal** is the profile's rate over the stop, less the rise in glucose since it began ÷ correction factor, never under zero. It is
  added to Still needed. Half of that is suggested, under every limit a suggestion has, and at most 30 minutes of basal.
- It stands for the readings of the first 15 minutes after insulin is back. Any bolus since then uses it up.
- The stop, a refill or site change and Exercise are read from the pump's history (`AdvisorHistory.stops`), which comes up to five minutes late. So around
  the end of a stop the phone asks for the newest records at the reading, and waits up to three seconds. While one is missing, nothing is added.
- The Forecast page says Missed basal and how much. The offer's line in `runs.jsonl` has `missedBasal`, in units, and
  `withoutMissedBasal`, the hundredths it would have suggested, so that real outcomes can be reviewed.

## After a pre-bolus

While a pre-bolus is pending, a suggested bolus brings the forecast's lowest point down to the target that pre-bolus was given with, not to the
profile's (#399, [ADR 399](adr/adr-399-pre-bolus-target.md)). That is Settings' Pre-bolus target, 80 unless he changed it, or the one he typed for it. One over the
profile's changes nothing.

- It lasts up to 30 minutes from the pre-bolus being sent, less when its Finish is sent or its X tapped. Undo after the X brings it back, until the same time. Any
  bolus sent from the app since, other than a suggestion, ends it for good, also one the pump has not answered for.
- A suggestion worked out for that target goes with it: from Home at once, and Deliver then sends nothing. The next reading has the usual target. Starting,
  ending or bringing back a pre-bolus ends whatever is suggested then.
- What counts as low stays the profile's: 75 with a target of 110, whatever the pre-bolus aims at. So do Max on board, Largest, the half, the
  wait after a bolus, and what Mute, Exercise, a stopped pump and a tuning round do.
- The pre-bolus counts in full as insulin acting, like any bolus. So more is suggested only when the forecast's lowest point stays over the lower target
  with it counted.
- Carbs needed has no card and no notification, as with its switch off. A reading that asks for carbs still stops the bolus, and the
  Forecast page says what it asked for.
- Finish takes off what the suggestions he delivered put below the usual target, as it does the pre-bolus's own part. So the meal comes to the same
  insulin, given earlier. Of each suggestion that is what goes past the insulin still needed, as it was worked out, to reach the profile's target. It is counted
  on the dose he sent, once the pump is known to have it, and less what the pump reports it did not deliver. Dismissed ones, ones not sent, and ones at the usual
  target have none. One delivered while a Finish is open sends that Finish back to be worked out again, also when the 30 minutes ran out or the app started again in between.
- The two together are never more than the pump's On board less what its calculator already took off, so what is no longer acting is not taken off. The pre-bolus's part
  comes first, and the suggestions' part is never more than the dose has left. The Finish panel has a line for it, Suggested, "below target", only when it takes something off. The watch adds it to its Pre-bolus row.
- `files/harmonic-prebolus/runs.jsonl` has a `suggested` line for each one he tapped Deliver on while the pre-bolus is pending: `bolusId`, `hundredths` and `belowTarget`. The
  Finish's `preBolusLine` is all that came off, for both. The offer's figures have `neededToUsualTarget`, and its `delivered` line `belowTarget`, of the size suggested.

## Exercise

While Control-IQ's Exercise is on, Control-IQ aims higher than the profile's target, which a suggested bolus aims at. So none is suggested (#376).

- The pump gives its activity in its Control-IQ answer, which the phone asks for at each reading, in its refresh every five minutes, and
  when the pump says its home screen or Control-IQ changed. An answer of Exercise ends a live suggestion at once, and from then Deliver
  sends nothing, on the phone or the watch. Whether the pump says so by itself when Exercise starts has not been seen. If it does not, a
  suggestion can stay up, and be delivered, until the next refresh or reading.
- Suggestions come back at the first reading after Exercise ends, alerting anew.
- Carbs needed, its alerts, the forecast, carbs on board and the Bolus panel go on. The forecast was fitted on no Exercise session, and
  Carbs needed uses it.
- **When the pump does not say** its activity at a reading, by no answer or a number PumpX2 does not know, no bolus is suggested at that reading.
- The Forecast page reads No bolus and "Exercise on", with the figures, only when the pump said that Exercise is on and there was an
  amount to hold back. The reason stands until the next reading. When the pump did not say, there is no reason. Home shows nothing.

## The record of decisions

Each new reading leaves one decision in `files/harmonic-decisions/` on the phone, whether or not anything was offered
(`DecisionRecord`, #386, [ADR 386](adr/adr-386-decision-record.md)). There is a file of JSON lines for each UTC day, compressed once the day
is over. Nothing deletes them, no screen reads them, and they are not in the problem report. They hold real health data: never commit one.

A decision has:

- when it was decided, when the reading was taken, whether it was new or worked out again because the pump rejected it, the app's commit and the phone's zone;
- all the rules were given (`Moment`, `SuggestionInputs`): 12 hours of readings, insulin and carbs, the profile, the limits, and what the pump said at this reading.
  `moment.inputs.preBolus` is a pending pre-bolus's target and when its 30 minutes are up; without it the target was the profile's (#399). The target used is in the answer's figures too;
- when the pump was asked, unless it was not connected, and its last On board with the time it gave it. One from before the pump was asked was not used, and `moment.onBoard` is then missing;
- the Boluses switch and whether a tuning round was running;
- both answers whole, or why nothing was worked out, and whether a bolus had started before or meanwhile;
- the ids of the suggestion and Carbs needed that came of it, and whether each was dismissed or muted (`quiet`);
- or, when something threw first, only the times and the error.

`Decision.silence` gives the one reason no bolus was notified. `PRE_BOLUS_PENDING` is only in decisions from before #399, when a pre-bolus stopped everything. A suggested bolus that was muted has `MUTED`. In a decision of version 1, from before Mute,
one held back by Control-IQ's Sleep has `SLEEP`. In Exercise it is `EXERCISE`, or `EXERCISE_UNKNOWN` when the pump did not say its
activity, when there was an amount to hold back. Otherwise it is the reason there was none, and `moment.exercising` still has what the pump said.

**To copy them off the phone.** A release build does not let its files be read. Put a debug build of the installed commit over it first, then copy, outside the repository:

```bash
adb exec-out run-as com.harmonichq.android tar -c -C files harmonic-decisions > ~/decisions.tar
```

**To work them out again**, unpack that, check out the commit the decisions were made under, and run:

```bash
./gradlew :harmonic-suggestions:test --tests '*DecisionReplayTest' -Pharmonic.decisions=$HOME/harmonic-decisions -i
```

It prints how many there are, how many came out the same, how often each reason was given, and each that differs with its time and commit. It fails when one differs.
A line that a stop cut off is counted as one that could not be read. A compressed day that is damaged stops it, by name. Delete the copy when done, and
`harmonic-suggestions/build`, whose test report has the figures of any that differ.

**To follow an offer to the pump:** the decision's `suggestion.id` is the `id` of its lines in `runs.jsonl`. The `delivered` line there has the `bolusId` it was sent
under. That id's line in `files/harmonic-bolus/requests.log` has the pump's own number for the bolus, which its history uses. For Carbs needed, `carbsNeeded.id` is the `id`
of the lines with `"what": "carbs"`. Where carbs he logged answered it, the `dismissed` line has the entry's time and grams, `answeredAt` and `answeredGrams`. When he had
dismissed it before, a line of its own kind, `answered`, has them.

## What Harmonic cannot see

- **A pump taken off but left running**: its history has basal he never got, so nothing is made up for it.
- **Temp targets**: Tandem has none that Harmonic reads. Control-IQ's Sleep and Exercise
  change its own targets, not the profile's.
- **Profile changes between captures**: the store captures the profile about hourly, so a
  change is seen up to an hour late.

## Checks

Run them with `./gradlew :harmonic-suggestions:test`. Every value in them is made up.

- `ForecastSuggestionOracleTest`, `GlucoseStatusTest` and `ScheduledTest` hold the
  copied formulas to the answers oref0 v0.7.1 gave on the same inputs. The answers are written down in the
  tests. The last commit that ran oref0 beside them, and so proved each one, is "Write down the answers oref0
  gave that Harmonic's copies are checked against" (#190).
- `CarbsRequiredTest`, `CarbsOnBoardTest` and `ForecastSuggestionTest` check each rule, worked by hand, and
  `SuggestionsTest` what the phone makes of the answers.
- `InputsNowTest` changes the phone's zone, daylight saving and the pump's clock under a made-up
  pump, and has a case for each reason nothing is suggested. `SuggestionHistoryTest` checks the store reader.
- `DecisionRecordTest` keeps a decision for each reason nothing is suggested, and works each out again.
- `ForecastReplayTest` works Carbs needed and the bolus out just after each reading in a store's history, open
  loop. It runs only when given a store; its comment has the command. What it writes is Connor's and stays on his Mac.
