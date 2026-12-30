# Now (issue #238) — design lock
Status: locked 2026-12-22; On board's closed state and its motion locked 2026-12-29, after Connor tried them on the phone: "yes ffs they're locked" (#409). Connor, shown `lock-a.png`, `lock-b.png` and `lock-c.png`: "Locked".
Embodiment: shipped (revise). Where this page and [harmonic-app.md](harmonic-app.md), [oref0-on-now.md](oref0-on-now.md) or [tuning.md](tuning.md) disagree about Now, this page wins; the rest of those pages stand.
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark.
Pictures: `mockups/now/lock-a.png` (quiet, forecast on and off, Carbs needed in a round, Suggested bolus), `lock-b.png` (pre-bolus, bolus going out, a round's steps 1 and 3), `lock-c.png` (no reading, pump not connected, forecast paused), `lock-d.png` (nothing asked, merged bolus marks; its slot is superseded: with nothing asked there is none), `slot3.png` (its A phones: the fixed slot and its line), `slot4.png` (the line's tap: two swap, three or more open a list). A thing alone is drawn in a slot too tall for it in all of these; it is 92 dp (#272), as in the app's own pictures. With nothing asked the app's own pictures win over all of these: `lock_quiet`, `lock_noAnswer`, `lock_noReading` and `lock_forecastPaused` in `harmonic-ui/src/test/snapshots/roborazzi/NowPictureTests`. `ob1-c.png` is On board as bolus and basal, and wins over all of these for that block; `ob1-c-hard.png` is its two hard cases, the pump at 0.00 and the two not known (#388). Both were drawn by the app's own screen in a throwaway test, the others by `mockups/redesign.py`; `ob1-c.png` is On board open, and closed and half way are `lock_quiet` and `onBoard_opening` among the app's own pictures (#409); `rd*.png` and `quiet2.png` to `quiet5.png` are the record of the rounds. Every value is made up.

## Approved screens
- Now, quiet, Forecast on chart on and off · `lock-a.png` · locked 2026-12-22
- Now, the card: Carbs needed, Suggested bolus, Pre-bolus, Bolus going out · `lock-a.png`, `lock-b.png` · locked 2026-12-22
- Now, a round on the card, alone and under Carbs needed · `lock-a.png`, `lock-b.png` · locked 2026-12-22
- Now, boluses close together as one mark · `lock-d.png` · locked 2026-12-22
- Now, the fixed slot: one thing, two and their swap, three and their list · `slot4.png`, and `slot3.png`'s A · locked 2026-12-22
- Now, trouble: No reading, Pump not connected, Forecast paused · `lock-c.png` · locked 2026-12-22
- Now, On board as bolus and basal · `ob1-c.png`, `ob1-c-hard.png` · locked 2026-12-28
- Now, On board closed, and its motion · `lock_quiet`, `onBoard_opening` in the app's own pictures · locked 2026-12-29 (#409)
- Now, the forecast's line and the pointer at Lowest · `forecast_3h_lowestBetweenDots` in the app's own pictures · locked 2026-12-29 (#421)
- Now, a suggested bolus over a pre-bolus, and their swap · `ps1.png`, `ps1-swapped.png` · locked 2026-12-28

## Why
Now began as a view of the pump. Harmonic's forecast, suggested boluses, Carbs needed, carbs on board, the pre-bolus and the tuning round were each fitted into the layout that was there. Connor, 2026-12-22: "as we've organically grown the information available to us, we have not necessarily holistically redesigned the now tab."

## What Now holds, by kind
Every fact on Now is one of four kinds. Each kind gets one home. Who says it is in brackets.

1. **Where he is.** The reading, its arrow and its age [sensor]; the chart and its window switch.
2. **What is working in him, and where it leads.** On board [pump], told apart as bolus and basal [Harmonic], Carbs on board [Harmonic], Basal [pump], the last bolus [pump], and Lowest [Harmonic]. One group: the state and the reading of it. Paused and No answer stand here, in Lowest's place.
3. **Asked of him now.** Carbs needed [Harmonic]; a suggested bolus [Harmonic]; a round's step that needs him: "Turn Control-IQ off", "Eat 15 g now", "Turn Control-IQ on" [round]. With nothing asked, this kind is absent.
4. **Under way.** A bolus going out [pump]; a pre-bolus counting its minutes; a round waiting ("Wait for flat", "Wait to level off").

Then his own actions: Bolus and Log carbs, with Meal between them once SparkyFitness is set up (#419).

## What this changes from today
- Today kinds 3 and 4, and Lowest, share one slot under the insulin row, by precedence: the pre-bolus card, else Carbs needed, else Suggested, else the Forecast row. The round would be a fifth, with a one-line form for when the slot is taken.
- Carbs on board and Lowest move from the Forecast row to stand with On board. The Forecast row goes.
- "Forecast" stops being the label over the recommendation. Lowest keeps its name. A recommendation is a request (kind 3) or it is not shown: "No bolus" goes.
- A bolus going out is shown as under way, not as the middle cell of the pump's row.

## More than one at once
These are real moments, and the layout has to hold them without special cases:
- A round waiting (kind 4) with Carbs needed (kind 3).
- A round's step (kind 3) with a pending pre-bolus (kind 4).
- A bolus going out (kind 4) with Carbs needed (kind 3).
- Nothing asked and nothing under way: only kinds 1 and 2.

Rules carried over, because they are about safety and not layout:
- No suggested bolus while carbs are needed, a bolus is going out, or a round runs. While a pre-bolus is pending one aims at the pre-bolus's own target (amended 2026-12-28, #399; there was none then).
- Carbs needed is never held back by a round or a bolus.
- A request that is a safety prompt is seen without scrolling.

## The layout, top to bottom
1. **Title bar:** Now, and the gear.
2. **The reading,** with its arrow and age. Beside it, one block headed "On board": insulin (drop) and carbs (the Log carbs mark), each a figure and its unit. A tap on the block opens and closes it (#409).
   - Closed, as Now opens, insulin is the pump's one figure with its unit, "2.95 U", over carbs.
   - Open, insulin is two rows, one figure size, as `ob1-c.png` draws them (#388): "3.37 bolus" beside the drop, and "−0.42 basal" or "+0.28 basal" under it, over carbs.
   - The tap moves it in 0.3 seconds, all of it at once: the total rolls over to bolus in its place as a counter does, basal slides and fades in from under it, and carbs move down. The top figure is never faint or gone. The digits the total and bolus start with stand still, and the rest rolls as one. Closing runs it backward, and a tap on the way turns it round. No other figure is shown on the way. The chart does not move: closed, the block keeps the room it needs open.
   - It stays as he left it across tabs, as the window switch does, and is closed again after he has closed the app.
   - The whole block is one button, tinted under a finger as the reading is, with no mark of its own. A screen reader has "On board", then "Total" or "Bolus and basal", and that a tap will "Show bolus and basal" or "Show total".
   - Bolus is the insulin still working from every bolus, Control-IQ's automatic ones too. Basal is what Control-IQ gave above or held back below the profile's rate and is still working.
   - Basal has its sign, and none at "0.00". The digits of the two rows line up and the sign hangs to their left. The words stand where the unit does, and are not cut at the normal text size.
   - Together the two are the pump's figure, which is not shown beside them but is a tap away. The pump never shows less than 0.00, so while it shows that, basal can be further under zero than bolus is over it.
   - While the two are not known, the pump's figure stands alone with its unit, "2.95 U", as before #388, and "–" when the pump has not given one. Then there is nothing to open, and the block is no button. If it was open, it opens again by itself once they are known.
3. **The chart,** straight under the reading. At 12h and 24h the forecast line is not drawn, as today, and Lowest takes its right-edge form. With Forecast on chart on, now sits at 60 % of the width: the pump's forecast in blue to 30 minutes, Harmonic's line dashed after it, and a ring at its lowest point labelled "Lowest 104". With it off, the ring and "Lowest" stand at the right edge on the chart's own scale. A chevron beside Lowest opens the Forecast page. Where there is no Lowest, "Forecast" and one word in amber stand there, as `lock-c.png` draws: "No answer" (the pump not connected included), "No reading", or "Paused" for any other cause. A turning ring stands there only while a first answer is worked out. A pre-bolus no longer pauses the forecast (#399).
4. **The delivery track,** under the plot and over the times: boluses as dots on its top row, those close together at these hours as one pill, the latest mark with its amount, or its boluses' total, to its left; basal's rate as a stepped line on its bottom row; "Basal" and the rate now at the track's end. At 24h a run of boluses less than about an hour apart reads as one long mark with its total.
5. **The window switch,** 3h 6h 12h 24h, a slim boxed strip tight under the chart's times.
6. **One slot,** only while something is asked, under way or can be undone. With nothing, there is no slot and no gap: the chart has that space, whatever the forecast says. Otherwise the slot is as tall as what it holds: 92 dp for one thing, and 48 dp more for a line or a bar under it. When it comes, goes, grows or shrinks the chart moves to its new height and is not cut to it; Bolus and Log carbs never move. It supersedes the card that grew for two parts and scrolled for three.
   - One thing stands in full, 92 dp, with no room left over: a label, an X in its top right corner where it can be dismissed or ended, one leading figure or one imperative, and a button shaped like the screen's others, tinted so Bolus stays the one filled button.
   - Two: the more urgent in full at the top, 92 dp, and the other as one 48 dp line under a divider, ending in an up-chevron. A tap on the line swaps them.
   - Three or more: the line names the next most urgent and counts the rest, "2 more", with a right-chevron. A tap opens a sheet with each in full, the most urgent first, and no title; a screen reader names it "Actions". The bolus's card there has its own Cancel bolus, since the sheet covers the one below.
   - A line's words are its kind's own: "Carbs needed · 15 g" and "Low in 25 min", red with the warning mark; "Pre-bolus · 4.50 U" and "Sent 18 min ago"; "Bolus · 6.70 U" and its state; a round's own words when its step asks something, "Eat 15 g now", otherwise "Carb-rise test · Step 2" and "12 of 30 min"; "Carb-rise test · Check report", whose tap opens the report. A night's reads "Overnight basal · Step 2" and "3 of 6 h", and its offer "Overnight basal · Test tonight".
   - With large text a line's name is cut short, never its figure or how it stands.
   - "Pre-bolus ended" and Undo take the line's row for their 10 seconds, as does a round's "15 g logged". With nothing else asked, the slot is that bar alone, 48 dp, and the chart has the rest at once.
   - Deliver, the X of Carbs needed, a suggestion or an offered test, and a round's Done take no tap from a finger that lands in their first half second in the full place, whatever was there before. The half second starts again when a card moves in the slot, because a line or a bar comes or goes under it, and in the sheet whenever a thing, Cancel bolus or the bar comes or goes. It starts again too when a suggestion's amount or Carbs needed's grams change, in the slot and in the sheet, and when the sheet closes, whose cards slide away under a quick tap. Any finger counts, also a second one, and one already down when the half second starts again takes no tap however long it holds.

   What each thing shows in full:
   - Carbs needed: the grams, "Low in 25 min" as a red tag with a warning mark, Log.
   - Suggested bolus: the units, "of 0.90 U needed" beside them, Deliver. While a pre-bolus is pending, that stands as the line under it (#399). The tag and "needed" open the Forecast page.
   - Pre-bolus: the units and "Sent 18 min ago". No bar and no count of 30 minutes.
   - Bolus going out: the dose leads, "Delivering" on the same line, and an 8 dp bar, one segment gliding without a break, closes it. No X. `lock-b.png` draws "1.25 U delivered" and a filled bar; the pump does not report that while a bolus runs, so the words here win.
   - A test offered at bedtime (#223, #225), after a suggested bolus and before a round: "Test tonight", Start, which opens its start panel, and X; under the Overnight correction's, the pump's low alert. It waits for Carbs needed, a pre-bolus and a bolus going out.
   - A round, after a bolus going out: "Carb-rise test · Step 2 of 5 · 12 of 30 min", then the step. A step that waits has a 4 dp bar. A step for the pump is tagged "On pump", and one done with a bolus "Bolus". A step he answers has Done. X ends the round, through tuning.md's End round dialog.
   - Sending, Canceling and No answer (amber) stand on the bolus card in the delivered figure's place, with no bar.
7. **Bolus and Log carbs,** then the tabs. With SparkyFitness set up, Meal is between them while they read just that and no round runs (#419).

## Settled by default, not put to Connor
- With Boluses or Carbs switched off in Settings, or after a dismiss, there is no card. The Forecast page still states the amount, after a dismiss with Deliver or Log under it (amended 2026-12-25, #366), and Lowest on the chart still shows a low forecast in red.
- On board's bolus and basal are Harmonic's, worked out from the pump's records and made to add up to the pump's figure (#388). Only Now has them: the notification, the watch, the Bolus panel and the tuning rounds keep the pump's one figure. Bolus insulin acting stays on the Forecast page. It is on a faster curve, so it differs from bolus here.
- The two are not known when the pump has not given its figure, when they were worked out over 10 minutes ago, or when together they are over 0.50 U from the pump's figure (#388). Added at the build, 2026-12-28, the builder's call: nor when they are dated over a minute ahead of the phone's clock, which has then been set back.
- Control-IQ is not shown on Now outside a round, as today.
- The Forecast page itself is not redrawn here. Its Deliver and Log are in [oref0-on-now.md](oref0-on-now.md).

## Must survive
Behavior, not layout.
- Every bolus state: sending, Sent to pump, Not sent, No answer, canceling, canceled, and Check again.
- Bolus is the screen's one filled button. It reads Finish, Cancel bolus or Check again when those apply.
- On board: a tap opens and closes it, nothing else on Now moves, and open is `ob1-c.png` (`onBoard_open`, `onBoard_opening`; #409).
- The reading opens Devices; "Pump not connected" opens Devices; old and missing readings read as they do today.
- Deliver sends only the amount shown, only while it is current. Dismiss, and what brings a dismissed one back.
- The pre-bolus: when it ends, End and Undo. Its 30 minutes are not shown (amended below).
- The round: its steps, its words, End round, its report, "Ends round" on Bolus and Log carbs, the Now badge.
- The forecast on the chart, off until turned on.
- Each notification, whose words match Now's.
- No sentence on any screen. No dose without a tap. No low alarm.

## Amendments
- 2026-12-22 Connor, shown the kinds as a list of six (the five above, with Harmonic's reading as its own, and his actions): "I feel like number five and number two are kind of grouped together. Otherwise the what you've listed seems right." Harmonic's reading joins what is working in him. That a recommendation is then a request or not shown is the design's reading, not his words.
- 2026-12-22 Connor, on the lowest figure: "We're not forecasting what is going to happen. We're just showing the lowest that we might forecast." Lowest keeps its name.
- 2026-12-22 Connor, on the Forecast row: "the forecast is what's gonna happen and then the recommendation is what you should see next."
- 2026-12-22 Connor, on the block as a whole: "this entire settings block is like a forecast or like an estimate or a like an algorithms, reading". He said "settings block" of the Forecast row.
- 2026-12-22 Connor, on the tuning round's request for the Suggested card's place: the redesign is not to "carve out a section for it"; "we need to go to those core principles".
- 2026-12-22 Connor, on the first three layouts: "very undesigned"; stats beside the number, the chart "tightly coupled with the number", and the window switch "takes up too much space".
- 2026-12-22 Connor, on the window switch: in the title bar it "needs to be more tightly coupled with the graph itself"; as plain labels, "I'm not even able to see it". It is a boxed strip under the chart.
- 2026-12-22 Connor, on Basal under On board: "you've sandwiched basil in". It moved to the delivery track; he asked for the track "a little taller".
- 2026-12-22 Connor, on the card: "\"wait for flat\" is stupid wording. \"12 of 30 min\" says nothing that makes sense to me. log button is a circle? low in 25min seems like a title but it's actually a warning? ... The x is in a weird spot." The step reads "Waiting for steady glucose" with a bar. This changes words locked in tuning.md, which its owner has to take up.
- 2026-12-22 Connor, on the pre-bolus: "I don't wait 30 min, I just pre-bolus when I can." On the bolus going out: "competing numbers", then "too tall".
- 2026-12-22 Connor: the round's "x needs a confirmation". tuning.md's End round dialog stands.
- 2026-12-22 Connor, on the chevron beside Lowest and the card's reason opening the Forecast page: "ok".
- 2026-12-22 The design's own, after a review of the build's work orders, not put to Connor: no card when switched off or dismissed; "Paused" while a pre-bolus is pending; Lowest at 12h and 24h; the bolus states on the bolus card; a bolus going out as a second part.
- 2026-12-22 Connor, told the pump reports no delivered amount while a bolus runs: "Use delivering or bolus in progress or something. whatever thepump uses honestly." The pump's own status for it is DELIVERING, so the card reads "Delivering" with a moving bar.
- 2026-12-22 The coordinator's call, not Connor's: carbs on board reads "–" when there is no reading under 10 minutes old to work it out from, where `lock-c.png` draws 12 g on No reading.
- 2026-12-22 Connor, on the moving bar: "I fucking hate that type of loading screen where it go go goes and then stops. I do not want a clear break in the animation." The bar is one segment, a third of the track, gliding at one speed and wrapping at the edge, in place of Material's (#244).
- 2026-12-22 Connor, shown `dots1.png` (dots as they were; A, neighbours merged with their total; B, thin bars): "oh my bad, yeah neighbors merge with the total and stuff makes more senes", then "sure build it". Dots whose middles are under 12 dp apart, as drawn there, are one pill (#245).
- 2026-12-22 Connor, on a slot that is always there: "A, fixed slot"; on what it holds with nothing asked: "Show something quiet". Of one that still grew for two things: "which solves nothing???"
- 2026-12-22 Connor, shown `slot3.png`: "is it tall enough to tap per android recs" (the line is 48 dp), then "A, slim line".
- 2026-12-22 Connor, on more than two: "the ability to drill into a queue might be nice down the line ?maybe we build for it now?", then of swapping and a list, "why not both? depending on how many items are queued right?". Shown `slot4.png`: "Locked".
- 2026-12-22 The coordinator's calls, not Connor's: the order of urgency, Carbs needed, a pre-bolus, a bolus going out, a suggestion; a swap lasts until what he swapped to goes or something new comes; "Pre-bolus ended" in the line's row; the slot empty when it is not known that nothing is needed.
- 2026-12-22 The builder's calls, not Connor's: "Nothing needed" is not said while insulin is still needed but held back, nor on a low reading or a low forecast; a newer Carbs needed in place of the last does not end a swap; "Pre-bolus ended" shows in the sheet too while the sheet is open.
- 2026-12-22 Connor, on the sheet's title: "\"Asked and under way\" is ai as fuck.", then "no title". The cards start under its handle.
- 2026-12-22 The coordinator's calls, not Connor's: the sheet's spoken name, "Actions"; Cancel bolus on the bolus's card in the sheet; the slot empty while the reading does not change at all.
- 2026-12-22 Connor, on the outlined box that read "Nothing needed" on his phone: "it feels bad to me" (#252).
- 2026-12-22 Connor, shown `quiet3.png`, whose C says why nothing is needed: "I like C, but it doesn't look nice as you've currently drawn it".
- 2026-12-22 Connor, shown `quiet4.png`: "I like the placement of the word nothing needed on ... C2, but I like the three column aspect of C1. Sentences are definitely out of the question."
- 2026-12-22 Connor, shown `quiet5.png`: "Yeah, okay, but we can't use a new word for insulin on board." It reads "on board", not "acting".
- 2026-12-22 The coordinator's calls, not Connor's: "–" for a figure that is not known; no quiet card when the app cannot know that nothing is needed.
- 2026-12-22 The builder's calls, not Connor's: "in 45 min" counts from now, not from the reading; "Needed" stays 0 U while insulin on board is not known, and only its detail goes; the ages past an hour in the Devices tab's words, "4 hours ago"; only the top line over "Pre-bolus ended".
- 2026-12-22 Connor, on his phone with the quiet card up at 230 mg/dL, where its green tick read as all good and the card as filler: "Reverse it", and "let things jump around if they have to" (#264). This reverses "A, fixed slot" and "Show something quiet" above for when nothing is asked. The quiet card is gone, with its tick and "Nothing needed"; the slot's other rules stand while it is there.
- 2026-12-22 The coordinator's calls, not Connor's: the chart's new height is animated, not a jump cut; with only "Pre-bolus ended" or "15 g logged" and Undo, the slot is the bar's height and the chart has the rest at once.
- 2026-12-22 The builder's calls, not Connor's: what comes stands still while the chart makes room for it.
- 2026-12-23 The coordinator's calls, not Connor's, after a review (#264): the half second above, counted from when the finger lands. On the tall chart a low Lowest can be tapped where a card's X comes, and X takes Carbs needed and its notification away with no Undo. Deliver, which sends at once, comes over the delivery track and the top of the window switch, or where another thing's button just was. The cost: Deliver also waits half a second after he swaps to a suggestion himself, or opens Now or the sheet on one.
- 2026-12-23 Connor, asked whether a change of the suggested amount should pause Deliver for half a second, so that he never sends an amount he did not read: "sure." (#270). It holds in the slot and in the sheet.
- 2026-12-23 The coordinator's calls, not Connor's (#270): closing the sheet starts the half second again; a finger that is down when it starts again takes no tap when it lifts, however long it held.
- 2026-12-23 The builder's call, not Connor's (#270): the X on Carbs needed waits after its grams change, because it hides Carbs needed until a reading asks for 5 g more than the grams it had. A figure he did not read would be hidden with it.
- 2026-12-23 Connor, on his phone with Carbs needed alone in the 140 dp slot: "It's ugly and tall for no good reason now that we don't need to reserve its position" (#272).
- 2026-12-23 The coordinator's call, not Connor's (#272): one thing alone takes 92 dp, not 140, and a line or a bar under it adds its own 48 dp. This supersedes the one height of "A, fixed slot", and the bands `slot3.png` and the lock pictures draw round a thing alone. A thing alone now stands 48 dp lower than over a line or a bar, so Deliver comes where its own X was when one joins, and where the line or Undo was when it goes; on the tall chart it comes over 24h. The half second covers each.
- 2026-12-25 Connor, relayed by the coordinator: "If I dismissed a forecast but then I click into the forecast on my phone, I should still get the actions I can take." (#366). The Forecast page offers Deliver or Log for a current amount, dismissed or not; the card stays away after a dismiss. Deliver there waits the same half second.
- 2026-12-28 Connor, shown `ob1-a.png` (the pump's figure over "3.37 bolus" and "0.42 less basal"), `ob1-b.png` (it over a small table) and `ob1-c.png` (no pump's figure, two large parts) (#388): "prefer B for the total basal, but C for the way it looks honestly... hmm." Then, shown `ob2-d.png`, B's figure over parts drawn as C's: "nah just do B.", and after that: "oh nah do C." Then, pointed by the coordinator at the pull request with `ob1-c.png` and `ob1-c-hard.png`, which was drawn after he chose: "locked".
- 2026-12-28 The design's own calls, not Connor's (#388): when the two are not known, and the pump's figure in their place; no sign at 0.00; the digits lined up, which `ob1-c.png` has a little off; that bolus counts Control-IQ's automatic ones, as the pump's figure does; that the words are not cut; that only Now has them.
- 2026-12-28 Connor, on suggestions after a pre-bolus (#399): "have the forecast and suggestion algorithm target 80 mg/DL or whatever my eating soon target is set to after a pre-bolus is delivered, so I get suggestions to put my on that lower target for up to 30 minutes." This reverses "Yes, pause them" of 2026-12-17 for suggested boluses. Shown `ps1.png` and `ps1-swapped.png`, and asked whether the first is approved with the suggestion above the pre-bolus: "approved".
- 2026-12-28 The design's own calls, told to Connor beside the pictures (#399): the lower target ends with the pre-bolus's Finish or X, or after its 30 minutes; Carbs needed has no card or alert while a pre-bolus is pending, as before. In the order of urgency a suggestion comes before a pre-bolus: the pre-bolus's line says all its card does, and Deliver needs no tap to reach. The cost: the X that ends the pre-bolus is then a tap away.
- 2026-12-28 Connor, asked by the coordinator whether Finish should take off the below-target part of suggestions delivered during a pre-bolus (#399): "Take it off. Finish subtracts it like the pre-bolus; one more build, review and suite". Then, shown Finish's compare step and recap with a line Suggested, "below target", under Pre-bolus, and told that the watch adds the two on its one row: "Approve the line", and "Approved" to the coordinator. The rule is in [ADR 399](../adr/adr-399-pre-bolus-target.md), point 6.
- 2026-12-29 Connor, on On board (#409): "make 'on board' section tappable to split between total acting insulin and the bolus/basal split. Tap animates nicely, sliding the two settings apart and moving the COB number lower."
- 2026-12-29 The design's own calls, not Connor's (#409), for him to overrule from the pictures: Now opens with it closed, and it stays as he left it across tabs; a bolus going out changes nothing about it; with the two not known it takes no tap; the whole block is the button, with no chevron; the screen reader's words; the room it keeps while closed, so that the chart stays.
- 2026-12-29 Connor, relayed by the coordinator, shown the first motion's frames, where the total had faded into bolus before basal came (#409): "no top should transition while bottom slides/fades in." Then: "top should not go empty at all". The roll in place of a fade is the design's own way to do it.
- 2026-12-29 Connor, relayed by the coordinator, after trying the tap on the phone as built (#409): "it's already built i'm just saying I'm satisfied with it". Then, of this and Describe meal: "yes ffs they're locked." That locks the closed state and the motion. None of the design's own calls above has been overruled.
- 2026-12-29 Connor, on his phone with the lowest point beside the reading (#421): "the forecast lines be looking mad silly dog", then "the issue is the little dotted segments point in weird ways and are curved kinda silly." The line was drawn from whole mg/dL, so a gentle slope was small stairs. It is now drawn from the forecast's exact values; every figure in words is rounded as before.
- 2026-12-29 The design's own calls, not Connor's (#421), for him to overrule from the pictures: the line pointing at Lowest keeps its slant and stops 2.5 dp short of a dot; it meets the words where the chart's edge moves them, and where they reach well back under the place, as at 6h with large text, it is a short upright mark over them; the first dash starts at the 30-minute dot. The two blue dots, the pump's 15 and 30 minutes, stay however close they are to the reading. Pictures: `forecast_*` in `harmonic-ui/src/test/snapshots/roborazzi/ForecastOnNowPictureTests`.
- 2026-12-29 Connor, shown a cropped before and after of `forecast_3h_lowestBetweenDots` (#421): "yep looks good lock and build please". That locks the forecast's line and the slanted pointer at Lowest.
- 2026-12-29 (#419) Connor, on a third button: "Add Meal to Now", and "move meal next to bolus, log carbs goes on the right. otherwise good." Bolus, Meal, Log carbs, only while SparkyFitness is set up and the two shipped buttons read Bolus and Log carbs with nothing over them. [meal.md](meal.md) has it.
- 2026-12-29 (#427) Log carbs counts candy while SparkyFitness is set up: his candies and Grams as choices, the grams on the Log button, and Find a food over Meal. Without it, it is as shipped. [candy.md](candy.md) has it.
