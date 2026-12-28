# Tuning pages and the other rounds (issues #222, #223, #224, #225) — design lock
Status: locked 2026-12-23 by Connor, shown `rounds-lock-1` to `rounds-lock-6`: "honestly, yeah, sure. ... If there's any issues, I'll ask for them to be changed later". He reserved changes for after he has seen it built.
Embodiment: shipped (revise)
Stack: Jetpack Compose, the app's own components (screen-grain review, no sync)
Frames: 360x780
Button sizes: 5
Pictures: six, in `mockups/now/`, drawn by `mockups/rounds.py`. Pages longer than 780 dp are drawn whole and scroll. Every value is made up; no number in a picture is a rule.

Extends [tuning.md](tuning.md), which holds for everything not named here; "Replaces in tuning.md" lists what this page changes. About Now, [now.md](now.md) (#238) wins, so what "Needed in now.md" lists has to be taken up there before it is built. Readings and weights are [ADR 229](../adr/adr-229-correction-factor-estimate.md)'s, rounds [ADR 220](../adr/adr-220-round-skeleton.md)'s, and flat, low, level and what blocks Start [ADR 221](../adr/adr-221-carb-rise-test.md)'s.

**Who decided:** each rule ends in (Connor), (coordinator) or (design). Connor's words are at the end, under the same names. Neither of the other two has been put to Connor as a question; the pictures show them.

## Navigation
- Insights — the bottom tab; at its top two tabs of its own, Patterns and Tuning, changed by a tap (Connor, 2026-12-23, "Amendments")
- Tuning — a row for each setting, which opens that setting's page; a suggestion's line opens it with that suggestion chosen (Connor: a page for each setting; the line: design)
- Overnight basal, Carb ratio, Correction factor — a setting's page; Back returns to where it was opened from (design)
- A row under Readings — that source's readings, one by one; Back returns to the setting (design)

## Screens
**The band** is one drawing on every surface. (Connor: the band)
- Blue is the measured range. The pump's value is a white line, always in the middle, with 60 % either way; a band that goes further is cut at the edge. (design)
- The tighter the ±, the more solid the blue. (design) Clear of the line is a disagreement. No word says that a setting is right. (Connor: the band; Connor: the old card)
- No reading: the dotted line, the pump's value and "No data".
- Where the pump has different values over the band's hours, their middle is the centre, a line stands at the lowest and at the highest, and the label reads "0.80 to 0.90". (design)

**Tuning, the page of cards,** is gone: the Tuning tab lists the settings (2026-12-23, "Amendments"). It had Overnight basal, Carb ratio, Correction factor, in that order. Each card: name and chevron; Start test, on Carb ratio and Correction factor; Measured, the range and the count; the band. Not here: Done, Snooze, switches, sources, which are on the setting's page.
- **Suggested** and the value, only while there is a suggestion. With several, or one for daytime hours, the hours of the first stand there and "+2" for the rest: "12 to 2 AM +2". (design)
- The count reads nights, meals or tests, and "35 readings" once Carb ratio has both meals and tests. Weak readings are not in it. (design)

**A setting's page** has three cards. Since 2026-12-23 [tuning.md](tuning.md), "A setting's page: its band and its Tests card", changes how the readings stand in the band and what the Tests card says, and wins where this differs.
1. **Measured**, the range; **Estimate** with its ±; the band, larger, with a dot for each reading in the range, weak ones too, and a blue line at the estimate; a dot outside the band is greyer, as Insights draws it today. **Goal ±10 %** is a bracket as wide as a well-measured band would be. There is no other progress bar. (Connor: a page for each setting; the bracket is the design's) Above 15 readings the dots are small. (design)
   - One suggestion: old → new, Snooze and Done, in this card.
   - Several: their own card, **Suggested**, a row each with its hours and Done. The chosen row has the raised ground, Snooze and the filled Done. The first card and Readings are that row's hours. A tap on a row chooses it. (design)
   - A suggestion made on lows alone has no Measured, Estimate or band of its own: "No data" stands there, and its lows are the row "Lows" under Readings. (design)
2. **Readings:** a row for each source that has any: count, value, chevron. (Connor: a page for each setting) A source not counted is grey and says "Not counted".
   - Overnight basal: Test nights, Everyday nights. Carb ratio: Tests, Everyday meals. Correction factor: Carb-rise tests, Overnight corrections, After-test corrections, Rescue carbs.
   - A source's page lists its readings, newest first: date and time, what it was made of, its value. Nothing on it can be changed. (coordinator: no control for a single reading)
3. **Tests:** the setting's test and its controls. (Connor: a page for each setting)
   - **Ask to test at bedtime,** off until he turns it on: Overnight basal, and Correction factor for the Overnight correction. Correction factor's names its round, Overnight correction. It is dark until the two latest counted Test nights each had a small drift, with "After 2 test nights" in grey under it. (coordinator) From then he can turn it on; while any overnight rate on the pump is outside Overnight basal's whole-night range it says "Overnight basal outside range", and nothing is offered. (design) Carb ratio has none.
   - **Start test:** Carb-rise test and Carb ratio, with how long it takes. Overnight basal has none: it can only start at bedtime. (design)
   - **Fast carbs,** 15 g or 20 g: what the start panel opens on. It starts at 15 g for the Carb-rise test and 20 g for Carb ratio, whose bolus holds the rise down. The panel can still change it for one test. (design)

**Insights, Tuning.** A tab of Insights: a row for each setting, on the canvas, with no title and no filled card round them. (Connor, 2026-12-23, "Amendments") Each setting: its name, its range, its band, small, with no words under it. Under it a line for each suggestion, with its hours, old → new and a tinted Done. Swiping it left snoozes it, as today. (design, from the band)

**A round's report** is tuning.md's, with the setting's band for its bar: the old range as a dashed outline, the new one filled, and "±26 % → ±22 %". Spoiled shows the band as it was. (design, from the band)

## Shared by the three rounds
Everything about the carb-rise test's card, X and its dialog, badge, restart, Control-IQ Unknown, Carbs needed, "Ends round", paused suggestions, question and report holds, except as said here.
- **On board** over 0.30 U, carbs in the last 4 hours, and the rest of tuning.md's list, darken Start. The reason stands in the On board row; Low alert keeps its own row. (design)
- **Start on an overnight round's panel** is dark whenever any condition of its offer no longer holds, checked again at the tap. (coordinator) The On board row then reads, in amber: Blood sugar, with the reading, for glucose outside the window; Blood sugar, Falling; Overnight basal, Outside range, when it is not known to hold; Bedtime, Over; Pre-bolus, Pending; and for the rest tuning.md's words. (design)
- **The last step** is always Turn Control-IQ on, "On pump", with the row Report, but for a round that went before its waiting step. Its number is the round's own. (coordinator)
- **A glucose level never ends a round once it waits.** Before that, an Overnight correction goes when glucose no longer fits its steps. (coordinator: this narrows Connor's settled rule only for a round that has not begun to measure) Carbs needed comes first as today; carbs logged for a low end the round. They are Rescue carbs, but within 5 hours of the round's own bolus, while it is still working, they end it as other carbs and are left out as a reading. (coordinator)
- The app names no dose. A step that needs a bolus uses Now's Bolus and the pump's own calculator. (coordinator) On that step Bolus does not say "Ends round"; Log carbs does. On every other step but the last both do. (design)
- **The grey 1** on the Now tab is there on every step that asks something of him, which is all but the waiting ones, and until the report is answered. The offer has none. (design)
- **The bolus is the round's own.** Carb ratio's round is recorded from its bolus. The Overnight correction's is recorded from when the pump says Control-IQ is off, and measures from its bolus, up to 30 minutes before. What Control-IQ gave in between counts as insulin and is not a second bolus. Steps before the record are kept by the round's kind, as ADR 221 keeps step 1. (design) On this page a bolus is one he gives. One Control-IQ gives by itself counts only as insulin: it is never the round's bolus, a second bolus, or a reason to sound. (coordinator) With Control-IQ already off at step 1, the record starts once the bolus is in. (coordinator)
- **The going rule.** A round that goes before its waiting step, for any reason, asks the pump. If it says On, the card goes; if Off, no answer or not connected, the last step stands and alerts every 15 minutes, until the pump says On, or Dismiss. If the pump said On when the round went and says Off within the next 30 minutes or, if it could not be asked through all of them, at its first answer after that, the last step stands after all, by the same sound rules. An overnight round that lapses or goes by itself, not by anything he did, stands silently instead until his first bolus or logged carbs after it went, at any hour, but for two cases that sound at once. "The end of an overnight round" has them. (coordinator) That is step 1 of Overnight basal and Carb ratio, and steps 1 and 2 of the Overnight correction. There is no report, so that last step has no Report row. "Spoiled" below is for a round that got further. (design)
- **Only an overnight round lapses, and only before its waiting step has begun.** Once it waits, only what he does ends it. (coordinator) This departs from tuning.md, where only what he does cuts any round short.
- **A pre-bolus is never the round's own bolus;** sending one ends the round. (coordinator)
- **The Bolus panel's compare step is unchanged** during a round's own bolus step. The round asks for the dose of the pump's calculator and names none itself. (coordinator)
- **Midnight, 6 AM and bedtime are the pump's clock,** turned into real moments as the app already does for the pump's records. (coordinator)

### Asked at bedtime: Overnight basal and Overnight correction
- **Where:** a notification, and a card on Now, "Test tonight", with Start and X. (Connor: bedtime offer) Start on either opens the start panel; nothing starts from the notification. (design)
- **When, all of these:** the setting's switch is on; it is bedtime; nothing darkens Start, a low alert that is off or Unknown apart; no round, unanswered report, pre-bolus or running bolus. Overnight basal: glucose 70 to 180. Overnight correction: over 180, not falling, and Overnight basal is known to hold. (design) It is known to hold when the two latest counted Test nights each had a small drift (the amount is #225's to set before it is built), and every overnight rate on the pump inside the whole-night range. (coordinator)
- **Bedtime** is an hour either side of Mute's Start, and 10 PM to midnight with Mute off (amended 2026-12-28, #377: [oref0-on-now.md](oref0-on-now.md#amendments); it was the start of the pump's Sleep schedule tonight). An offer, and Start on its panel, stop when too little of the night is left: 1 AM for the Overnight correction, which needs 5 hours, 3 AM for Overnight basal, which needs 3. (design)
- The notification: "Test tonight"; the round's name, glucose and On board; "Control-IQ off overnight"; the low alert, for the Overnight correction; Start and Dismiss. (design)
- It alerts once a night, goes when a condition stops holding, and comes back silently. Dismiss, X, or a delivered suggestion ends it for that night only. (design)
- Carbs needed: the offer waits. (design) A Suggested bolus: it stands in full and the offer is the line under it. (coordinator, 2026-12-22, #223: this was the other way round) Any delivered suggestion ends the offer for that night. (coordinator)

### The end of an overnight round
- **Measuring stops at 6 AM by itself.** No time is picked. He turns Control-IQ on when he chooses. (Connor: the end of the night)
- **A round that reaches 6 AM, silently:** Turn Control-IQ on, on Now and as a notification with no sound or vibration. The badge and the report wait on Now as after any round. (Connor: the end of the night)
- **His first bolus or logged carbs after 6 AM,** from the phone, the watch or the pump: the notification sounds then and every 15 minutes, until the pump says Control-IQ is on, or Dismiss. (coordinator)
- **Dismiss on the silent notification** stops the alerts, including the ones that would begin at his first bolus. The notification, the card and the Bolus panel's mark remain. (coordinator)
- **Ended before 6 AM** by anything he does, X, a bolus or carbs: he is awake, so the notification sounds then and every 15 minutes, until the pump says Control-IQ is on, or Dismiss, exactly as after a carb-rise test. At night the sounding repeat is for a round that ends by something he does, and for the two cases below: he was at the app in the 15 minutes before the round went, or an Overnight correction's bolus is in. (coordinator)
- **Lapsed or gone by itself before its waiting step,** with the pump saying Off, not answering or not connected: the card and the silent notification, as for a night that reaches 6 AM. The sounding 15-minute repeat begins at his first bolus or logged carbs after it went, at any hour. This is Overnight basal's step 1 at 3 AM, and an Overnight correction that goes before its bolus. If the app was open on screen, or he tapped its notification, in the 15 minutes before the round goes, he is awake and it sounds at once. (coordinator)
  - Why: Connor, "I don't want this to become my alarm clock". A night that reaches 6 AM with Control-IQ certainly off is already silent, so a lapse where it is merely unknown cannot be louder.
- **An Overnight correction that goes once its bolus is in,** for any reason (a condition stopped holding, the 30 minutes, the 1 AM limit), with the pump saying Off, not answering or not connected: it sounds at once, and every 15 minutes, until the pump says Control-IQ is on, or Dismiss. A bolus he began since Start, whether being delivered or found later in the pump's history, counts as in. (coordinator) So does a bolus with No answer. One found after the round went makes it sound then. (design)
  - Why: a fresh correction on board with Control-IQ possibly off is the one case where silence is not acceptable. He has bolused since Start, so this is not an alarm clock.
- **Gone before its waiting step by something he does,** X, a bolus or carbs: the sounding repeat, by the going rule. (coordinator)
- **Bolus panel:** from any round's last step until the pump says Control-IQ is on, "Control-IQ Off" in amber beside its title, or "Control-IQ Unknown". It blocks nothing and changes no amount. (Connor: a reminder at his next bolus after a night; design: that it stands beside the title, after any round and not only a night's, Control-IQ Unknown, and that it blocks nothing)

## Overnight basal (#223)
Start panel: Measures, Overnight basal · Control-IQ, Off overnight · Ends on, Bolus, carbs, Control-IQ on · On board.

| Step | It reads | With it | Moves on when |
| --- | --- | --- | --- |
| 1 | Turn Control-IQ off | On pump, X | the pump says it is off |
| 2 | Waiting for morning | bar, "3 of 6 h · Drift +6 mg/dL", X | 6 AM |
| 3 | Turn Control-IQ on | On pump, Report | the pump says it is on |

- **It measures midnight to 6 AM,** the hours of the setting. Before midnight the bar reads "0 of 6 h". With Control-IQ off later than midnight, the hours run from then, and the bar's total is the hours left: "1 of 5 h". Hours done round down, the total to the nearest. (design; the same for the Overnight correction, from its bolus)
- **Step 1 not done by 3 AM:** the round goes, by the going rule. With Control-IQ off late, the night is measured from then to 6 AM and counts only with 3 hours or more, so one begun after 3 AM cannot count. (coordinator)
- **Ends early:** a bolus, carbs, Control-IQ on, X. What it had is kept: with 3 hours or more it is Counted, over those hours; with less it is Spoiled, with what ended it. (keeping it: #223; 3 hours: design)
- **Spoiled besides:** Not steady, glucose went up and down with no one direction; No reading, too many gaps. How much is either is #223's to set. A steady drift is Counted: it says the basal is off.
- **Report:** the question is "Carbs eaten", as there are no test carbs, for both overnight rounds. (design) Drift · Over, the hours · This night, the rate that would have held: the pump's rate plus the drift per hour ÷ the correction factor, measured or, with none, the pump's. (design)

## Carb ratio (#224)
Start panel: Measures, Carb ratio · Checks, Fast carbs only · Takes, About 3 h 30 min · Fast carbs · Control-IQ, Off until the end · Ends on, Second bolus, other carbs, Control-IQ on · On board.

| Step | It reads | With it | Moves on when |
| --- | --- | --- | --- |
| 1 | Turn Control-IQ off | On pump, X | the pump says it is off |
| 2 | Waiting for steady glucose | bar, "12 of 30 min", X | 30 minutes are flat and step 3 has what the carb-rise test's step 3 needs |
| 3 | Bolus and eat 20 g | X | the pump has delivered a bolus with those grams: it then reads the next line |
| 3 | Eat 20 g now | Done, X | Done, or glucose has risen |
| 4 | Wait to level off | bar, "1 of 3 h · Change +22 mg/dL", X | 3 hours after the bolus |
| 5 | Turn Control-IQ on | On pump, Report | the pump says it is on |

- **Step 3 goes back to step 2 only before its bolus.** Once the bolus is in, it never goes back and never asks for a bolus again; "Eat 20 g now" stays until Done or a rise. (coordinator)
- **Carbs needed while it reads "Eat 20 g now":** Carbs needed stands on top, and the round's part shows the step with no Done. The app never asks for the test's carbs beside carbs for a low. What he eats for the low ends the round, as other carbs. (coordinator)
- The bolus logs the grams, so Done logs nothing: it only takes the reminder to eat away. The 3 hours run from the bolus either way. A bolus with other grams is Spoiled, Other carbs. (design)
- **Ends early, Spoiled:** any bolus before step 3, a pre-bolus, a second bolus, other carbs, Control-IQ on, X. At 3 hours: Not level, No reading.
- **Report:** Before · After · This test · Checks, Fast carbs only. This test is the grams over the units that would have ended level.
- **The band** is there from everyday meals with no round run. It is never tighter than the correction factor allows: a loosely known one widens it. (coordinator) No suggestion until every programmed ratio has an estimate. (design) *Both replaced on 2026-12-23 by [ADR 283](../adr/adr-283-tuning-by-time.md).*

## Overnight correction (#225)
Start panel: Measures, Correction factor · Correction, Pump's calculator · Control-IQ, Off overnight · Ends on, Second bolus, carbs, Control-IQ on · On board · **Low alert**, Pump, under 70.
- **Low alert is the pump's own setting.** Off, or not known, it is amber with a warning mark, "Off on pump" or "Unknown", and Start is dark. (Connor: low alert) It is known while the pump's last answer is no more than 11 minutes old, as ADR 221 has it for the pump's other answers. (coordinator) It is Unknown too while the pump itself has no current reading, since its alert is then silent. It is read at the offer, at Start, and through steps 1 and 2. (design)
- **Known limit:** the pump's low alert turned off during the night, or the pump losing its sensor reading, does not end the round, and nothing is shown. (coordinator)
- It is on the offer every time, on Now, in the notification and in the panel, always naming the pump. (#225) An offer with it off still shows, reads "Low alert: Off on pump", and opens the dark panel. (design)

| Step | It reads | With it | Moves on when |
| --- | --- | --- | --- |
| 1 | Bolus the correction | Bolus, X | the pump has delivered a bolus he gave, with no carbs |
| 2 | Turn Control-IQ off | On pump, X | the pump says it is off |
| 3 | Waiting for morning | bar, "3 of 7 h · Drop 74 mg/dL", X | 6 AM |
| 4 | Turn Control-IQ on | On pump, Report | the pump says it is on |

- Step 1's tag is the drop and "Bolus", where On pump stands on a pump step: the bolus is given from Now's Bolus button. One given on the pump counts too. (coordinator; the tag's word: design)
- **Steps 1 and 2 are asked for only while** the pump's low alert is on and known, glucose is current, not low and not falling, and no carbs are needed; step 1 also needs glucose over 180. If one stops holding, the round goes, by the going rule. (coordinator)
- **Step 1 not done in 30 minutes, or by 1 AM, or step 2 not done in 30 minutes:** the round goes, by the going rule. (design)
- With Control-IQ already off at step 1, the bolus leads straight to step 3. (design)
- **Ends early:** a second bolus, a pre-bolus, carbs, Control-IQ on, X. Spoiled unless it had 5 hours after the bolus. (design) Also Not level, No reading.
- **Report:** Drop · This night · Carb-rise tests, their value, or No data. The two stand side by side so a disagreement shows. (#225)

## Weak readings (#222)
Not rounds: no Start, step, report or notification, and nothing to tap.
- **Rescue carbs:** carbs logged with no bolus alongside them while glucose is low, or while the forecast's Lowest is under the low line. A meal eaten while low comes with a bolus, so it is not one. The watch's count the same. Log carbs is unchanged. (no control, and the nadir: Connor: rescue carbs; no bolus, and a coming low: coordinator)
  - **The rise is from the nadir:** the lowest reading of that low, also when it comes after the carbs. A low is over once glucose is back at the low line and stays. More carbs in the same low are added to it. A low that was only forecast and never came uses the lowest reading before the rise. (nadir: Connor; the rest: design)
  - **Left out, silently:** a bolus or more carbs after the low is over and before glucose levels off; no rise; gaps in the readings. (design) Also carbs within 5 hours of a round's own bolus. (coordinator)
  - Control-IQ is usually on for these. That is why they are weak: a quarter of a test at most. (ADR 229)
  - **To be set from Connor's history when #222 is built:** the low line (70 mg/dL until then), how near a bolus is "alongside", how far ahead Lowest may be, when a low is over, and how long the rise may take. (coordinator)
- **After-test corrections:** the first bolus with no carbs after a counted Carb-rise test, once Control-IQ is on: all insulin since against the fall. Carbs or another bolus of his before it settles drop it. (design)
- **They never make a value alone,** and together count for no more than the tests. Before any test both read "Not counted".
- **A source that disagrees** with the tests, always to the same side, reads "Not counted" and is not in the band. It counts again when it agrees again. No alert. (#222; how much is a disagreement is #222's to set)

## States
- Tuning, a setting's page: empty — No data, the pump's value alone; pump's value not known — "On pump" reads Unknown and there is no Suggested; loading — as Insights today
- A source's page: empty — cannot be opened, its row is not there
- Last step: a round that went before its waiting step — no Report row
- Start panel: blocked — Start dark, the reason in amber in its row
- Start test: dark — while a round runs, until Control-IQ is on, and while a report is not answered
- Now's card: Carbs needed or, at the last step, a pre-bolus, on top — the round is the second part
- Report: opens — the question with neither chosen, no verdict, the band as it was, Done dark
- Report: waiting for the pump's history — a ring in the Report row, as tuning.md

## Interaction map
- Tap a setting on Tuning — its page
- Tap Patterns or Tuning — that tab; a swipe never changes it
- Swipe a suggestion left on Insights — Snooze, also a screen reader action, and a button on the setting's page
- Tap a row under Suggested — chooses it
- X on an offer — ends it for tonight; the setting's page still has the switch
- Swipe a panel down — closes it and saves nothing

## Glossary
Every word on these surfaces. New ones first.
- None — Patterns with nothing to list
- Ask to test at bedtime — the setting's switch for the bedtime offer
- Start test — opens the start panel
- Measured — the range the readings support
- Estimate — the value they give
- On pump — what is programmed; on a step, that he does it on the pump
- Goal ±10 % — how tight a well-measured band is
- Readings — what the range came from
- Count — how many
- Tests — a setting's tests; under Carb ratio's Readings, its rounds
- Test nights — counted Overnight basal rounds
- Everyday nights — nights with no test
- Everyday meals — meals with no test
- Carb-rise tests — counted ones
- Overnight corrections — counted ones
- After-test corrections — the bolus after a Carb-rise test
- Rescue carbs — carbs for a low
- Lows — nights a suggestion rests on when there are too few to measure
- Not counted — kept, and not in the range
- Overnight basal — the setting, and its round
- Carb ratio — the setting, and its round
- Overnight correction — a round for Correction factor
- Test tonight — the offer
- Waiting for morning — the night's step
- Bolus the correction — a step
- Wait to level off — a step
- Waiting for steady glucose — a step
- Turn Control-IQ off — a step
- Turn Control-IQ on — the last step
- Low alert — the pump's
- Off on pump — the pump's low alert is off
- Off overnight — Control-IQ's place in a night
- Correction — the bolus of the Overnight correction
- Pump’s calculator — what gives its dose
- Checks — what Carb ratio's round can say
- Fast carbs only — not a real meal
- Control-IQ Off — amber, beside Bolus
- Control-IQ Unknown — the same, with the pump not connected
- Before — glucose at the bolus
- After — glucose 3 hours on
- Drift — glucose over the night
- Over — for how long
- Drop — glucose since the correction
- Change — glucose since the bolus
- This night — the night's own value
- Not steady — a reason
- Bolus canceled — a reason
- Extended bolus — a reason: some of it was to come later
- Tuning — the section and its page
- Correction factor — the setting
- Carb-rise test — the round
- Suggested — a suggestion
- Suggested bolus — Now's card
- Start — starts, or opens the start panel
- Done — entered on the pump; on a report, saves it
- Snooze — hides a suggestion for a time
- Dismiss — ends an offer for tonight, or the alerts
- Report — opens it
- New — not answered yet
- Counted — a round's verdict
- Spoiled — the other
- Basal changed — a Reason: the night's basal was not the one the Test nights measured
- Small drop — a Reason: glucose fell too little for the insulin to be the one thing at work
- Stronger factor — a lower one, which the nights ask for
- Only with overnight corrections — why it is not suggested
- Reason — why
- Step — how far it got
- Rise — glucose after the carbs
- Per gram — the rise for one
- This test — the test's own value
- Other carbs eaten — the report's question
- Carbs eaten — the same, after a night
- Ends round — on Bolus and Log carbs while a round runs
- Eat 20 g now — a step
- Outside range — the same, on the start panel
- Falling — glucose, on the start panel
- Bedtime — on the start panel, with Over
- Pre-bolus — on the start panel, with Pending; as a reason, one was sent
- Pending — a pre-bolus not finished
- Overnight basal outside range — why Correction factor's switch offers nothing
- No, Yes — its answers
- No — an answer
- Yes — the other
- Off — Control-IQ
- Unknown — cannot be told now
- No data — no reading
- Measures — start panel
- Takes — start panel
- Fast carbs — grams for a test
- Control-IQ — the pump's
- Off until the end — Control-IQ's place in a day test
- Ends on — what ends it
- On board — insulin
- Patterns — Insights' list
- Peak — of a pattern
- Insights — tab
- Now — tab
- Day — tab
- Overview — tab
- Devices — tab
- Bolus — opens the panel; as a tag, the step is done with it
- Log carbs — opens the panel
- Deliver — sends the suggested bolus
- Next — on the Bolus panel
- Carbs — on the Bolus panel
- Blood sugar — on the Bolus panel
- Basal — Now's track
- Lowest — Now's forecast

## Served vocabulary
- mg/dL — glucose
- U — insulin
- U/h — basal
- g — carbs
- h — hours
- g/U — carb ratio
- mg/dL/U — correction factor

## Allowed strings
- Bolus, carbs,
- Second bolus, carbs,
- Second bolus, other carbs,
- Control-IQ on
- Control-IQ off overnight
- of needed ›
- Low alert: Off on pump
- Turn Control-IQ on On pump
- Harmonic · now
- High after breakfast

## Bans
- No sentence on any screen. No word that says a setting is right. No Looks right, Offer rounds, Programmed, Rescue switch, or Don't count.
- No insulin amount on a round's card, offer or panel, and nothing sent for one.
- No low alert of Harmonic's own, shown or implied.
- An overnight round that reaches 6 AM, lapses or goes by itself makes no sound for Control-IQ until his first bolus or carbs: after 6 AM for one that reaches it, after it went for the others. The two cases under "The end of an overnight round" sound at once: he was at the app in the 15 minutes before it went, or an Overnight correction's bolus is in.
- No request for a correction, or to turn Control-IQ off after one, while the pump's low alert is off or not known.
- One filled button on a screen. Color is never the only signal.

## Must survive
- tuning.md's whole list, but for its line on evidence, Done, Snooze and Undo, whose new homes are above.
- A suggestion's plot, Estimate, range, count, Done, Snooze and Undo — on the setting's page and Insights
- Snoozed — at the end of each tab of Insights, with that tab's own; Previous — at the end of Tuning
- Control-IQ is asked for after every round until the pump says it is on — Now, the notification, the report, the Bolus panel
- Carbs needed comes before any round or offer, and is never quieted by one
- The carb-rise test's steps, times and own 15-minute repeat are unchanged

## Replaces in tuning.md
| There | Here |
| --- | --- |
| "Insights: Tuning and Patterns": its ± and its bar | the range and the band |
| A tap on the line opens its evidence in place; an open one has the only filled button | it opens the setting's page |
| "The bar", all of it, and the bar in "The report" | the band; full at ±10 % is the Goal bracket |
| "The Tuning page": Suggested or Looks right at the right; Suggested with no value for several | Suggested under the band; hours for several |
| Programmed | On pump |
| Offer rounds, a switch on the card | Ask to test at bedtime, on the setting's page |
| Start | Start test, on the setting's page |
| The range, then the ± and what it came from | Measured and the count; the ± beside Estimate |
| "It reads Looks right when…", and "no Looks right beside a suggestion" | gone, with the word |
| Fast carbs: 15 g each time it opens | what the setting's page says |
| Turn Control-IQ on alerts every 15 minutes | the same, but an overnight round is silent when it reaches 6 AM, until his first bolus or carbs after that, and when it lapses or goes by itself, until his first bolus or carbs after it went, at any hour. One that goes sounds at once if the app was open on screen, or its notification tapped, in the 15 minutes before, or if an Overnight correction's bolus is in |
| Must survive: the Bolus panel is unchanged | "Control-IQ Off" beside its title |
| A round he ends is Spoiled; any bolus ends one | Overnight basal keeps 3 hours or more; two rounds have a bolus of their own |
| Only what he does cuts a round short | an overnight round whose waiting step has not begun can lapse; once waiting, only what he does ends it |
| "Ends round" on Bolus and Log carbs through steps 1 to 4 | not on Bolus at the round's own bolus step |
| Not here: offers, Carb ratio's panel, readings by source | here |

**Stands:** what a suggestion is and its 10 % steps, one card for a whole setting from everyday history, the carb-rise test from start to report, the card on the new Now, notifications but for the overnight rule, and Patterns.

## Needed in now.md
- The card has a sixth kind: a bedtime offer, with Start and X, and the pump's low alert under it for the Overnight correction. Done for Overnight basal (#223) and the Overnight correction (#225). As the line under a suggested bolus it does not say the low alert: the line has no Start, and a tap brings the offer in full. (design; Connor, as built)
- An offer beside a Suggested bolus: done (#223), the other way round from the first decision here. The Suggested bolus is in full and the offer is the line. So that a tap meant for Start never delivers, Deliver takes no tap in the half second after an offer stood in its place. (coordinator)
- An offer waits while Carbs needed stands; it does not stack. Done (#223); a pre-bolus and a bolus going out hold it back too.
- A round's last step has the row Report, and other rounds have 3 or 4 steps. Done for the carb-rise test (#221), Overnight basal (#223), Carb ratio (#224) and the Overnight correction (#225): the report is a thing of its own in the slot, after the round, and any kind of round takes the same place with its own steps and words.
- A bolus going out together with a round: at a round's own bolus step both are there. Done for Carb ratio (#224): the bolus is in full, as it is over a round at any step, and the round is the line. (design)
- At step 1 of the Overnight correction, the tag "Bolus" where a pump step has "On pump". Done (#225).
- **Now's card is becoming a fixed slot** (#245): one thing in full and one 48 dp line, which swap on a tap. The offer with a suggested bolus, and a round under Carbs needed, will be redrawn to that slot once it is on main. Until then the six sheets show the card with several parts. Done for a round under Carbs needed or a pre-bolus (#221, #223), and for the offer under a suggested bolus (#223).
- Bolus panel: "Control-IQ Off", if now.md comes to own that panel. Today neither page does.

## Approved screens
All locked 2026-12-23, in `mockups/now/`.
- Tuning, and the pages of Overnight basal, Carb ratio and Correction factor · `rounds-lock-1-tuning-pages.png`
- Several suggestions, Tuning's other states, Insights, a report counted and spoiled · `rounds-lock-2-suggestions-insights-report.png`
- Overnight basal: offer, start panel, night, morning, report, steps and notifications · `rounds-lock-3-overnight-basal.png`
- Carb ratio: start panel, step 3, every step, the report before and after its answer · `rounds-lock-4-carb-ratio.png`
- Overnight correction: offer, start panel, low alert off, step 1, every step, report · `rounds-lock-5-overnight-correction.png`
- Weak readings, a source's list, before any test, the Bolus panel's Control-IQ Off · `rounds-lock-6-weak-readings-bolus.png`

By words alone, not drawn: a suggestion made on lows alone, Control-IQ Unknown, "Overnight basal outside range", Low alert Unknown, the start panel's other reasons, a last step with no Report row, and "Eat 20 g now" with no Done under Carbs needed.

## Connor's words
All 2026-12-22 or 23, relayed by the coordinator.
- **The six pictures,** 2026-12-23: "honestly, yeah, sure. ... If there's any issues, I'll ask for them to be changed later".
- **Bedtime offer,** a notification only (A) or also on Now (B): "B: also on Now".
- **The end of the night:** "I don't want to pick a time here. I would just end it myself manually"; "I don't want this to become my alarm clock"; "If you need to cut off the data gathering at six, but I have to go and turn Control IQ back on, that's okay. Maybe I see that as a reminder when I give myself my next bolus".
- **Low alert,** naming who alerts (A) or the pump's setting (B): "B: pump's setting".
- **The old card:** "I don't think saying looks right next to it makes sense"; "what the fuck does offer rounds mean? And why is the checkbox floating".
- **The band:** "I like the range against the pump. The whisker chart, confidence interval, everything that we've already kind of used in other places in the app is great."
- **A page for each setting:** "I guess I'd want to see the like data gathering and the settings. So, like, maybe you have to drill into each of those"; "I just like the idea of being able to tune that per per thing". Shown the drawing: "Right direction".
- **Rescue carbs:** "why do we even need to flag them as rescue? If I'm low and logging carbs, they're rescued. We just use the nadir of the low."; "I don't think we need a checkbox".

## Amendments
- **2026-12-23, Connor's change, on seeing Insights in the app again.** Two tabs at its top, Patterns and Tuning, changed by a tap. The Tuning page of cards is gone, and Start test is on the setting's page only. "now there's two different ways to get into listing all of the tunings"; "Tap only tabs". It replaces the entry below on Tuning's title and chevron. [tuning.md](tuning.md), "Two tabs on Insights", has the rules. `rounds-lock-1-tuning-pages.png` still shows the page of cards, and `rounds-lock-2-suggestions-insights-report.png` the older Insights.
- **2026-12-23, Connor's change, on seeing Insights in the app.** Tuning there is laid out the same way as Patterns: a "Tuning" title, then each setting as its own row under it, and no single filled card holding the title and the rows. "why would tuning not be its own set of cards just like Patterns is?"; "With its own header. Seems silly. Inconsistent". `rounds-lock-2-suggestions-insights-report.png` shows the older container, one filled card; the rest of its Insights holds. The title keeps the chevron that opens Tuning. (design: that it stays)
- **2026-12-23, rules the coordinator added after Connor's lock,** from independent reviews. The six pictures do not show them. Connor was told of them in the session.
  - The going rule, with its 30 minutes for a pump that says On and then Off.
  - The silent lapse, and the two cases that sound at once.
  - The rechecks: Start's conditions checked again at the tap, and the pump's low alert read through steps 1 and 2.
  - A pre-bolus is never the round's own bolus.
  - The tighter gate on Overnight basal before an Overnight correction: the two latest counted Test nights, each with a small drift, and every overnight rate inside the range.
  - Carbs for a low within 5 hours of a round's own bolus are left out of Rescue carbs.
- **2026-12-23, what (b) had to settle.** Connor, 2026-12-23: "you're just gonna build all of this and get it built, right?" He has not been shown these one by one. Each is the cautious choice; the numbers and reasons are in [ADR 223](../adr/adr-223-overnight-basal.md).
  - **A temporary basal rate** at any time from Start on: the night is Spoiled, "Temporary basal". (coordinator)
  - **Stopped basal** spoils it too, "Basal stopped": a suspend of his at any time from Start on; none at any time once the pump has said Control-IQ is off; or none for more than 15 minutes in all, whoever caused it, in the 2 hours before that. A shorter cut by Control-IQ is excused. Some good nights are lost by it. (coordinator)
  - **Test nights from before a basal change** do not count toward the two for the gate. The basal is known to hold only for the hours those two measured. (coordinator)
  - **A small drift** is up to 2.5 mg/dL an hour, either way. (design)
  - **Not steady:** any half hour's mean over 15 mg/dL from the night's straight line. **No reading:** over 30 minutes without one, or a LOW or HIGH. (design)
  - **No correction factor,** measured or on the pump: the night is Spoiled, "No correction factor". (design)
  - **Several Sleep schedules:** of those that start tonight, between 6 PM and 3 AM, the last. While the pump never said what they are, or its clock is not known, there is no offer. Bedtime never runs past 3 AM. (design) Amended 2026-12-28, #377: Mute's Start counts in their place, when it is between 6 PM and 3 AM, and the pump is not asked for its schedules.
  - **A Test night counts** as a carb-rise test does, ±34 % alone, and history's figure for as many of them as its own ± is worth. A night that is in both is one of the Test nights, and lowers what history counts for by its share of the nights; history's own figure still has it, so this is approximate. The suggestions stay the engine's. (design)
  - **The low alert** keeps Start dark for Overnight basal too: off, "Off on pump"; not answered in 11 minutes, or the pump has no current reading of its own, "Unknown". It stands in amber where On board stands. The offer still shows. (design)
  - **Swiping the offer away** is Dismiss. After a Start there is no other offer that night. (design)
  - **The 30-minute watch** ends only at an answer given 30 minutes or more after the round went. (design)
  - **A round whose record was lost** with the phone's power asks for Control-IQ silently, as a lapse does. (design) One whose own notes are lost goes on from its record, until the pump has said Control-IQ is on. (coordinator)
  - **A bolus from before a lapse that comes to light after it** is something he did: it sounds then. (design)
  - **Control-IQ first found off after 3 AM** is a lapse, not a round. (design)
- **2026-12-23, what (c) had to settle.** Connor's words above hold for these too, and he has not been shown them one by one. Each is the cautious choice; the numbers, the reasons and which way each mistake errs are in [ADR 224](../adr/adr-224-carb-ratio-round.md).
  - **The band widens** by the correction factor's own ±: the root of the two ± squared and added. (coordinator) With none measured, by the ±34 % of a single test. (design)
  - **No carb ratio is suggested** while the correction factor's ± is over the Goal, 10 %. (coordinator) So none is while it has never been measured, or while the wider range still has the pump's value in it. (design) This hides suggestions that everyday history gave before.
  - **The bolus is whatever he gives.** The app records it and names no amount. (coordinator)
  - **Rescue carbs stay with (d2).** Its thresholds come from Connor's history and "None is to be guessed while building", so the lock wins over the order to build them here. (c) keeps each round's own bolus and its time, which the 5-hour rule needs, and carbs for a low end the round as Other carbs. (design)
  - **Not level** at 3 hours: the last half hour is not flat, (design) or a rise is worth more than half of the bolus, or a fall more than a quarter. (coordinator) More of the tests that would show the pump's ratio is too strong are dropped by it.
  - **A kept test's value** is worked out again with the correction factor known now, each time it is shown. One that then passes those limits is left out. (coordinator)
  - **A rise before the bolus** is taken off the change, and a fall is left on. (design)
  - **Its bolus canceled part way,** "Bolus canceled", or given over time, "Extended bolus": Spoiled. (design)
  - **A temporary basal rate or stopped basal** spoils it as it does a night. (design, from (b))
  - **No word that the bolus was delivered:** "Eat 20 g now" stands 5 minutes after it began all the same, so that he is not asked for another. (design)
  - **A bolus up to 5 minutes after step 3 went back** is still the round's own. It is Spoiled, "Not steady", if glucose was moving. (design)
  - **Not today** after 2 hours at step 2, as for the carb-rise test. (design)
  - **A round whose record was lost** is Spoiled, "No history", and asks for Control-IQ. (design) One whose own notes are lost does not say "Eat 20 g now" again more than 10 minutes after its bolus. (coordinator)
  - **Snoozed** does not list a carb ratio that is held back. (coordinator)
- **2026-12-23, Connor approved (d1) as built,** relayed by the main coordinator. Asked "Should the overnight correction round go in as built?": "yep". Four points were named to him: the offer as one line under a suggested bolus, without the low alert; step 1 ending after 6 minutes in which history cannot be read; the reasons "Basal changed" and "Small drop"; and the round's name cut on the card at the largest text.
- **2026-12-22, what (d1) had to settle.** Connor's words above hold for these too. But for those marked Connor, he has not been shown them one by one. Each is the cautious choice; the numbers, the reasons and which way each mistake errs are in [ADR 225](../adr/adr-225-overnight-correction.md). A correction factor that reads too low is the unsafe one.
  - **The gate's hours.** Both Test nights have to have measured all of midnight to 6 AM. (coordinator) Before midnight nothing is measured: it is open for 2 hours at most, and only at the rate that follows midnight, so there is no offer before 10 PM. (design)
  - **A small drift** is (b)'s, 2.5 mg/dL an hour. (design)
  - **Basal changed:** the rates on the pump in the night were not those the two Test nights measured. Spoiled. (design; the word: Connor, as built)
  - **A temporary basal rate or stopped basal** spoils it as it does a night. (design, from (b))
  - **Not steady** at the bolus, as for the carb ratio's. (design)
  - **Not level:** a half hour over 15 mg/dL above an earlier one, or still falling faster than 10 mg/dL an hour at the end. (design)
  - **Small drop:** under 40 mg/dL, or under three quarters of what the highest correction factor known at that hour expects: measured, with the nights or without, or the pump's. Spoiled. It never drops a night for reading too high. (coordinator; the word: Connor, as built)
  - **Its own bolus canceled, given over time or with carbs** ends the round. (design)
  - **No word that the bolus was delivered:** step 2 comes 5 minutes after it began, as in (c). (design)
  - **A bolus begun after step 1's time was up** ends the round, and it sounds. (design)
  - **After a restart** what is not known yet is waited for 6 minutes, and nothing is measured meanwhile. (design)
  - **While the pump's history cannot be read,** a round that goes sounds: nobody can tell that he has not bolused. One whose record was lost sounds too. (design)
  - **Falling ends steps 1 and 2,** as locked. After a correction that is often within 20 minutes, before the 30 are up. (noted)
  - **A counted night weighs as much as one carb-rise test.** (design)
  - **Nights feed only Correction factor's own band.** A stronger correction factor is suggested only where one is with the nights left out too; nights alone can still suggest a weaker one. Overnight basal's Test nights, Carb ratio's tests, and how far the correction factor holds a carb ratio back all go by the correction factor with the nights left out. Its cost: a factor that is too weak is never corrected from nights alone, for which he needs carb-rise tests, and nights never improve the other two settings' readings. (coordinator)
  - **Stronger factor, Only with overnight corrections:** a row under the band on Correction factor's page, under Suggested when there is one, while the nights ask for a stronger factor than is suggested. The words hold with no carb-rise test and with tests that do not support it. Where the pump has other hours it does not hold for, it names its own: Stronger factor 12 PM to 12 AM; one row for each stretch. (that the page says why, and which hours: coordinator; the words and the place: design)
  - **Of the two bedtime offers the Overnight basal's stands,** and the other's is not there, on Now or as a notification: the correction needs what that round measures. Their glucose does not overlap, 70 to 180 and over 180, so the rule is for a change of either. (coordinator)
  - **Step 1 stops asking for a bolus** once nobody has been able to tell for 6 minutes whether he has given one, and the round goes, with a sound. A bolus the pump was seen giving is the round's own without its history. (design; Connor, as built)
  - **An offer held back because the rate before midnight is another** has no word on the page. (design)
- **2026-12-23 Connor (#222): no Rescue carbs, and the limits for After-test corrections.** Told that rescue carbs are mostly noise in their history and lean toward more insulin, and asked whether to leave them out and build only the after-test corrections: "Great, drop one. Sounds good". Where "Weak readings", the glossary and "(d2)" speak of Rescue carbs, this holds: there is no such source, row or word. A correction counts if glucose falls at least 40 and settles 2 to 5 hours after it. A source disagrees with at least 3 readings, all to one side of the tests' estimate and their middle one outside its range. The rest is in [ADR 222](../adr/adr-222-after-test-corrections.md).
- **2026-12-23, two ranges in a setting's first card,** after the owner saw them on his phone. Where the pump has several values, the estimate runs from one figure to another too, which the pictures do not show. Measured and Estimate still stand side by side, 12 dp apart or more: their figures take the largest of the app's 22, 20 and 17 sp that fits, both the same. Where none does, as with large text, Estimate stands under Measured, from the same edge. (design)
- 2026-12-23 Connor (#283): a setting's page is redesigned by time of day, "Locked" in [tuning-by-time.md](tuning-by-time.md), and built. Where the two disagree, that page holds: the Tuning tab, a setting's page, what holds a suggestion back, and the drawing in the reports.

## Build order
Four work packages, the fourth in two parts that do not depend on each other. Each is for one agent.

- (a) comes first. (b) follows it.
- (c) and (d1) follow (b), which makes the shared round they use.
- (d2) needs only (a) and a carb-rise test that can be started (#221). It does not wait for (b) or (c).
- (b), (c) and (d1) change Now, so now.md takes up "Needed in now.md" before the first of them.

### (a) The band, and a page for each setting
Built, the report's band with #221.

Replaces shipped screens: the Tuning page, Tuning on Insights and the report's bar. No new round.

Depends on: nothing. Rows with nothing behind them yet are left out. Correction factor's Start test (#221) and Ask to test at bedtime (#225), and Carb ratio's Start test (#224), are there.

Does not exist yet:
- **The value of each night and meal,** for the dots and for a source's page. Tuning gets each part's estimate and which nights or meals it had, not what each one gave.
- **The rounds' readings one by one,** by source, with date and counted or not. Tuning gets the estimate and how many tests.
- **More than one suggestion for a setting from everyday history.** Tuning gets one at most. Correction factor can already have several.
- **A kept choice of Fast carbs** for each test.

### (b) The overnight basal round and its bedtime offer (#223)
Built, with its place on Now. Ask to test at bedtime is off until he turns it on, and nothing is offered before that.

Also makes what (c) and (d1) use: a round's card, steps, start panel, notification and report for any kind; the bedtime offer; the end of an overnight round; and the Bolus panel's Control-IQ Off.

Depends on: (a), and now.md.

Does not exist yet:
- **A round on screen that is not the carb-rise test.** The part that runs and records rounds takes every kind, and has names for all four. The card, the steps, the notification, its 15-minute repeat and the report are written for the carb-rise test alone.
- **The pump's Sleep schedule, for bedtime.** The app asks the pump for it only while it uploads to Tandem Source. It has to be read and kept for this. (Not since 2026-12-28, #377: bedtime is Mute's Start.)
- **Waking at bedtime and at 6 AM.** The carb-rise test wakes the phone for its own steps only, while one runs.
- **A silent notification,** and noticing the first bolus or carbs after a night's round went or reached 6 AM, from the phone, the watch or the pump.
- **When the app was last open on screen or its notification tapped,** kept for 15 minutes; and the pump watched for 30 minutes after a round goes with Control-IQ on.
- **An estimate from test nights and everyday nights together,** with how much each counts. Today's comes from everyday history alone.
- **How unsteady is Not steady,** and that reason for a spoiled round.

Unsettled: nothing. Amendments has what (b) settled.

### (c) The carb-ratio round, and the held-back band (#224)
Built, with its place on Now. While step 3 asks for the round's bolus, neither the Bolus button nor its panel says Ends round; the panel does once Pre-bolus is on, which ends it. (design)

Depends on: (a), (b) for the shared round, and now.md.

Does not exist yet:
- **A round recorded from its own bolus.** Any bolus ends a round today, so the record starts once this one is in, and the steps before it are kept by the round's kind.
- **Matching a bolus to the round by its grams and units.** The pump's history has both, but the part that runs rounds gives only that a bolus was given, and when.
- **An estimate from tests and everyday meals together.**
- **How much a loosely known correction factor widens the band,** and what holds while none has been measured. The band still has to show with no round run.

Unsettled: nothing. Amendments has what (c) settled.

### (d1) The overnight correction round (#225)
Built, with its place on Now. Ask to test at bedtime on Correction factor's page is off until he turns it on, dark until the overnight basal has been tested, and nothing is offered before that. At step 1 the Bolus button and its panel say Ends round only once the pump has begun the round's bolus; the panel does with Pre-bolus on too. (design)

Depends on: (b), for the offer, the night and its two latest counted Test nights; and now.md.

Does not exist yet:
- **The pump's low-alert setting,** on or off and its level. The app asks for it only while it uploads to Tandem Source. It has to be read fresh at the offer, at Start, and through steps 1 and 2.
- **A round recorded from Control-IQ off but measured from its bolus,** with all insulin since, Control-IQ's included.

Unsettled: nothing. Amendments has what (d1) settled.

There already: the pump's own latest reading, for Low alert Unknown, and an estimate that counts this round's readings as a test's.

### (d2) Weak readings (#222)
Built: After-test corrections, and leaving out a source that disagrees. Rescue carbs were dropped; Amendments says why.

Unsettled: nothing. [ADR 222](../adr/adr-222-after-test-corrections.md) has the numbers.
