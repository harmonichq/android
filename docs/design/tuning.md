# Tuning and rounds (issue #218) — design lock
Status: locked 2026-12-22 by Connor. Amended 2026-12-23: read "Replaced on 2026-12-23" first.
Embodiment: shipped (revise). It changes Insights and Now in [harmonic-app.md](harmonic-app.md), whose rules hold for everything not named here. Terms are [ADR 228](../adr/adr-228-measured-correction-factor.md)'s.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: six, drawn by the app's own components and shown to Connor beside this page: Insights, the Tuning page, the start panel, the card at step 3, and the report, counted and spoiled. They are not in the repo. Every value in them is made up, and every number on this page that is not a rule is an example.

Covers the carb-rise test from start to report. The other rounds (#223, #224, #225) take this card and this report, and each adds its own steps, start panel and offer here before it is built.

## Replaced on 2026-12-23
Connor locked [tuning-rounds.md](tuning-rounds.md): Tuning with a band and a page for each setting, and the other three rounds. Where the two pages disagree, that one holds. Its first package is built: Tuning, on Insights and on its own page, looks as that page says. So is the report's band (#221).

| On this page | Now |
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
| Not here: offers, Carb ratio's panel, readings by source | there |

Words that go: Looks right, Offer rounds, Programmed.

**Stands:** what a suggestion is and its 10 % steps, one card for a whole setting from everyday history, the carb-rise test from start to report, the card on the new Now, notifications but for the overnight rule, and Patterns.

## Two tabs on Insights
Connor's change, 2026-12-23: "Amendments" has his words. It replaces the two sections under "Insights: Tuning and Patterns", the whole of "The Tuning page", and the same parts of [tuning-rounds.md](tuning-rounds.md). What a suggestion is, and how each setting is measured, stands. (coordinator, but where marked)

- **Two tabs at the top of Insights, Patterns and Tuning,** changed by a tap only. (Connor: tap only) They are Overview's switch for 14, 30 and 90 days, in its size and place. The switch stays put while the tab under it scrolls. A swipe never changes tab.
- **Patterns** has the patterns as before, ranked, the first open, with no title: the tab says it. Swiping one left snoozes it, as before.
- **Tuning** has, in this order: the change being watched; Overnight basal, Carb ratio and Correction factor, each with its range, its band and its suggestions; then Previous. A setting's row opens its page, and that is the one way in. The watched change and Previous are changes to settings, so they are here.
- **Each tab ends with its own Snoozed:** patterns under Patterns, settings' suggestions under Tuning.
- **The Tuning page is gone,** with the title and chevron that opened it. Start test is on each setting's page only.
- **It opens on Patterns.** Suggestions can stand for days, so opening on Tuning for them would keep Patterns out of sight. The Tuning tab has a count of the suggestions there and a change that can end, grey while Patterns is shown and blue on Tuning (2026-12-23, #283). A screen reader reads "Tuning, 4 waiting".
- **The tab is kept** while the app runs, when the phone is turned, and when Android closes the app in the background and restores it. Back from a setting, the watched change, Previous or Snoozed returns to the tab he left. A fresh start opens on Patterns.
- **The bottom bar still says Insights,** with its light bulb. The five tabs do not change.
- **A running round and its report stay on Now,** and so do the rounds' notifications: they ask something of him there, and none of them opens Tuning. (design)
- **Before the first answers:** Tuning has its three settings over the ring; Patterns has the ring alone, or "No data" when nothing is being worked out. With answers and no patterns, Patterns reads "None". (design)

## A setting's page: its band and its Tests card
Connor, 2026-12-23, relayed by the coordinator: "the chart layout is still fugly look at my screen"; 'tests "ask to test at bedtime" needs more info?'. A band redrawn in layers was built and rejected; "Amendments" has Connor's words. The Tests card replaces card 3 of "A setting's page" in [tuning-rounds.md](tuning-rounds.md); the rest of that page stands. (design, except as said)

**The band** is drawn as it was, on its 60 % scale with the readings inside it, but for three things (coordinator):
- **"On pump"** starts at the left, under Measured, not over the middle.
- **A reading past the scale** stands at its edge, faint as every reading outside the band is. It was not drawn before. No reading stands across an end of the band.
- **Readings stack under the band's middle line,** three high at most, or two where 15 or fewer make the dots large. The next stands beside its stack. Where there are too many for the band they stand closer together, not outside it.

**The Tests card,** the same on the three pages: the control first, then at most five facts, a small label and value on a line each, with no rules between them. The facts stand whether the switch is on or off.

| | Overnight basal | Carb ratio | Correction factor, Carb-rise test |
| --- | --- | --- | --- |
| Control | Ask to test at bedtime | Start test; Fast carbs | Start test; Fast carbs |
| When | Within 1 h of bedtime | | |
| Needs | Glucose 70 to 180, 4 h since carbs | 4 h since carbs | 4 h since carbs |
| Asks | | Turn Control-IQ off, bolus, eat 20 g | Turn Control-IQ off, eat 15 g |
| Control-IQ | Off overnight | | |
| Takes | | About 3 h 30 min | About 2 h |
| For ±10 % | About 12 nights | | About 12 tests |
| Last test | its date and value, "spoiled", or None | the same | the same |

- **New words:** When, Needs, Asks, For ±10 % and Last test.
- The grams in Asks follow Fast carbs. The time a test takes moves from under its name to Takes.
- **The start panel has the rest:** what ends the test, and whatever else stands in the way. Needs has only what can be planned for.
- **"About 12" is ADR 229's:** about twelve tests that agree, with nothing else counted. Everyday nights lessen it and tests that disagree add to it. Carb ratio has no such row: how many it takes depends on the correction factor's own ±, which widens its range (ADR 224).
- **Last test** is the latest that was judged. A Carb ratio test spoiled before its bolus never shows there, because its record starts at the bolus. An Overnight basal test has the date of its morning, counted or spoiled.
- "When" is an hour either side of Mute's Start, and 10 PM to midnight with Mute off (ADR 223; amended 2026-12-28, #377: it was the pump's Sleep schedule).
- Overnight correction gets the same facts under its own switch once the app offers it.

## Insights: Tuning and Patterns
Now two tabs, not two sections: "Two tabs on Insights" above.

Under the watched change, when there is one, Insights has two sections. This changes the single ranked list [harmonic-app.md](harmonic-app.md) locked: setting suggestions leave it for the setting they change.

**Tuning** is one card: "Tuning" and a chevron, then Overnight basal, Carb ratio and Correction factor, each with its ± and its bar.
- **A setting's suggestion** is one line under its bar: its hours, old → new and a small tinted **Done** ("4 to 7:30 AM", "1.80 → 1.62 U/h"). With more than one, each has its line, in the order they are ranked today. Every basal suggestion sits under Overnight basal; one for daytime hours reads "Basal 2 to 5 PM". One for the whole day has no hours.
- **A tap on the line** opens its evidence in its place, as the suggestion's card has it today: the plot, Estimate, Range, the count and Done, with a chevron that closes it. Lines start closed. An open one has the only filled button.
- **Swiping it left** snoozes it, with the bar and Undo, and a screen reader offers Snooze, as rows do today. Done means what it does today: he has entered it on the pump.
- **A suggestion from everyday history** (basal and carb ratio) shows when its own range excludes the programmed value, or when lows recur at hours with too few nights to measure: the engine then lowers basal one step, on the lows alone. That one has its line and Done like any other, and opened it has the count and Done, with no plot, Estimate or Range. Where only some of its hours were measured, its amounts and evidence are the first measured half hour's. Its amount is as today, and while it shows the setting reads Suggested, not Looks right. (Amended 2026-12-22, #229; coordinator's call, not put to Connor. It was the range alone.)
- A tap anywhere else on the card opens the Tuning page.
- The card stands even while Insights has no other answers yet, above the ring.

**Patterns**, a title over the list below, holds only patterns and habits, ranked as today with the first open. With none, the title goes too. Previous and Snoozed stay at the end, and hold suggestions of both kinds.

**The bar** shows how tightly the readings pin the value, never how good the setting is. It is full at ±10 %. Its fill is (10 ÷ the ±)², at most full: ±20 % is a quarter. With no readings it is empty and reads "No data".

## The Tuning page
Gone, 2026-12-23: "Two tabs on Insights" above. What it says of how a setting is measured stands.

Opened from the section; Back returns to Insights, whose tab stays selected. One card for each setting, in that order:
- Its name, and on the right **Suggested** and the value while the setting has a suggestion on Insights, or **Looks right** while it has none and the range includes the programmed value. Otherwise nothing. The suggestion itself, with its Done, is under the setting's bar on Insights.
- **What a measured value suggests:** one entry for each profile segment whose programmed value is outside the measured range. Each is one 10 % step toward the measured value, and stops at it, never past it. With more than one suggestion, or one for daytime hours, the page reads Suggested with no value.
- The measured value, and **Programmed** with the active profile's. Where its segments differ it reads "30 to 38", and Looks right needs the range to include them all. For Overnight basal, only the night's segments count.
- The bar; under it the range, then the ± and what it came from ("3 tests", "4 nights", "31 meals").
- **Offer rounds**, a switch, off until he turns it on: on Overnight basal and Correction factor only. Carb ratio has none, because the app never offers its round.
- **Start**, tinted: on Correction factor and Carb ratio. It opens the start panel. A Start or a switch appears once the round behind it is built; all of them are. The picture shows the page with all of them.
- With no readings: the empty bar, "No data" and Programmed; no measured value, range or Looks right.
- **One card for a whole setting, from everyday history** (amended 2026-12-22, #229; coordinator's call, not put to Connor). Overnight basal is its half hours from midnight to 6 AM. Carb ratio is all of its meal blocks.
  - The measured value is one figure where the programmed value is the same throughout: the mean of the parts, by how long each is, or by meals for carb ratio. Where programmed values differ, it reads low to high, as Programmed does, with one figure for each.
  - The ± is that of the least precise part, so the bar never claims too much. The range is the measured figure less and plus that ±, rounded outward; for low to high, the low figure less it and the high one plus it. A setting with one part shows that part's own range. Suggestions still go by each part's own range. The count is the nights or meals behind all the parts.
  - It reads Looks right when no part asks for a change and the value programmed at each part's hours is in that part's range and in the range shown. A part that disagrees but is held, for want of meals say, leaves the card with neither word.
  - A part with fewer than 3 nights or meals has no estimate, because a range from one or two says nothing of how well the value is known. It has no share in the figure, the ± or the count. A setting with no estimate in any part reads No data. (Added 2026-12-22, #229; coordinator's call, not put to Connor.)
  - A part measured as zero has no ± to give. Among several, the range is then all that the parts' ranges cover, and the bar is empty with no ±. (Added 2026-12-22, #229; coordinator's call, not put to Connor.)
- Every Start is dark from Start until Control-IQ is on, and while a report is not answered.

## The start panel
It slides up over the setting's page, titled with the round's name. Labels and values only:

| Label | Value |
| --- | --- |
| Measures | Correction factor |
| Takes | About 2 h |
| Fast carbs | 15 g or 20 g; 15 g each time it opens |
| Control-IQ | Off until the end |
| Ends on | Bolus, other carbs, Control-IQ on |
| On board | 0.00 U |

**Start** is the one filled button. It is dark while something stands in the way, and the last row says what, in amber: Carbs needed 15 g · Blood sugar 64 (any low) · On board 1.20 U · Last carbs 40 min ago · Pump not connected · Old reading · No reading · Notifications off (the app's, or the Rounds channel). #221 sets how much insulin and how recent carbs are too much. Start closes the panel and opens Now at step 1.

## The round on Now
A round runs from Start until it has ended and the pump says Control-IQ is on. It is a card in the Suggested card's place and shape: "Carb-rise test · 3 of 5", one short imperative, five segments (finished green, this one white, the rest dark), then figures. (Its look and place are now "In Now's slot" below.) Steps 1 and 5 add "On pump" after the count. X, spoken "End round", asks in a dialog titled "End round" with Cancel and End. Control-IQ's figure is amber whenever it is Off or Unknown.

| Step | It reads | Figures | Button | Moves on when |
| --- | --- | --- | --- | --- |
| 1 | Turn Control-IQ off | Control-IQ On · Next, Wait for flat 30 min | | the pump says it is off |
| 2 | Wait for flat | Flat for 12 of 30 min · Control-IQ Off · Next, Eat 15 g | **Done**, only after going back from step 3 | 30 minutes are flat and step 3 has what it needs |
| 3 | Eat 15 g now; once glucose rises, Ate the 15 g | Flat for 34 min · Control-IQ Off · Next, Wait 90 min | **Done** | he taps Done |
| 4 | Wait to level off | Since carbs 40 of 90 min, from 90 on 100 of 120 min · Control-IQ Off · Rise 31 mg/dL | | glucose levels off after a rise, 90 minutes after the carbs at the soonest and 2 hours at the latest |
| 5 | Turn Control-IQ on | Control-IQ Off or Unknown · Report, Counted, and a chevron | | the pump says it is on |

- **Step 2** can last all day. After 2 hours Flat for reads "Not today" in amber, which alerts and badges once. The round still waits until he ends it. A gap of more than 10 minutes between readings starts the flat count again.
- **Step 3, before a rise,** needs all of these: a current reading that is not low, glucose not falling, no carbs asked for, the pump connected, Control-IQ Off, and no bolus running or without an answer. Without one of them the round goes back to step 2; it does not end. The test's carbs are never asked for beside carbs for a low.
- **Back at step 2,** Done stays, and does what it does at step 3. A rise there returns to step 3 as "Ate the 15 g". Coming back to step 3 in the same flat stretch does not alert again.
- **A rise** is counted from the lowest reading since the round first said eat, across any gap or restart. #221 sets how much is a rise.
- **Step 3, once glucose has risen,** never goes back, and the round never says eat again. The card reads "Ate the 15 g", with Done still there, and alerts once. Done then logs the carbs at the time the rise began; before a rise, at the tap. If he did not eat, End round is the way out.
- **Step 4** finishes at the latest 2 hours after the carbs' logged time. Nothing delays that: not Control-IQ Unknown, a lost sensor, a bolus with no answer, a restart, or an unanswered report.
- **Step 5** follows every round that ends, spoiled or ended by him too, unless the pump says Control-IQ is on. Unknown counts as not on. It has no X. Its chevron opens the report, which reads "New" until it is answered.
- **Control-IQ unknown** (the pump is not connected): the figure reads "Unknown". It is never guessed. Steps 1 and 5 hold. Step 2 counts on but does not go to step 3. Step 3 goes back to step 2 before a rise, and holds, with Done, after one. Step 4 runs on.
- **Any ending at step 1** (End, a bolus, logged carbs) gives no report. The app asks the pump: if it says On, the card goes. If it says Off, does not answer, or is not connected, step 5 stands and alerts.
- **One line:** while the Carbs needed card is live or a pre-bolus is pending, that card keeps its place, and the round is one line under it: "Carb-rise test · 4 of 5", and "Control-IQ Off" or "Control-IQ Unknown" in amber on the right while it is either; at step 5, "Turn Control-IQ on" there instead. It has no button, and never asks him to eat for the test beside carbs for a low.
- **Carbs asked for with no card** (dismissed, or Carbs off in Settings): the round's card stands, with Carbs needed 15 g as its last figure. Step 3 never starts, and before a rise never stays, while carbs are asked for, card or not.
- **A restart** of the app or the phone resumes the round at its step, with its times as they were.
- **Large text:** the imperative takes a second line and the figures wrap to a second row. Nothing is cut.

**The test's carbs and other carbs.**
- **Done** logs the test's grams as the round's own, and the round goes on. A bar in the slot's line reads "15 g logged" with Undo, as Pre-bolus ended's does; Undo takes the carbs out of the log and returns to step 3 as it would read now: "Ate the 15 g" if glucose has risen; if it has not, "Eat 15 g now", or step 2 while step 3 lacks what it needs. The bar's 10 seconds start when Now is next on screen, so a Done from the notification or the watch can be undone too, but only during step 4. Done is dark while logging. If that fails the card says "Not logged" in red and Done can be tapped again. Day lists them as "Carb-rise test", not Carbs.
- **Log carbs and Bolus** carry a second line, "Ends round", through steps 1 to 4. Their panels show the same words beside the title, so it is there when Carbs needed's Log opens one. Opening them ends nothing: the round ends when the carbs are logged or the pump has the bolus, from here, the watch or the pump. Not logged and Not sent end nothing. A bolus with No answer does not end the round until the pump is known to have it; before a rise, step 3 goes back to step 2 meanwhile. A bolus canceled part way ends it.
- At step 5 the reading is already taken, and the words are gone.

**The Now tab's badge** is the grey 1, spoken "Now, 1 waiting", at steps 1, 3 and 5, at "Not today", and while the report is not answered. It is never the red "!", which means the pump.

## In Now's slot (2026-12-22)
Now has one slot, there while something is asked or under way, locked in [`now.md`](now.md), which wins about Now. The round is one of the things it holds, after Carbs needed, a pre-bolus and a bolus going out. Where this section and "The round on Now" above disagree, this section wins. The steps, what moves each on, and the test's carbs stay as they are above. What is not marked here is the design's own or the coordinator's, not Connor's.
- **In full:** the label "Carb-rise test · Step 2 of 5 · 12 of 30 min", with X at the top right on steps 1 to 4, through the End round dialog. Under it the step's words, and a thin bar at a step that waits. Step 2 reads "Waiting for steady glucose", and so does the notification's title.
- **A step done on the pump** (1 and 5) has the tag "On pump" and no button. **A step he answers** has Done, whenever the round is in full, in the slot or in the list. (Coordinator's call)
- **No five segments and no row of figures:** Flat for, Control-IQ, Next and Since carbs are gone.
- **"Not today"** is amber, in the minutes' place. One short line under the step's words has the rest: "Rise 31 mg/dL" at step 4, "Carbs needed 15 g" when carbs are asked for with no card, "Not logged" in red, "Notifications off" in amber.
- **As the 48 dp line** it reads the step's words alone when the step asks something, "Turn Control-IQ off", "Eat 15 g now". Otherwise "Carb-rise test · Step 2" and "12 of 30 min". It has no Done and no X: he taps it into the full place, or opens the list when there are three or more. (Coordinator's call)
- **After Done** what he had swapped the round for has the full place again, so Carbs needed is never hidden by the Undo bar. Done takes no tap in the round's first half second in the full place, so a tap meant for Log does not log the test's carbs. (Coordinator's calls)
- **The report** is a thing of its own, after the round: the line "Carb-rise test · Report" under step 5, with a ring while the pump's history is awaited, then "Check report" and New, and Counted or Spoiled once answered. With two things in the slot a tap on it opens the report and does not swap. Left alone, it stands in full.
- **"15 g logged" and Undo** take the line's row, as "Pre-bolus ended" does.
- **No suggested bolus** stands beside a round.
- **Every kind of round** takes this place by these rules, with its own name, steps and words. Overnight basal's waiting step has "3 of 6 h · Drift +6 mg/dL" under its bar, and "3 of 6 h" on the line. (#223) Carb ratio's have "12 of 30 min", and "1 of 3 h · Change +22 mg/dL". (#224)
- **Large text:** the step's words stay on one line and grow only as far as they fit. The name is cut short first, never the step or its minutes.
- **What is not known stands in the way of Start** as Bolus No data, Carbs needed No data and Last carbs No data; a running bolus as Bolus running. A test with no carb ratio to be had is Spoiled, No carb ratio. (After an independent review.)
- **When the readings or the pump's history cannot be read,** a round of any kind still has its card, X and its endings by the clock still end it, and it asks for Control-IQ. It does not ask for a bolus or carbs until they can be read: that step goes back to waiting for steady glucose. Only after the Carb ratio round's bolus is in does it still ask him to eat. (#224, coordinator)
- **While another round runs or its report is not answered,** Start is dark.

## The report
A panel over Now, titled with the round's name. It slides up by itself once, when the round ends or the next time Now is opened. It waits while a bolus is running or has no answer, another panel is open, or Carbs needed is live. Swiping it down closes it, as every panel, and saves nothing.
- **It opens with the question:** Rise (a fall before the carbs taken off), Per gram, This test; the setting's band as it was; **Other carbs eaten**, No or Yes, with neither chosen; and Done dark.
- **No** turns it to **Counted**, green: the band is filled with the new range, the old one is a dashed outline on it, and the ± reads "±15 % → ±14 %". **Yes** turns it to Spoiled. He can change it until **Done**, which saves it. Only then does the reading join the setting's own band.
- **Spoiled**, amber: Reason, with its time (Bolus · Carbs · Control-IQ on · Other carbs · Ended · Not level · No reading), then Step, and the band as it was. There is no question. Not level and No reading are a step 4 that reached its 2 hours without glucose levelling, or with too few readings.
- **Turn Control-IQ on**, "On pump" under it, with amber Off or Unknown, turning to grey On. The row is left out if it is already on when the report opens.
- The round leaves Now when Control-IQ is on. A report still not answered then is one line under whatever stands there, "Carb-rise test · Check report", which opens it.

## Notification
One for each round, on its own channel, Rounds, mirrored to the watch by Garmin Connect as Suggested is.
- It alerts once each time a step asks something of him: Turn Control-IQ off, Eat 15 g now (once for each flat stretch), Ate the 15 g, and "Not today". At steps 2 and 4 it otherwise updates silently. It alerts while suggestions are muted too.
- **Turn Control-IQ on alerts again every 15 minutes** until the pump says it is on, or he taps **Dismiss** on it. Dismiss stops the alerts only: the notification, the card and the badge stay until it is on. A swipe is not Dismiss: it is posted again, and the alerts go on. After a restart the notification is posted again too, and the alerts go on unless he had tapped Dismiss.
- Its title is the card's imperative, its text "Carb-rise test · 3 of 5", with "Control-IQ Off" or "Control-IQ Unknown" whenever it is either. It has Done whenever the card does, and it does the same. A tap opens Now.
- While Carbs needed or a pre-bolus is on Now's card it reads the same, with no Done, and only step 5 alerts. Step 5 keeps Dismiss. (Amended 2026-12-22, #221; coordinator's call. It read as the round's one line did.)

## Words
- (Offer rounds, Looks right and Programmed went on 2026-12-23.)
- Approved by Connor: Tuning · Offer rounds · Start · Done · Counted · Spoiled · Looks right · End round
- Already in the app: Basal, Dismiss, Undo, Carb ratio, Correction factor, Control-IQ, On board, Suggested, No data, Not logged, Old reading, No reading, Pump not connected, Next, Cancel
- New here: Carb-rise test · Overnight basal · Programmed · Measures · Takes · Fast carbs · Ends on · Off until the end · Last carbs · the five imperatives · Ate the 15 g · Check report · Flat for · Not today · Since carbs · Rise · Unknown · Ends round · End · Report · New · On pump · 15 g logged · Not level · Notifications off · Per gram · This test · Other carbs eaten · Reason · Step · Ended

## Must survive
- **Bolus suggestions pause while a round runs,** as they do around a pre-bolus: from Start until the round has ended and the pump says Control-IQ is on, there is no Suggested card, no notification and no amount. A live one goes at Start.
- **Carbs needed is untouched.** A round never stops it, and its card, its notification and its place come before the round's.
- Only what he does cuts a round short: a bolus, other carbs, Control-IQ on, or End round. A glucose level never does, and neither does a restart or a lost connection. Step 4's 2 hours are the test's full length, not a cut.
- **Control-IQ is never left off by accident.** While it is off or unknown in a round, the notification says so. Now shows the step, and Now's own "Pump not connected" covers unknown. (Amended 2026-12-22, #221; it was Now and the notification both.) Once the round is over they ask for it back until the pump confirms it, through a lost connection and a restart.
- Setting suggestions keep their evidence, Done, Snooze and Undo.
- The app never names an insulin dose for a round; the Bolus panel he opens himself is unchanged. It never sends insulin for one, and never switches Control-IQ.
- Harmonic has no low-glucose alert of its own; the pump's and the sensor's own app's are the safeguard. No screen here shows or implies one of Harmonic's.
- Nothing changes on the pump until he enters it there. Everyday history alone never gives a correction factor.
- Bolus stays Now's one filled button. A round changes neither what Bolus and Log carbs do nor how many taps they take.
- No sentence on any screen. The five tabs do not change.

## Replaces in harmonic-app.md
- Insights' list, "suggestions follow in rank order, the first open": setting suggestions move into Tuning, and Patterns keeps the rank order and the first open. Changed there too.
- Screens, Insights: it also owns Tuning. Screens, Now: it also owns the running round.
- Which setting suggestions show: one from everyday history needs its own range to exclude the programmed value.
- Suggested boluses, "None while": a round running is added, for suggested boluses only. Carbs needed's own "None while" borrows that list; this entry does not carry over to it. Changed there too, as is what Now owns.
- Devices, Tab badge: Now can carry a grey count.

## Not here
- How an overnight round is offered at bedtime (#223, #225), and Carb ratio's start panel (#224).
- Looking back at readings by source. It comes with the second source (#222).

## Amendments
- 2026-12-22 Connor, relayed by the coordinator, on where Tuning lives: "let's put tuning inside of insights. I mean, essentially it becomes tuning and have it as two separate sections, which is kind of how it's always been."
- 2026-12-22 Connor, relayed by the coordinator, on the button after the test's carbs: "I don't know if I love the word eaten, maybe just done".
- 2026-12-22 Connor, relayed by the coordinator, on bolus suggestions during a round: "Pause suggestions".
- 2026-12-22 Connor, relayed by the coordinator, shown Insights with setting suggestions in the ranked list (A) and inside Tuning over a "Patterns" list (B): "B: inside Tuning".
- 2026-12-22 The coordinator, on the round in Now's slot (#221): how it is ended as the line, and where Done is. The report's bar became the band of [`tuning-rounds.md`](tuning-rounds.md).
- 2026-12-22 The coordinator: Turn Control-IQ on alerts every 15 minutes until it is on or dismissed; the 10 % steps for each segment; the card asking about carbs already eaten.
- 2026-12-22 The coordinator reports these as decided, without his words: the card and panel for a running round; Carbs needed keeping its place, the round on one line; no Offer rounds on Carb ratio; Done logging the test's carbs while Log carbs ends the round; the approved words above.
- 2026-12-22 The design's own, not put to Connor: the grey badge, "Ends round" on Bolus and Log carbs, the End round dialog, "Not today" after 2 hours, step 4 finishing at 2 hours, Undo on the test's carbs, and a report left unanswered not counting.
- 2026-12-22 A cold critique found 15 things, and its recheck 6 more. All are fixed above but one: the hyphens in "Carb-rise" and "Control-IQ", which are drawn as on every shipped screen.
- 2026-12-22 Connor, relayed by the coordinator, on the six pictures: "locked". They do not show the card reading "Ate the 15 g", or the rules in the next entry.
- 2026-12-22 The coordinator (#221): the round's card follows the new Now Connor locked under #238; "Card on the new Now" above has it. Now no longer says Control-IQ is off in a round; the notification does.
- 2026-12-22 The coordinator (#221): before "Eat 15 g now" glucose must also drift no more than a test that counts may ([ADR 221](../adr/adr-221-carb-rise-test.md)), and the notification under Carbs needed or a pre-bolus is as "Notification" now says.
- 2026-12-23 The coordinator (#221): that drift is at most 10 mg/dL down or 5 up in 30 minutes, over the last 30 minutes and over the last 15. A fall is taken off the rise in full, also one that carbs logged late would hide, and a rise is left on. So a drift that was there 15 minutes before he ate, logged within half an hour of eating, does not make the rise read low, beyond the sensor's rounding. A fall that begins as he eats, or in the 10 minutes before, still can: by up to 25 mg/dL at 90 minutes and 35 at 2 hours, and by more if it is steeper than that limit. [ADR 221](../adr/adr-221-carb-rise-test.md) lists the rarer ones. Done after a rise no faster than such a drift is Not level.
- 2026-12-22 The coordinator, after an independent review: a daytime basal suggestion stays under Overnight basal, labelled with its hours; fourteen gaps in the rules are closed above, chiefly never asking twice for the test's carbs or while low, step 5 whenever Control-IQ is not known to be on, one line under a pending pre-bolus, no Looks right beside a suggestion, and no Start with notifications off.
- 2026-12-23 Connor, relayed by the coordinator, on the six pictures of tuning-rounds.md: "honestly, yeah, sure. ... If there's any issues, I'll ask for them to be changed later". "Replaced on 2026-12-23" above lists what changed here.
- 2026-12-23 Connor, relayed by the coordinator, on the built app: "now there's two different ways to get into listing all of the tunings"; "I just don't feel like tuning is a part of Insights, it's a part of driving the settings that Insights can tell us, but it feels messy right now". On two tabs, and whether they swipe: "Tap only tabs". "Two tabs on Insights" above has it.
- 2026-12-23 Connor, relayed by the coordinator, on the built page of a setting: "the chart layout is still fugly look at my screen", and 'tests "ask to test at bedtime" needs more info?'. The coordinator had both cards built as proposed, to be corrected from the built screen.
- 2026-12-23 Connor, relayed by the coordinator, on those two as built. The band: "they suck", "why did you downgrade the whisker". The Tests card: "fine if not a little boring and verbose but we can roll with it". The old band is back with the coordinator's three changes, and the Tests card is cut to five facts at most: "A setting's page: its band and its Tests card" above.
- 2026-12-23 Connor (#283): the Tuning tab and a setting's page are redesigned by time of day, "Locked" in [tuning-by-time.md](tuning-by-time.md), and built. Where the two disagree, that page holds.
