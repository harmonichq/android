# Tuning and rounds (issue #218) — design lock
Status: draft 2026-12-22. Connor approved the structure; the screens wait for his "locked".
Embodiment: shipped (revise). It changes Insights and Now in [harmonic-app.md](harmonic-app.md), whose rules hold for everything not named here. Terms are [ADR 228](../adr/adr-228-measured-correction-factor.md)'s.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: six, drawn by the app's own components and shown to Connor beside this page: Insights, the Tuning page, the start panel, the card at step 3, and the report, counted and spoiled. They are not in the repo. Every value is made up.

Covers the carb-rise test from start to report. The other rounds (#223, #224, #225) take this card and this report, and each adds its own steps, start panel and offer here before it is built.

## Insights: Tuning and Patterns
Under the watched change, when there is one, Insights has two sections. This changes the single ranked list [harmonic-app.md](harmonic-app.md) locked: setting suggestions leave it for the setting they change.

**Tuning** is one card: "Tuning" and a chevron, then Overnight basal, Carb ratio and Correction factor, each with its ± and its bar.
- **A setting's suggestion** is one line under its bar: its hours, old → new and a small tinted **Done** ("4 to 7:30 AM", "1.80 → 1.62 U/h"). With more than one, each has its line, in the order they are ranked today. Every basal suggestion sits under Overnight basal; one for daytime hours reads "Basal 2 to 5 PM". One for the whole day has no hours.
- **A tap on the line** opens its evidence in its place, as the suggestion's card has it today: the plot, Estimate, Range, the count and Done, with a chevron that closes it. Lines start closed. An open one has the only filled button.
- **Swiping it left** snoozes it, with the bar and Undo, and a screen reader offers Snooze, as rows do today. Done means what it does today: he has entered it on the pump.
- A tap anywhere else on the card opens the Tuning page.
- The card stands even while Insights has no other answers yet, above the ring.

**Patterns**, a title over the list below, holds only patterns and habits, ranked as today with the first open. With none, the title goes too. Previous and Snoozed stay at the end, and hold suggestions of both kinds.

**The bar** shows how tightly the readings pin the value, never how good the setting is. It is full at ±10 %. Its fill is (10 ÷ the ±)², at most full: ±20 % is a quarter. With no readings it is empty and reads "No data".

## The Tuning page
Opened from the section; Back returns to Insights, whose tab stays selected. One card for each setting, in that order:
- Its name, and on the right **Looks right** while the range includes the programmed value, or **Suggested** and the value when it does not. The suggestion itself, with its Done, is under the setting's bar on Insights.
- **What is suggested:** one entry for each profile segment whose programmed value is outside the measured range. Each is one 10 % step toward the measured value, and stops at it, never past it. With more than one entry the page reads Suggested with no value. Basal and carb ratio suggestions from everyday history keep the amounts they have today.
- The measured value, and **Programmed** with the active profile's. Where its segments differ it reads "30 to 38", and Looks right needs the range to include them all. For Overnight basal, only the night's segments count.
- The bar; under it the range, then the ± and what it came from ("3 tests", "4 nights", "31 meals").
- **Offer rounds**, a switch, off until he turns it on: on Overnight basal and Correction factor only. Carb ratio has none, because the app never offers its round.
- **Start**, tinted: on Correction factor and Carb ratio. It opens the start panel. A Start or a switch appears once the round behind it is built; Correction factor's switch waits for the overnight correction round (#225). The picture shows the page with all of them.
- With no readings: the empty bar, "No data" and Programmed; no measured value, range or Looks right.
- While a round runs, every Start is dark.

## The start panel
It slides up over the Tuning page, titled with the round's name. Labels and values only:

| Label | Value |
| --- | --- |
| Measures | Correction factor |
| Takes | About 2 h |
| Fast carbs | 15 g or 20 g; 15 g each time it opens |
| Control-IQ | Off until the end |
| Ends on | Bolus, other carbs, Control-IQ on |
| On board | 0.00 U |

**Start** is the one filled button. It is dark while something stands in the way, and the last row says what, in amber: Carbs needed 15 g · Blood sugar 64 (any low) · On board 1.20 U · Last carbs 40 min ago · Pump not connected · Old reading · No reading. #221 sets how much insulin and how recent carbs are too much. Start closes the panel and opens Now at step 1.

## The round on Now
A card in the Suggested card's place and shape: "Carb-rise test · 3 of 5", one short imperative, five segments (finished green, this one white, the rest dark), then figures. Steps 1 and 5 add "On pump" after the count. X, spoken "End round", asks in a dialog titled "End round" with Cancel and End. Control-IQ's figure is amber whenever it is Off or Unknown.

| Step | It reads | Figures | Button | Moves on when |
| --- | --- | --- | --- | --- |
| 1 | Turn Control-IQ off | Control-IQ On · Next, Wait for flat 30 min | | the pump says it is off |
| 2 | Wait for flat | Flat for 12 of 30 min · Control-IQ Off · Next, Eat 15 g | | 30 minutes are flat |
| 3 | Eat 15 g now; once glucose rises, Ate the 15 g | Flat for 34 min · Control-IQ Off · Next, Wait 90 min | **Done** | he taps Done |
| 4 | Wait to level off | Since carbs 40 of 90 min · Control-IQ Off · Rise 31 mg/dL | | glucose levels off, or 2 hours after the carbs |
| 5 | Turn Control-IQ on | Control-IQ Off · Report, Counted, and a chevron | | the pump says it is on |

- **Step 2** can last all day. After 2 hours Flat for reads "Not today" in amber, which alerts and badges once. The round still waits until he ends it.
- **Step 3, before any rise,** goes back to step 2 if glucose falls or Harmonic asks for carbs: the test's carbs are never asked for beside carbs for a low.
- **Step 3, once glucose has risen,** never goes back and never says eat again. The card reads "Ate the 15 g", with Done still there, and alerts once. Done then logs the carbs at the time the rise began; before a rise, at the tap. If he did not eat, End round is the way out.
- **Step 4** finishes at the latest 2 hours after the carbs' logged time. Nothing delays that: not Control-IQ Unknown, a lost sensor, a bolus with no answer, or an unanswered report.
- **Step 5** follows every round that ends with Control-IQ off, spoiled or ended by him too. It has no X. Its chevron opens the report, which reads "New" until it is answered.
- **Control-IQ unknown** (the pump is not connected): the figure reads "Unknown". Steps 1, 2, 3 and 5 hold; step 4's 2 hours run on. It is never guessed.
- **Any ending at step 1** (End, a bolus, logged carbs) gives no report. The app asks the pump: if it says On, the card goes. If it says Off or is not connected, step 5 stands and alerts.
- **One line:** while the Carbs needed card is live it keeps its place, and the round is one line under it: "Carb-rise test · 4 of 5", and "Control-IQ Off" or "Control-IQ Unknown" in amber on the right while it is either; at step 5, "Turn Control-IQ on" there instead. It has no button, and never asks him to eat for the test beside carbs for a low.
- **Carbs asked for with no card** (dismissed, or Carbs off in Settings): the round's card stands, with Carbs needed 15 g as its last figure. The Forecast row carried this. Step 3 never starts, and before a rise never stays, while carbs are asked for, card or not.
- **Large text:** the imperative takes a second line and the figures wrap to a second row. Nothing is cut.

**The test's carbs and other carbs.**
- **Done** logs the test's grams as the round's own, and the round goes on. A bar above the buttons reads "15 g logged" with Undo, as Pre-bolus ended's does; Undo takes the carbs out of the log and returns to step 3 as it stood. The bar's 10 seconds start when Now is next on screen, so a Done from the notification or the watch can be undone too. Done is dark while logging. If that fails the card says "Not logged" in red and Done can be tapped again. Day lists them as "Carb-rise test", not Carbs.
- **Log carbs and Bolus** carry a second line, "Ends round", through steps 1 to 4. Their panels show the same words beside the title, so it is there when Carbs needed's Log opens one. Opening them ends nothing: the round ends when the carbs are logged or the pump has the bolus, from here, the watch or the pump. Not logged and Not sent end nothing. With No answer the round goes on until the answer comes. A bolus canceled part way ends it.
- At step 5 the reading is already taken, and the words are gone.

**The Now tab's badge** is the grey 1, spoken "Now, 1 waiting", at steps 1, 3 and 5, at "Not today", and while the report is not answered. It is never the red "!", which means the pump.

## The report
A panel over Now, titled with the round's name. It slides up by itself once, when the round ends or the next time Now is opened. It waits while a bolus is running or has no answer, another panel is open, or Carbs needed is live. Swiping it down closes it, as every panel, and saves nothing.
- **It opens with the question:** Rise (its drift taken off), Per gram, This test; the setting's bar as it was; **Other carbs eaten**, No or Yes, with neither chosen; and Done dark.
- **No** turns it to **Counted**, green, and the bar grows from its old ± to its new one, what was added brighter; with reduced motion it is drawn grown. **Yes** turns it to Spoiled. He can change it until **Done**, which saves it. Only then does the reading join the bar.
- **Spoiled**, amber: Reason, with its time (Bolus · Carbs · Control-IQ on · Other carbs · Ended · Not level · No reading), then Step, and the bar as it was. There is no question. Not level and No reading are a step 4 that reached its 2 hours without glucose levelling, or with too few readings.
- **Turn Control-IQ on**, "On pump" under it, with amber Off or Unknown, turning to grey On. The row is left out if it is already on when the report opens.
- The round leaves Now when Control-IQ is on. A report still not answered then is one line under whatever stands there, "Carb-rise test · Check report", which opens it.

## Notification
One for each round, on its own channel, Rounds, mirrored to the watch by Garmin Connect as Suggested is.
- It alerts once each time a step asks something of him: Turn Control-IQ off, Eat 15 g now, Ate the 15 g, and "Not today". At steps 2 and 4 it otherwise updates silently. It alerts during Control-IQ's Sleep too.
- **Turn Control-IQ on alerts again every 15 minutes** until the pump says it is on, or he taps **Dismiss** on it. Dismiss stops the alerts only: the notification, the card and the badge stay until it is on. A swipe is not Dismiss: it is posted again, and the alerts go on.
- Its title is the card's imperative, its text "Carb-rise test · 3 of 5", with "Control-IQ Off" or "Control-IQ Unknown" whenever it is either. Step 3 has Done, which does what the card's does. A tap opens Now.
- While Carbs needed is live it reads as the one line does, with no Done.

## Words
- Approved by Connor: Tuning · Offer rounds · Start · Done · Counted · Spoiled · Looks right · End round
- Already in the app: Basal, Dismiss, Undo, Carb ratio, Correction factor, Control-IQ, On board, Suggested, No data, Not logged, Old reading, No reading, Pump not connected, Next, Cancel
- New here, for his approval: Carb-rise test · Overnight basal · Programmed · Measures · Takes · Fast carbs · Ends on · Off until the end · Last carbs · the five imperatives · Ate the 15 g · Check report · Flat for · Not today · Since carbs · Rise · Unknown · Ends round · End · Report · New · On pump · 15 g logged · Not level · Per gram · This test · Other carbs eaten · Reason · Step · Ended

## Must survive
- **Bolus suggestions pause while a round runs,** as they do around a pre-bolus: from Start until the round has ended and Control-IQ is on, there is no Suggested card, no notification and no amount. A live one goes at Start. The Forecast row gives its place to the round.
- **Carbs needed is untouched.** A round never stops it, and its card, its notification and its place come before the round's.
- Only what he does cuts a round short: a bolus, other carbs, Control-IQ on, or End round. A glucose level never does, and neither does a restart or a lost connection. Step 4's 2 hours are the test's full length, not a cut.
- **Control-IQ is never left off by accident.** While it is off in a round, Now and the notification say so. Once the round is over they ask for it back until the pump confirms it.
- Setting suggestions keep their evidence, Done, Snooze and Undo.
- The app never names an insulin dose in a round, never sends insulin for one, and never switches Control-IQ.
- Harmonic has no low-glucose alert of its own; the pump's and the sensor's own app's are the safeguard. No screen here shows or implies one of Harmonic's.
- Nothing changes on the pump until he enters it there. Everyday history alone never gives a correction factor.
- Bolus stays Now's one filled button. A round changes neither what Bolus and Log carbs do nor how many taps they take.
- No sentence on any screen. The five tabs do not change.

## Replaces in harmonic-app.md
- Insights' list, "suggestions follow in rank order, the first open": setting suggestions move into Tuning, and Patterns keeps the rank order and the first open. Changed there too.
- Screens, Insights: it also owns Tuning. Screens, Now: it also owns the running round.
- Suggested boluses, "None while": a round running is added, for suggested boluses only. Carbs needed's own "None while" borrows that list; this entry does not carry over to it.
- [oref0-on-now.md](oref0-on-now.md), the row on Now: no Forecast row while a round runs.
- Devices, Tab badge: Now can carry a grey count.

## Not here
- How an overnight round is offered at bedtime (#223, #225), and Carb ratio's start panel (#224).
- Looking back at readings by source. It comes with the second source (#222).

## Amendments
- 2026-12-22 Connor, relayed by the coordinator, on where Tuning lives: "let's put tuning inside of insights. I mean, essentially it becomes tuning and have it as two separate sections, which is kind of how it's always been."
- 2026-12-22 Connor, relayed by the coordinator, on the button after the test's carbs: "I don't know if I love the word eaten, maybe just done".
- 2026-12-22 Connor, relayed by the coordinator, on bolus suggestions during a round: "Pause suggestions".
- 2026-12-22 Connor, relayed by the coordinator, shown Insights with setting suggestions in the ranked list (A) and inside Tuning over a "Patterns" list (B): "B: inside Tuning".
- 2026-12-22 The coordinator: Turn Control-IQ on alerts every 15 minutes until it is on or dismissed; the 10 % steps for each segment; the card asking about carbs already eaten.
- 2026-12-22 The coordinator reports these as decided, without his words: the card and panel for a running round; Carbs needed keeping its place, the round on one line; no Offer rounds on Carb ratio; Done logging the test's carbs while Log carbs ends the round; the approved words above.
- 2026-12-22 The design's own, not put to Connor: the grey badge, "Ends round" on Bolus and Log carbs, the End round dialog, "Not today" after 2 hours, step 4 finishing at 2 hours, Undo on the test's carbs, and a report left unanswered not counting.
- 2026-12-22 A cold critique found 15 things, and its recheck 6 more. All are fixed above but one: the hyphens in "Carb-rise" and "Control-IQ", which are drawn as on every shipped screen.
