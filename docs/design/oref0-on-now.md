# oref0 on Now (issue #166), with Harmonic's forecast (issue #177) — design lock
Status: locked 2026-12-21 by Connor; #177's changes locked the same day; the chart's (#205, #209) on 2026-12-22
Embodiment: shipped (revise). It changes Now in [harmonic-app.md](harmonic-app.md), whose rules hold for everything not named here.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: `mockups/now/on1-now.png` and `on2-page.png` (the sets); each state at full size in [OrefOnNowDesign](https://github.com/harmonichq/harmonic-diabetes/tree/39be7fd8/harmonic-ui/src/test/snapshots/roborazzi/OrefOnNowDesign), at a commit on main. With Harmonic's forecast (#177): `mockups/now/on3-forecast.png` and [ForecastOnNowDesign](https://github.com/harmonichq/harmonic-diabetes/tree/39be7fd8/harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowDesign). A state drawn only for #166 keeps its layout and takes the names below. Every value in these is made up: the target, correction factor and basal rate in the #177 pictures were picked for them and come from no pump; they show no carb ratio. The chart with the pump's forecasts and Lowest (#205): `mockups/now/on4-pump-forecast.png`, from three real cycles, and the `forecast_*` pictures in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.

## What the figures are (#177)
Suggestions are worked out from Harmonic's own forecast, no longer oref0's.
- **Lowest** (Now) and **Lowest in the next 2 h** (the page): the lowest point of Harmonic's forecast from 5 to 120 minutes ahead, mg/dL.
- **Still needed:** Lowest less Target, divided by the profile's correction factor, less Bolus insulin acting; never under 0.00. As drawn: (164 − 100) ÷ 40 − 0.70 = 0.90 U. The suggested amount is smaller, held by oref0's sizing limits.
- **Bolus insulin acting:** every bolus still working, on the faster curve the pump's own controller uses. It can differ from Now's On board, usually well below it, because that also counts basal above or below the profile, on a slower curve.
- None of these is oref0's, which is removed (#190): Carbs on board, Carbs needed (its card and its figures, Lowest and Low in: amended 2026-12-22, #214) and the Bolus panel's comparison are Harmonic's own too. A suggestion needs no other answer than Harmonic's: it makes the checks it took from oref0 itself, and needs that Carbs needed could be worked out and asks for no carbs (ADR 177, ADR 190).

## The row on Now
Under On board, Bolus and Basal: "Forecast" over **No bolus**, **Lowest**, **Carbs on board** (oref0's cob), and a chevron. A tap opens the Forecast page. It takes about 73 dp from the chart's height and displaces nothing else. "No bolus" rather than "no change": oref0 often asks for a basal change, which Harmonic cannot make.

| State | What stands there |
| --- | --- |
| Its switch off in Settings | The row, never the card: "Forecast" over 0.30 U, or over 15 g carbs, with no button and no notification. |
| Suggestion live, Sleep included | The Suggested card, in the row's place. Its figures are Lowest and Still needed, and gain the chevron. In Sleep there is still no notification. |
| Carbs needed live | The Carbs needed card, likewise. |
| Either one dismissed | The row: "Forecast" over 0.30 U, or over 15 g carbs, with no button. |
| Pre-bolus pending | The pre-bolus card, as today. No row. |
| First answer being worked out | A turning ring. Later answers replace the last one in place. |
| Pump not connected, old or no reading, bolus running or unanswered | Grey "Paused". Now already says why. |
| oref0 failed, or its inputs or the forecast could not be read | Amber "No answer". |

An answer is dropped when its reading turns old (10 minutes), or when a state above replaces it.

## The Forecast page
Opened from the row or a card's figures; Back returns to Now. Read only, but for Deliver and Log (amended 2026-12-25, #366). From the top:
- **The answer:** when it ran ("2:27 PM, 3 min ago"); No bolus, Suggested 0.30 U or Carbs needed 15 g; a short reason; Lowest in the next 2 h with Still needed or, for carbs, with Low in (amended 2026-12-22, #214). Paused and No answer give their cause instead, and nothing follows; while the first answer is worked out, a turning ring stands there.
  - Causes of Paused: Pump not connected · Old reading · No reading · Bolus running · Bolus not answered. No answer gives oref0's error, or what could not be read.
  - Deliver or Log stands under the amount, right of the short reason, while the suggested bolus or Carbs needed is current, dismissed or not (amended 2026-12-25, #366). They are the Now card's buttons and do what those do.
- **Short reasons, first that fits:** Heading low (it asks for carbs) · Heading below target · Missed basal (a part of the dose makes up for a stopped pump; amended 2026-12-26, #378) · Heading above target (it suggests a dose) · Exercise on (Control-IQ's Exercise held a dose back; amended 2026-12-28, #376) · Max on board reached · Bolus just given · Nothing needed (Still needed is 0.00; amended 2026-12-22, #251). If none fits, there is no short reason.
- **In Sleep, with Boluses on:** a row, Notifications, Off for Sleep.
- **Used:** Blood sugar, Lowest forecast, Target, Correction factor, Bolus insulin acting, and Missed basal when some was added (amended 2026-12-26, #378).
- **From oref0:** Carbs on board. Its own text is not shown.

## Settings → Suggestions
Today's Suggested boluses page, renamed because it covers carbs too. **Boluses** and **Carbs**, a switch each: on, its card and its notification; off, neither. Then Max on board and Largest, then Forecast on chart. The row on Now has no switch: it is there whatever these say, so oref0 always runs. Nothing on the page dims, because the row uses both limits even with Boluses off. The Settings row reads Boluses and carbs, Boluses, Carbs or Off. At the update both switches take the old one's value.

## Forecast on Now's chart
**Forecast on chart** is a switch on Settings → Suggestions: off until he turns it on, then remembered. On, the 3h and 6h charts run two hours past now, whose time label turns bright. 12h and 24h never change. With no current answer the chart is today's.
- **The pump's forecast (#205, #209):** Harmonic's line as far as 30 minutes, solid and blue, with a dot at 15 and at 30 minutes. The dots are Harmonic's model of the pump's forecast, not the pump's own values, so they show at once and whenever the line shows.
- **How close they run:** on Connor's phone, over 290 cycles, the model was 0.08 mg/dL from the pump's own forecast in the median case and 0.42 at nine in ten. It can be further off: in one of the three cycles pictured, the pump's 30-minute forecast was 137 and the dot is at 134.
- **Harmonic's forecast:** one dashed line, fainter, from the 30-minute dot to two hours.
- Both are named above the plot: Pump's forecast, and Harmonic's forecast.
- **Lowest (#205):** a ring on the line where Harmonic's forecast is lowest, with "Lowest 132" under it: the Forecast row's figure, never worked out again. Under 40 it reads "Lowest <40". Where the reading's dot or one of the two blue ones is in the ring's way, there is no ring: a thin line points to that place from the label, set below and to the right.
Left out: every oref0 line.

## Must survive
- oref0 cannot dose. Only Connor's Deliver sends, on Now or, since 2026-12-25 (#366), on the page, with every check it has on Now.
- The Suggested, Carbs needed and Pre-bolus cards, their buttons and notifications, as locked.
- Bolus stays Now's one filled button. With the forecast off, the chart draws exactly what it does today.

## Replaces in harmonic-app.md
- 2026-12-17: "No, don't mess with now. I'm not trying to see a forecasted line." and "Now's chart stays as it shipped: no forecast, no ring, no hour past the reading." Now a switch, off by default. There is still no ring.
- Suggested boluses, Now: "The chart is unchanged: it draws no forecast (amended 2026-12-17)." The same.
- Suggested boluses: "Not shown: oref0's reason text, its other forecasts, its temp basal, its own insulin and carbs on board (except on the Bolus panel's compare step: amended 2026-12-18, #123)." Its carbs on board show on the row and the page. The rest is again not shown (#177).
- 2026-12-17: "The tap-to-open panel (`mockups/now/sg2-why.png`) is dropped". A page now opens, and the card still shows its figures without a tap.
- Suggested boluses and Carbs needed, Dismiss: "hides the suggestion on Now" and "hides it on Now". The card and its button still go; the amount stays on the row.
- Suggested boluses, "None while: Suggestions is off", and Settings: "a "Suggested boluses" row under Tandem Source, reading On or Off" with its page: Settings → Suggestions, above. Off stops the card and the notification, not oref0.
- Carbs needed: "There is no switch of its own: Suggestions turns both on and off." It has its own.
- Suggested boluses, Now: "Heading to (oref0's eventual BG, mg/dL) and Still needed (oref0's insulinReq, U)". Lowest, and Still needed as worked out above (#177).

## Open, not locked
- Connor has asked for research into Harmonic's own carbs on board (issue #185). It may later change "From oref0".

## Amendments
- 2026-12-21 Connor, relayed by the coordinator: the decisions that kept oref0's detail off Now are reopened.
- 2026-12-21 The coordinator approved the structure, standing in for Connor: "No bolus" for "no change", and no zero-basal line. After a cold critique the third line's name changed from "Rise", because it can fall, and the dismissed row names oref0 rather than reading "Suggested".
- 2026-12-21 Connor, shown the row, a suggestion, the page and the forecast on Now: "Looks good. Forecast off by default is definitely good." On its switch standing on the oref0 page: "Seems kind of silly to have it on this screen. Like, but we have a setting screen." It moves to Settings → Suggested boluses.
- 2026-12-21 Connor, on one switch for the row and the suggestions: "I want to be able to see the row with suggestions turned off, I want to have separate suggestion switches for carb entry and boluses" (he typed "road"). The page's new name, and the row having no switch, are the design's, not his words.
- 2026-12-21 Connor, shown the Suggestions page and Now with both switches off, the row standing with its amount and no button: "Looks good".
- 2026-12-21 (#177) Connor, relayed by the coordinator, shown the row, a suggestion, the page and the chart with Harmonic's forecast: "I like this", then "I'm cool with that lowest number, that's great. I say lock those designs."
- 2026-12-21 (#177) The coordinator's reading, not Connor's words: asked "Locked, with oref0's text dropped from screen 3?", his answer is taken to cover dropping that text.
- 2026-12-21 (#177) The coordinator, after the lock: the page's "On board 2.45 U" became "Bolus insulin acting", because the dose is not worked from Now's figure, and Still needed now takes it off. The made-up target, correction factor, basal rate and the figures worked from them were changed too. Connor has not been shown these changes.
- 2026-12-21 (#177) The coordinator, after the lock: the page has no "From oref0". Carbs on board is the last row of Used, and stays oref0's figure until #190. Notifications, Off for Sleep, is not shown with Carbs needed, which notifies in Sleep too.
- 2026-12-22 (#190) Approved by the coordinating session: Carbs needed (its card, Heading to and Low in) and Carbs on board are Harmonic's own, wherever this page says they are oref0's. The Bolus panel's comparison is Harmonic's own too, and oref0 is removed. No answer no longer gives oref0's error: it says what could not be read or worked out. Heading to on the page reads "<40" under 40, as on the card.
- 2026-12-22 (#190) oref0 is removed from the app. The module that held it, `harmonic-oref`, is now `harmonic-suggestions`, and `docs/oref0.md` is now [suggestions.md](../suggestions.md).
- 2026-12-22 (#205) Connor, relayed by the coordinator, shown a picture of each: the chart draws the pump's own two forecasts apart from Harmonic's line, and marks Lowest. This ends "any mark for Lowest" being left out, and "one dashed line" while the pump's are there. The two names above the plot are the build's, not his words.
- 2026-12-22 (#205) Connor, shown a ring moved off the line to clear the reading's dot: "when the ring for lowest is sitting off of the line it looks silly", then "maybe use a line pointing instead? like they use for Delaware on maps of the US". A thin line now points there. On the result: "locked".
- 2026-12-22 (#205) The chart's pictures use three real cycles of Connor's, values only, by his word: "I don't care what enters the repo" (docs/HARMONIC.md).
- 2026-12-22 (#209) Connor, after the dots from the pump's history did not appear in four minutes on his phone: "We've reconstructed the formula that brings those numbers. Rather than relying on the pump, let's use the formula. We'll have the values instantly, and we know that they're pretty close." The dots are now the line's own points, and the line is never drawn without them.
- 2026-12-22 (#214) Connor, relayed by the coordinator, after the chart said Lowest 63 while the Carbs needed card said Heading to <40: Carbs needed is worked out from Harmonic's forecast, with no arithmetic copied from oref0. Heading to is gone from the card, the page and the notification. **Lowest** stands in its place: the lowest point of the forecast, the chart's own figure. Low in is when that forecast goes low. Every Lowest reads "<40" under 40: the card, the row, the page, the chart and the comparison's "heading to". A card still up after a bolus is worked out again with the chart, silently, or goes when no carbs are needed any more. Connor has not been shown the new card. Pictures: `now_carbsNeeded` and `page_carbsNeeded` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
- 2026-12-22 (#238) The Suggested, Carbs needed and Pre-bolus cards are redrawn as one card, and a bolus going out, or with no answer, has it too, in the row's place: [now.md](now.md) wins over this page on them. "Low in" and "needed" open the Forecast page, not the whole of a card's figures.
- 2026-12-22 (#238) The Forecast row is gone, and [now.md](now.md) wins over The row on Now and Forecast on Now's chart here. Lowest on the chart opens the Forecast page: under its ring with Forecast on chart on at 3h and 6h, and at the right edge otherwise, 12h and 24h included. With no Lowest, "Forecast" over Paused, No reading or No answer stands there and opens it too; so does a turning ring for a first answer. The cards no longer give Lowest, carbs on board stand beside the reading, and the two names above the plot are gone.
- 2026-12-22 (#251) The page does not say "Nothing needed" when the reading could not be used, or carbs could not be worked out: it says No answer, with when it ran, also where another reason would have stood, such as Max on board reached. The coordinator's call, not Connor's. The builder's calls: it gives no cause, because the page has no words for these, and no figures follow, since "Still needed 0.00 U" would say the same thing. Picture: `page_notChecked` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
- 2026-12-25 (#366) Connor, relayed by the coordinator: "If I dismissed a forecast but then I click into the forecast on my phone, I should still get the actions I can take." The page offers Deliver or Log under the amount it states, dismissed or not. This ends "the page has no Deliver". After a dismiss nothing comes back on Now, in the notifications or on the watch, and nothing alerts; their Deliver still refuses a dismissed one. A dismissed one that comes back Not sent is still dismissed.
- 2026-12-25 (#366) The builder's calls, not Connor's, each the one that offers less: with Boluses or Carbs off there is no button, though the page still states the amount; there is none while the page is Paused, so Log is then on Now's card alone; there is no Deliver while a tuning round is on Now, its first steps included; and once carbs are logged for a Carbs needed, dismissed or not, Log goes until that entry is taken out or lowered on Day, or Carbs needed starts again. Delivering a dismissed suggestion does not undo the dismiss: later ones stay off Now, silent, until a reading has nothing to suggest. Pictures: `page_suggested`, `page_suggested_deliveryOff`, `page_carbsNeeded` and, with no button, `page_suggested_bolusesOff` and `page_carbsNeeded_carbsOff` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
- 2026-12-26 (#381) Connor, relayed by the coordinator: Dismiss hides a suggested bolus until the next reading only, which brings it back, alerting, if it still suggests insulin. This ends "later ones stay off Now, silent, until a reading has nothing to suggest" for the bolus. Until that reading a dismissed one is on the page alone, as before. Carbs needed is unchanged.
- 2026-12-26 (#378) Connor, relayed by the coordinator: a suggested bolus after a stop he made can include basal missed in it. The page says so with the reason Missed basal and a row under Used; nothing else has new words. [missed-basal.md](missed-basal.md) has the rule. Picture: `page_suggested_missedBasal` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
- 2026-12-28 (#376) No bolus is suggested while Control-IQ's Exercise is on. Connor, asked whether the page should say it when Exercise holds a bolus back: "Use "Exercise on"". Asked whether Now should stay silent while Exercise is on: "Keep Now silent". The page reads No bolus and Exercise on, with the figures as ever. When the pump did not say its activity there is no reason. Connor approved the words, and has not been shown the page with them. Picture: `page_exercise` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
- 2026-12-28 (#377) Harmonic mutes its own notifications between two times, whatever the pump's Sleep says. This ends "In Sleep, with Boluses on: a row, Notifications, Off for Sleep" and "In Sleep there is still no notification". Connor, shown two times named Bedtime and No bolus alerts until: "no that's silly, it should just have a quiet hours option, and if enabled it shoudl have start and end. don't say bedtime and stuff." On carbs: "communicate somehow that "quiet hours" doesn't stop carb suggestions from going through??", then "or make that an option honestly. I'd probably leave it off." Shown that option as a row under End: "redesign based on the new requiremetns, you've just been tacking shit on". On the name: "is there another phase for "quite hours" I just kind of hate it". On the result, below: "Locked". Pictures, with made-up values: `mockups/now/mt1-mute.png` and `mt1-mute-states.png`.
  - Built pictures: `settings_muteOn`, `settings_mute`, `settings_muteOff`, `settings_muteStart`, `settings_muteEnd` and `page_muted` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
  - **Settings → Suggestions** gains one card, between Max on board/Largest and Forecast on chart: the row Mute, reading "11:00 PM to 9:00 AM" or Off. It opens the Mute page. The rest of the page stays as it is.
  - **The Mute page:** the switch Mute, with Start and End under it, then a card with Mute bolus notifications and Mute carb notifications. With Mute off, only its switch stands there. Mute bolus notifications starts on and Mute carb notifications off, so Carbs needed notifies unless he chooses otherwise.
  - Turning off the second of the two turns Mute off, so that Mute is never on with nothing muted. Turning Mute on with both off mutes boluses and not carbs. (design)
  - Start and End open Android's own time picker, in the shape, colors and buttons of the app's dialogs. OK is dark while the time equals the other one. (design)
  - What is muted still shows on Now, with its buttons. If it still stands at End, it notifies then, once: one that had alerted before Start comes back silently. (design)
  - **The Forecast page:** Notification, "Muted until 9:00 AM", under a suggested bolus or a Carbs needed that is muted. With nothing suggested there is no row. (design)
  - After the update Mute takes the pump's Sleep schedule once: on, with its times. With no schedule there it is off, and starts at 11:00 PM and 7:00 AM when he turns it on. The overnight tests are offered within an hour of Start, and from 10 PM to midnight with Mute off. (design)
