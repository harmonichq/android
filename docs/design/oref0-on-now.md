# oref0 on Now (issue #166) — design lock
Status: locked 2026-12-21 by Connor
Embodiment: shipped (revise). It changes Now in [harmonic-app.md](harmonic-app.md), whose rules hold for everything not named here.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: `mockups/now/on1-now.png` and `on2-page.png` (the sets); each state at full size in `harmonic-ui/src/test/snapshots/roborazzi/OrefOnNowDesign/`, drawn by the design-only `OrefOnNowDesign.kt`. Every value is made up.

## The row on Now
Under On board, Bolus and Basal: "oref0" over **No bolus**, **Heading to** (its eventual BG), **Carbs on board** (its cob), and a chevron. A tap opens the oref0 page. It takes about 73 dp from the chart's height and displaces nothing else. "No bolus" rather than "no change": oref0 often asks for a basal change, which Harmonic cannot make.

| State | What stands there |
| --- | --- |
| Its switch off in Settings | The row, never the card: "oref0" over 0.30 U, or over 15 g carbs, with no button and no notification. |
| Suggestion live, Sleep included | The Suggested card, in the row's place. Its figures gain the chevron. In Sleep there is still no notification. |
| Carbs needed live | The Carbs needed card, likewise. |
| Either one dismissed | The row: "oref0" over 0.30 U, or over 15 g carbs, with no button. |
| Pre-bolus pending | The pre-bolus card, as today. No row. |
| First answer being worked out | A turning ring. Later answers replace the last one in place. |
| Pump not connected, old or no reading, bolus running or unanswered | Grey "Paused". Now already says why. |
| oref0 failed, or its inputs could not be read | Amber "No answer". |

An answer is dropped when its reading turns old (10 minutes), or when a state above replaces it.

## The oref0 page
Opened from the row or a card's figures; Back returns to Now. Read only. From the top:
- **The answer:** when it ran ("2:27 PM, 3 min ago"); No bolus, Suggested 0.30 U or Carbs needed 15 g; a short reason; Heading to with Still needed (never under 0.00) or, for carbs, Low in. Paused and No answer give their cause instead, and nothing follows; while the first answer is worked out, a turning ring stands there.
  - Causes of Paused: Pump not connected · Old reading · No reading · Bolus running · Bolus not answered. No answer gives oref0's error, or what could not be read.
- **Short reasons, first that fits:** Heading low (it asks for carbs) · Heading below target · Heading above target (it suggests a dose) · Max on board reached · Bolus just given · Nothing needed (Still needed is 0.00). If none fits, there is no short reason.
- **In Sleep, with Boluses on:** a row, Notifications, Off for Sleep.
- **Used by oref0:** Blood sugar, On board, Carbs on board, Target, Carb ratio, Correction factor. Its On board counts basal too, so it can differ from Now's.
- **"oref0's own text, advice only",** then its text word for word. The heading is needed: oref0 writes "Microbolusing 0.3U" and "setting 60m zero temp" as if done, and neither is. It is the one place its sentences and its basal wording show.

## Settings → Suggestions
Today's Suggested boluses page, renamed because it covers carbs too. **Boluses** and **Carbs**, a switch each: on, its card and its notification; off, neither. Then Max on board and Largest, then Forecast on chart. The row on Now has no switch: it is there whatever these say, so oref0 always runs. Nothing on the page dims, because the row uses both limits even with Boluses off. The Settings row reads Boluses and carbs, Boluses, Carbs or Off. At the update both switches take the old one's value.

## Forecast on Now's chart
**Forecast on chart** is a switch on Settings → Suggestions: off until he turns it on, then remembered. On, the 3h and 6h charts run two hours past now, whose time label turns bright. Up to three lines start at the reading, each with its own colour and dash, named above the plot: **Insulin only**, **With carbs** (the carbs on board) and **On trend** (the present unexplained rise or fall, fading; oref0's unannounced-meal line). A line oref0 does not give is left out. 12h and 24h never change. With no current answer the chart is today's.
Left out: oref0's zero-basal line, because Harmonic cannot cut the basal; and any mark for Heading to, which matched no forecast's end in 399 of 625 suggestions (2026-12-17).

## Must survive
- oref0 cannot dose. Only Connor's Deliver sends; the page has no Deliver.
- The Suggested, Carbs needed and Pre-bolus cards, their buttons and notifications, as locked.
- Bolus stays Now's one filled button. With the forecast off, the chart draws exactly what it does today.

## Replaces in harmonic-app.md
- 2026-12-17: "No, don't mess with now. I'm not trying to see a forecasted line." and "Now's chart stays as it shipped: no forecast, no ring, no hour past the reading." Now a switch, off by default. There is still no ring.
- Suggested boluses, Now: "The chart is unchanged: it draws no forecast (amended 2026-12-17)." The same.
- Suggested boluses: "Not shown: oref0's reason text, its other forecasts, its temp basal, its own insulin and carbs on board (except on the Bolus panel's compare step: amended 2026-12-18, #123)." Its text and its on-board figures show on the page, carbs on board on the row, forecasts by the switch. Its temp basal shows only inside its own text.
- 2026-12-17: "The tap-to-open panel (`mockups/now/sg2-why.png`) is dropped". A page now opens, and the card still shows its figures without a tap.
- Suggested boluses and Carbs needed, Dismiss: "hides the suggestion on Now" and "hides it on Now". The card and its button still go; the amount stays on the row.
- Suggested boluses, "None while: Suggestions is off", and Settings: "a "Suggested boluses" row under Tandem Source, reading On or Off" with its page: Settings → Suggestions, above. Off stops the card and the notification, not oref0.
- Carbs needed: "There is no switch of its own: Suggestions turns both on and off." It has its own.
- Bans: "No sentence explains it" gains one exception, oref0's own text.

## Amendments
- 2026-12-21 Connor, relayed by the coordinator: the decisions that kept oref0's detail off Now are reopened.
- 2026-12-21 The coordinator approved the structure, standing in for Connor: "No bolus" for "no change", and no zero-basal line. After a cold critique the third line's name changed from "Rise", because it can fall, and the dismissed row names oref0 rather than reading "Suggested".
- 2026-12-21 Connor, shown the row, a suggestion, the page and the forecast on Now: "Looks good. Forecast off by default is definitely good." On its switch standing on the oref0 page: "Seems kind of silly to have it on this screen. Like, but we have a setting screen." It moves to Settings → Suggested boluses.
- 2026-12-21 Connor, on one switch for the row and the suggestions: "I want to be able to see the row with suggestions turned off, I want to have separate suggestion switches for carb entry and boluses" (he typed "road"). The page's new name, and the row having no switch, are the design's, not his words.
- 2026-12-21 Connor, shown the Suggestions page and Now with both switches off, the row standing with its amount and no button: "Looks good".
