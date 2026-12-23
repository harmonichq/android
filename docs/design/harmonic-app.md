# Harmonic phone app — design lock
Status: locked 2026-12-16 (Connor approved the screens one at a time, then delegated the remaining details)
Embodiment: shipped (revise) — the ControlX2 fork is the base; Harmonic's web screens are rebuilt natively
Stack: Kotlin and Jetpack Compose, Material 3 components in Harmonic's colours and Inter; new screens in their own module
Frames: 360 x 780 dp (Samsung S22), dark theme. The pictures are the dark theme; there is no light theme yet.

## Navigation
- Now — live glucose and pump state; the start destination.
- Day — one day.
- Insights — tuning, with the setting suggestions; patterns; and changes (the website's Queue and Changes) (amended 2026-12-22, #218: [tuning.md](tuning.md); 2026-12-23: [tuning-rounds.md](tuning-rounds.md)).
- Overview — 14, 30 and 90 days.
- Devices — the sensor and the pump, each with its state and pairing; the pump's details (#139; was Pump, pump status and pairing).
- Settings — not a tab; an icon in the top app bar.

## Screens
- Now — owns: live glucose (amended 2026-12-20, #124: from the pump, the sensor or Dexcom Share; tapping the reading opens the Devices tab, amended 2026-12-20, #139), insulin on board, the last bolus, the basal rate, starting and canceling a bolus, logging carbs, a running round (amended 2026-12-22, #218: [tuning.md](tuning.md)). Not here: pump details and other pump control, which live on Devices; a badge on the Devices tab says something needs him (#139).
- Day — owns: one day's glucose, insulin and carbs, and the Lows and Rises prompts. Not here: logging carbs, which lives on Now.
- Insights — owns: Tuning, with each setting's day and a page for each setting, and ranked patterns (amended 2026-12-22, #218: [tuning.md](tuning.md); 2026-12-23: [tuning-rounds.md](tuning-rounds.md), then #283: [tuning-by-time.md](tuning-by-time.md), which wins; was one ranked list of both), snoozed items, the change being watched, previous changes.
  - Amended 2026-12-23: two tabs at its top, Patterns and Tuning, changed by a tap. The watched change and previous changes are on Tuning, and each tab ends with its own snoozed items. [tuning.md](tuning.md), "Two tabs on Insights".
- Overview — owns: the 14, 30 and 90 day numbers. Nothing to act on.
- Devices — owns (#139; was Pump): where the reading came from; the sensor's link, session and pairing; the pump's alerts, insulin left, battery, Control-IQ, site and cartridge, active profile, connection and pairing. See Devices below. Read only for the pump: Connor's pump is a t:slim X2, and the app offers it remote bolus and nothing else (`sections/Actions.kt:218`). Not here: bolus, which lives on Now.
- Settings — owns: app settings, accounts, glossary.
- Glucose — deleted (#139). Its Current source and Sensor rows are on Devices, pairing and forgetting a sensor start there, and the Dexcom sign-in is on Settings → Dexcom Share. (Was #124: opened from Settings and from the reading on Now.)
- Pair sensor — opened from Devices, the Sensor section's Connection row (#139; was Glucose, #124), Pair pump's sibling. Owns: finding a new sensor by its applicator code and signing on to it.
- Dexcom Share — opened from Settings, its first row (moved back 2026-12-20, #139; from Glucose under #124; was Dexcom, opened from Settings). Owns: signing in to and out of Dexcom, the signed-in account and Share's own newest reading's age.
- Tandem Source — opened from Settings (its page is described below). Owns: signing in to and out of Tandem Source, turning uploads on and off, the last upload's time and why the newest one failed.

- Bolus — a panel that slides up over Now, in two steps. Owns: working out and delivering a bolus. Its title and its button name the job.
- Log carbs — a panel that slides up over Now. Owns: recording carbs eaten without a bolus. Its title and its button name the job.

## Bans
- No microcopy: the title, the fields and the button say what a screen does. No sentence explains it, reassures, or says what it will not do.

## Android rules this app follows
Read 2026-12-16 from developer.android.com. Lines marked (ours) are our reading, not a stated rule.
- Three to five equal destinations in a bottom navigation bar; a navigation rail on wide windows. (layout-and-nav-patterns)
- Settings sits in secondary navigation, named "Settings". (patterns/settings)
- One floating action button at a time, for the single most important action. (layout-and-nav-patterns, components/fab)
- A fixed start destination: Now is the last screen before Back leaves the app. Each tab keeps its place. (navigation/principles, multi-back-stacks)
- Predictive back supported; no touch target or drag under the system gesture areas. (patterns/predictive-back)
- Content draws edge to edge behind transparent system bars. (foundations/system-bars)
- Touch targets at least 48 dp; text in sp, body at least 12 sp; contrast 4.5:1 for text, 3:1 for the rest; no action reachable by gesture alone; colour never the only signal. (foundations/accessibility)
- The pump connection runs as a connectedDevice foreground service with a notification that cannot be dismissed. (fgs/service-types) It makes no sound. (ours)
- A bolus being delivered is a Live Update: it has a start and an end, the user began it, and it is worth watching. (ours, from live-update's criteria)
- Dark theme only for now; a light theme has not been designed. Glucose colours stay fixed and are never shifted toward the wallpaper. (ours)

## Motion
Amended 2026-12-17 (#59). Each move says where he went.
- Opening a page from another (a tab's page such as the watched change, Previous, Snoozed or the Day chart; Settings and its pages, Dexcom Share included; Pair sensor, Before you pair and Pair pump, from Devices) slides it in from the right over the page it opens from, which drifts a little to the left. Back slides it out to the right the same way, and predictive back follows his finger.
- Switching tabs is quieter: the new tab fades in and grows slightly into place while the old one fades out. Nothing slides.
- The move is read from the two pages, not from how the app got there: two different tabs are a switch; anything else drills in, or back out to a shallower page.
- Panels that slide up over Now and Day (Bolus, Log carbs, Lows and Rises) keep their own motion.
- The cross-fade between every page is gone.

## Not confirmed
- m3.material.io could not be read. Still to check there: when to use a bottom sheet, a dialog or a full screen, and navigation label rules.
- (#137) The notification chart's Android and One UI facts, none checked on a phone; the build checks each on the S22 (One UI, Android 16) or an emulator and records what it found:
  - a channel of default importance with no sound, vibration or lights does not buzz, peek (heads-up) or light the screen on its first post or on updates, and Garmin Connect does not forward it to the watch (priority stays below HIGH, local only); Emulator (API 37, Google Play image): the channel was made at importance 3 with no sound, vibration, lights or badge, and every post went out silent and alert-once; a peek was not caught on screen, and Garmin Connect is phone only.
  - where One UI places it in the shade, whether it shows expanded there, and whether it shows on the lock screen by default and can be expanded there; Emulator (API 37, Google Play image): first in the shade under the quick settings, already expanded there; on the lock screen it shows collapsed ("140 ↗ • 3m", "Pump not connected") with Android's expand button, and expanding it there was not tried. One UI's placement is phone only.
  - the card follows the phone's theme (amended 2026-12-21): Android's own card, light or dark, with the notification's Dexcom colours on it (see Colour, under the notification's section), picked by Android from the theme the card is drawn in (Android 12 and later; before that, by the theme when it is posted, and posted again when the theme changes). Emulator (API 37, Google Play image), 2026-12-21: switching the phone between dark and light switched the chart, the number and the words in the shade and on the lock screen without the notification being posted again, in every state (in range, high, low, Old, No reading, never connected). Phone: whether One UI's card follows the theme the same way.
  - the header's age is shown, in collapsed and expanded, and in what words ("3m" on AOSP; One UI may differ); Emulator (API 37, Google Play image): shown as "3m" ("20m" for an Old reading) beside "Harmonic", collapsed and expanded; with no reading there is no age.
  - the content width One UI gives an expanded custom view (304 dp assumed) and that the 256 dp limit holds; Emulator (API 37, Google Play image): about 291 dp of content width, so the 304 dp chart is scaled slightly to fit; the expanded card measured 234 to 236 dp tall, inside the 256 dp limit.
  - the collapsed card's colours and height: since 2026-12-21 the collapsed card is the app's own view (number, arrow and a sparkline), so its colours are not stripped and Old and No reading show collapsed in their colours again; before that the standard template's colour spans were stripped on the emulator (API 37). Emulator (API 37, Google Play image), 2026-12-21: Android gives the collapsed row 72 dp, of which the app's view gets 48 dp; nothing is cut off at the default font size. That run found one defect, fixed: the chip's padding made a high or low number 4 dp taller and cut "Pump not connected" under it to 10 of its 13 dp. At larger font sizes the warning words yield in the collapsed card (still shown expanded) and the number grows only so far. A second defect showed at font size 2.0, also fixed: expanded, "Pump not connected" took the row and left "2" of 250; now the expanded number always shows whole, On board or the warning takes the space left beside it (the warning wraps to two lines), and each grows only so far. Pictured at the default size, 1.3 and 2.0.
  - an Inter `@font` in the RemoteViews layout is honoured, or the system font is used; Emulator (API 37, Google Play image): honoured in the expanded view; the arrow is a text glyph from a fallback font, not an emoji.
  - the pictures each post carries are accepted without being scaled or refused, and how long drawing and posting take; since 2026-12-21 each post carries four (the chart and the sparkline, each for a light and a dark card). Emulator (API 37, Google Play image), 2026-12-21: accepted without scaling: 2,256,240 bytes for all four at 2.625x (charts 798 × 305 px, inside the 840 × 835 px limits read; sparklines 368 × 105 px), drawn in a median 1.86 ms for all four (1,307,648 bytes and 1.16 ms at 2x); Android's size limits read 2,000,000 bytes (warn) and 5,000,000 (strip), and no warning or strip was logged; a new reading showed 113 to 123 ms after it arrived.
  - whether Android 14+ lets him swipe this ongoing foreground-service notification away. Emulator (API 37, Google Play image): can be swiped; it posts again at once (284 ms after the swipe began, 2026-12-21).
- (#124) Whether a person still has the applicator code for a sensor already worn when its pairing is lost ("Couldn't connect"), since Pair sensor asks for it. To check before the build (piece 6).

## Amendments
- 2026-12-16 Connor, on the five tabs, what each owns, and Settings behind an icon: "Yeah, that all seems reasonable. Please just make sure you're familiarizing yourself with Android's design philosophies as you recommend these things."
- 2026-12-16 Connor, on Bolus and Log carbs as two separate actions: "Yeah.That's fine. I think while you're on that screen it just needs to be clear, like that you're logging carbs or calculating carbs for a bolus. [...] But again avoid microcopy".
- 2026-12-16 Connor, on where Bolus and Log carbs sit on Now: "Side by side", above the tab bar. Picture: `mockups/now/p1-actions.png`, left.
- 2026-12-16 Connor, on the look: "keep the websites look [...] we match the design language of each platform we build for. But we maintain design cohesion through colors, icons, etc." The phone is flat, in Android's language, with Harmonic's colours, icons and words. The watch's lit buttons, glow and coloured top stay on the watch. Picture: `mockups/now/p2-look.png`, left.
- 2026-12-16 Connor, on pump details on Now: "we'd only [...] go to the pump screen for" them. Now shows no insulin left, battery or Control-IQ. When there is an alert, a low battery or a low cartridge, the Pump tab carries an exclamation badge. Picture: `mockups/now/p3-pump.png`, right, plus the badge.
- 2026-12-16 Connor, first Bolus screen rejected: "the visual hierarchy of that page is junk". Picture: `mockups/now/p4-bolus.png`.
- 2026-12-16 Connor, on Bolus: "carbs and dose can carry the same weight". Two screens. First: enter carbs and blood sugar (filled in, and he can change it, which changes the correction) and see the calculated bolus. Next: "a bolus recap with like the calculation", then Deliver.
- 2026-12-16 Connor, on the full-screen Bolus: "I don't necessarily love that you've made this all full screen and all the controls are like pinned to the bottom". Picture: `mockups/now/p6-bolus.png`. The two-step flow was not objected to.
- 2026-12-16 Connor, on Bolus as a panel that slides up over Now: "Do it." Step one: carbs, blood sugar (filled in, editable), the dose labelled Bolus, Next. Step two: the recap, carbs plus correction minus on board, the dose with − and +, Deliver. A tap outside does not close it; swiping down or Back does. Picture: `mockups/now/p7-panel.png`, with the label from `p8-carbs.png`.
- 2026-12-16 Connor, Log carbs as a panel: "I like it". Teal, type the carbs, tap Log, logged at the current time. Picture: `mockups/now/p8-carbs.png`, right.
- 2026-12-16 Connor, after Deliver on the phone: "I like it". The panel shrinks to the units and "Sent to pump" and closes by itself; on Now, Bolus becomes a red Cancel bolus and the last-bolus cell reads "Bolus sent" while it runs. No progress count: the pump reports only requesting, delivering or finished. Picture: `mockups/now/p9-sent.png`. (Amended 2026-12-22, #238: the cell is gone, and the last bolus is a labelled dot under the chart. Cancel bolus is red on dark red, not filled. The bolus going out has a card, its dose and "Delivering" over a moving bar: [now.md](now.md).)
- 2026-12-16 Connor, on dashes with "No reading" on the phone: "we're back to the dash dash no reading not being coherent design language". No dashes on the phone; amber "No reading" takes the number's place, as on the watch's Actions and glance.
- 2026-12-16 Connor, no reading on the phone, replacing the line above: "Amber dashes on both". Two amber dashes where the number goes, amber "No reading" under them. Picture: `mockups/now/p12-amber.png`, left.
- 2026-12-16, pump not connected on Now, shown and not commented on: "Pump not connected" replaces the insulin row, Bolus is dark and cannot be tapped, Log carbs still works, the Pump tab has its badge. Picture: `mockups/now/p10-states.png`, right.
- 2026-12-16 Connor, on keeping Day, Queue and Overview as the website locked them: "I'd be cool with a redesign. Like a light pass". Same content, Now's look. The website's Day for comparison: `mockups/now/web-day.png`.
- 2026-12-16 Connor, light pass on Day: "I like it". Chart first, then Lows and Rises, Insulin as a card, then the day's list. No key above the chart, no percentages beside the insulin amounts, no basal scale numbers. Sensor gaps, the pattern mark, sleep, suspends and the count on the tab stay. Picture: `mockups/now/d1-day.png`, right.
- 2026-12-16 Connor, on the Day chart: "have a way to full screen the chart and it includes the key"; upright, not sideways; "you also get the event log along with it", without the insulin stats and the Lows row; "the event log scrolls independently of the chart". Picture: `mockups/now/d2-full.png`.
- 2026-12-16 Connor, the Day chart opened up: "I like it". A button in the chart's corner opens it; chart and key stay put, the log scrolls under them; X or Back closes it. Picture: `mockups/now/d2-full.png`, right.
- 2026-12-16 Connor, light pass on Queue with Changes folded in: "I like it". The watched change is a card at the top (setting, old to new, day n of 14), gone when nothing is watched; suggestions follow in rank order, the first open (amended 2026-12-22, #218: setting suggestions sit inside the Tuning section, and the ranked list under it, titled Patterns, holds only patterns: [tuning.md](tuning.md)); previous changes and snoozed at the bottom of the list. Glossary words kept. Picture: `mockups/now/u1-queue.png`, right.
- 2026-12-16 Connor, an open setting suggestion and the watched change: "I like them". The change shows In range, Below 70, Above 180 and Mean; GMI and the reading count are left out. Done still means he made the change on the pump; it changes nothing itself. Picture: `mockups/now/u2-open.png`.
- 2026-12-16 Connor, on the name Queue: "let's go with insights in the light bulb". The tab and its title are Insights, with a light bulb icon. Pictures drawn earlier may still say Queue. Picture: `mockups/now/n1-name.png`, left.
- 2026-12-16 Connor, light pass on Overview: "I like it". In range leads with its bar and ranges in one card; Mean, GMI and CV; no separate Below 70 and Above 180; no key or meal bars on the glucose profile. Basal estimate, Meal size, Insulin summary and Bolus review follow in the same cards. Picture: `mockups/now/o1-overview.png`, right.
- 2026-12-16, correction to the approved structure: Pump was listed with stop and resume insulin, temp rate, profile changes, cartridge and limits. ControlX2 turns those off for the t:slim X2 (`Actions.kt:218`, `ProfileActions.kt:217`, `CGMActions.kt:185`, `CartridgeActionsMenuScreen.kt:54`, `Notifications.kt:174`). To be told to Connor with the first Pump picture.
- 2026-12-16 Connor, reopening Overview: the three numbers are "not centered", and "I don't like that you dropped percentages from the in-range view". % signs go back on the ranges and the numbers are centered. Below 70 and Above 180 under discussion. Picture: `mockups/now/o2-overview.png`.
- 2026-12-16 Connor, Below 70 and Above 180 on Overview: "bring them back but put them on the bottom not on the top". Mean, GMI and CV first, then Below 70 and Above 180, all centered with their arrows. This replaces the earlier approval where they differ. Picture: `mockups/now/o3-overview.png`.
- 2026-12-16 Connor, Below 70 and Above 180 inside the In range block: "Ooh, that's good." In range with its bar, then Below 70 and Above 180 side by side with their arrows, each over the two ranges that add up to it; Mean, GMI and CV centered in their own card. This replaces the two lines above. Picture: `mockups/now/o4-overview.png`, right.
- 2026-12-16 Connor, the Pump page, after being told it cannot stop insulin, set temp rates or change profiles on his t:slim X2: "I like it". Read only: insulin left, battery, Control-IQ, site and cartridge, sensor, active profile, connection. An alert sits at the top and is cleared on the pump. Picture: `mockups/now/m1-pump.png`.
- 2026-12-16 Connor, Settings: "I like it". Opens from the gear over any tab, with Back. Dexcom, Watch and Tandem Source with their state, amber when one stops; Glossary; Send a problem report. No Nightscout, xDrip or debug settings, no token; the pump profile is on Pump. Picture: `mockups/now/s1-settings.png`.
- 2026-12-16 Connor, bolus trouble on the phone: "Yes, carry them over". Every bolus and carbs state locked in `garmin-pump/docs/design/watch-app.md` applies on the phone in the same panel, with the same words, buttons and closing behaviour: sending, not sent, no answer, checking, canceling, canceled, cancel with no answer, logging, logged, not logged. Picture of two: `mockups/now/p13-trouble.png`.
- 2026-12-16 Connor, the Lows panel on Day: "I like it". Tapping Lows or Rises slides up the Bolus-style panel, one question at a time ("1 of 2"): time and reading, small chart, Carbs with Yes, No, False low, and Not sure beneath. Yes opens the grams box and Next in place of Not sure. Rises have no False low. No swipe for Not sure; swipe down closes the panel. Picture: `mockups/now/d3-lows.png`.
- 2026-12-16 Connor, Overview's lower cards (Basal estimate, Climb by meal size, Insulin summary, Bolus review): "Yeah, these are fine. They're not my favorite, but it was fine. I like the data they give, I think. I can always come back to these." Accepted for now, NOT a liked look: keep the data, the presentation is open to revisit. Picture: `mockups/now/o5-lower.png`.
- 2026-12-16 Connor, the date picker on Day. He rejected the website's month grid: lows and rises counts and percentages "very busy", "ugly as a calendar. And hard to read like what is the date versus the percentage". Kept: "the continuous line of my blood glucose as a forever continuous line is sick." Percentage: "doesn't have to stay". Chosen, with my recommendation: "I think the week's view is good." Weeks stacked, one line running on from week to week, dates the only numbers, scroll up for older weeks, no month arrows, tap a day to open it. Picture: `mockups/now/d7-views.png`, A.
- 2026-12-16 Connor, Now when low and with an old reading: "I like them". Low: number, arrow, end of the line and its dot red. Old reading, up to 30 minutes: grey number and arrow, amber age, solid dot at the last reading, dotted trail to a hollow ring at now. Picture: `mockups/now/p14-low-old.png`. (Added 2026-12-22, #238: past 30 minutes Now shows amber dashes over "No reading · 34 min", and the line stops at the last reading: [now.md](now.md).)
- 2026-12-16 Connor, Pair pump: "Yep, that's good." Steps on the pump, six code boxes, connects after the last digit; "Code didn't work" clears the boxes; a 16-character code swaps to one long field. He asked for instructions to unpair and stop the Tandem app first (next entry). Picture: `mockups/now/m2-pair.png`.
- 2026-12-16 Connor, Before you pair: "Yes, that covers it". A page ahead of Pair pump: Stop the t:slim app (Open goes to its Android app settings, he taps Force stop), Unpair the pump (Open goes to Bluetooth settings), Unpair Device on the pump, Next directly under the steps. Picture: `mockups/now/m3-before.png`, left.
- 2026-12-16 Connor, the Dexcom page: "yep that's fine". Opened from Settings → Dexcom. Signed out: Username and Password, then Sign in. Signed in: a card with Account and Last reading ("3 min ago"), then Sign out. Password refused: amber "Wrong password" above the boxes, the username kept, the password emptied and its box highlighted. Settings' Dexcom row reads the last reading's age, or "Not signed in". Picture: `mockups/now/dx1-dexcom.png`.
- 2026-12-16 Connor, the Dexcom page's other two refusals: "Yeah, whatever." A locked account reads "Account locked"; any other refused sign-in reads "Sign-in refused". Both amber, in the place of "Wrong password", on the page and on Settings' Dexcom row.
- 2026-12-17 Connor, after first using the app: "clicking pump not connected should send me to the pump screen to connect the pump". Tapping "Pump not connected" on Now opens the Pump tab. The row looks as before. This adds to the 2026-12-16 not-connected entry. (Amended 2026-12-22, #238: the words stand beside the reading, in On board's place; there is no row: [now.md](now.md).)
- 2026-12-17 Connor, on the Bolus recap: "yes, make the recap add up". Carbs plus correction minus On board is the dose, exactly as shown. On board is only the insulin on board the calculator took off: all of it when the correction went in, as much as the correction when what is on board covers it, never the pump's whole insulin on board. Every line is rounded down as the dose is. All of it is ControlX2's calculator's answer, never worked out again in Harmonic. This replaces the recap's "lines need not add up" of the 2026-12-16 Bolus panel entry; Now's On board cell still prints what the pump reports. Pictures: `mockups/now/p7-panel.png`, right, and the picture test `bolus_recapOnBoardCovers`.
- 2026-12-17 Connor, on insulin amounts: "insulin amounts are two decimal places, not 1". Every insulin amount the phone shows, steps and delivers is in hundredths of a unit: the Bolus panel's dose, − and + (0.01 U a tap), the recap's lines, On board, the last bolus, the bolus in progress and what a canceled bolus delivered. The t:slim X2 delivers in 0.01 U steps from 0.05 U, as ControlX2's own Bolus window does, so a dose under 0.05 U offers no Next and − stops at 0.05 U. The Pump tab's basal already shows hundredths; Insulin left is the pump's whole units. The watch's messages carry hundredths under version 2. Pictures: every Now and Bolus picture above, redrawn.
- 2026-12-17 Connor, on insulin amounts, carried to Day: "insulin amounts are two decimal places, not 1". Day prints every insulin amount in hundredths too: the Insulin card's total and its Basal, Meal, Correction and Control-IQ parts (62.40 U, 29.40), and the day's list. Counts, carbs and glucose stay as drawn. Pictures: `mockups/now/d1-day.png`, right, and `d2-full.png`, redrawn. (Amended 2026-12-23, #297: what Basal and Control-IQ count, and Basal is labelled "Set basal".)
- 2026-12-17, Connor's "insulin amounts are two decimal places, not 1" applied to Overview, settled by the coordinator: every insulin amount on Overview's lower cards prints in hundredths of a unit: Average daily insulin, Basal and Bolus on Insulin summary, and every line of Bolus review. Average daily boluses and their Manual and Control-IQ lines are counts and keep one decimal; Average daily carbs stays whole grams. Picture: `mockups/now/o5-lower.png`, redrawn.
- 2026-12-17 Connor, on insulin amounts, applied to Insights: "insulin amounts are two decimal places, not 1". Every insulin amount Insights shows is in hundredths of a unit: a basal suggestion's programmed and suggested rates, its Estimate and Range, and the watched change's old and new rates (for example 1.80 → 1.44 U/h). The programmed and suggested rates are served at the pump's own precision and are printed exactly; the Estimate and Range are the engine's estimate, printed to hundredths. A carb ratio is grams per unit, not an insulin amount, and keeps the one decimal the pump stores. `u1-queue.png` and `u2-open.png` already show hundredths, so neither is redrawn.
- 2026-12-17 Connor, on Insights' previous changes, snoozed and snoozing, drawn for him as a proposal: "keep it rolling", relayed by the coordinator; he will judge it on his phone. The list ends with a card of two rows, Previous and Snoozed, each with its count and each shown only when it has something. Previous lists every earlier Trial, newest first: setting and block, old → new and the date, and the engine's result (Better, Unclear, Worse) on the right. Snoozed lists each snoozed suggestion with "Until" its date and Restore. Swiping a suggestion's row or open card left over an amber Snooze snoozes it, and a bar above the tab bar reads "Snoozed until" its date with Undo; a screen reader offers Snooze as an action on the row. Picture: `mockups/now/u3-more.png`.
- 2026-12-17 Connor, the Tandem Source page: "yes, merge the Tandem Source page". Locked as drawn: signed out, signed in with the Uploads switch and Last upload, an upload that failed, and a refused password, with the words and Settings row in the Tandem Source page section below. The Uploads switch row is approved with it. Picture: `mockups/now/ts1-tandem-source.png`.
- 2026-12-17 Connor, on the mark a screen shows while the engine works out its answers, drawn for him as a proposal: "yeah the loading screen is fine". Overview, Day and Insights only; Now and Pump read the pump and never show it. With no answers yet while the engine works them out, the page shows a turning ring in place of its content, then "Working out" and the screen's name, then "The first answers on a phone can take a few minutes. They stay here after that." in grey. With older answers on screen while new ones are worked out, a small turning ring and a grey "Updating" sit in the title bar beside Settings, and go when the new answers land. On Overview the window switch stays above the ring. While the engine works, this replaces "the window switch over three empty cards, with no spinner and no words" in the 2026-12-17 details below, and Day's and Insights' bare title bar; with no answers and nothing being worked out (an empty store), the page stays as those describe. Picture: `mockups/now/w1-working.png`; picture tests `overview_waiting`, `overview_updating`, `day_waiting`, `day_updating`, `insights_noAnswersYet` and `insights_updating`.
- 2026-12-17 Connor, on the working mark's words: "the text that says the first answers on a phone could take a few minutes, they stay here after that is super AI written … we don't need the microcopy there. Remember, no microcopy." And: "instead of working out day, it could just be like processing data, something like that, something really generic." With no answers yet, Overview, Day and Insights show the turning ring over "Processing data", the same words on all three, with no sentence under them. This replaces "Working out" and the screen's name, and the grey sentence, in the amendment above. Every picture test now fails on a sentence; only the glossary's definitions are sentences by design. Picture: `mockups/now/w1-working.png`, redrawn from the built pictures.
- 2026-12-17 Connor, the structure of suggested boluses (#53 pieces 4 and 5), answered one question at a time: a suggestion buzzes once ("Buzz once"), through a phone notification Garmin Connect mirrors to the watch ("I think phone notification is probably the simplest"; "Notifications include buttons"); Dismiss hides it until oref0 stops suggesting ("I'll take your recommendation"); none while Control-IQ's Sleep is on ("Yes, off at night. I think we just let [...] control IQ handle nighttime [...] I'd want to be awake and answering these things. I don't want to go automated yet"; "yes, just key off control-iq sleep"); every dose takes a tap. Then the whole structure: "yes". Picture: `mockups/now/sg1-suggested.png`, whose watch page was later dropped.
- 2026-12-17 Connor, on why a suggestion is made: "Yes, I'd like to see the [why] on the screen", then "I wanna see it always when looking at a suggested bolus, not having to tap something". The tap-to-open panel (`mockups/now/sg2-why.png`) is dropped; Now's chart runs on into oref0's forecast, and the card and the notification carry Heading to and Still needed. Picture: `mockups/now/sg3-always.png`: "Yes". (Since 2026-12-21 the card's figures are Lowest and Still needed and open the Forecast page, and Forecast on chart, off until he turns it on, draws Harmonic's forecast: #166, #177, [oref0-on-now.md](oref0-on-now.md).)
- 2026-12-17 Connor, the whole set (Now, the notification, Day, Settings, the Suggested boluses page): "Yeah, looks good", when asked whether it is locked. Locked as the section below. Picture: `mockups/now/sg4-final.png`, drawn by `mockups/suggest.py`.
- 2026-12-17 Connor, after the build found that oref0's eventual BG is the end of none of its forecasts for most suggestions (399 of 625 over 7 days): "No, don't mess with now. I'm not trying to see a forecasted line." Now's chart stays as it shipped: no forecast, no ring, no hour past the reading. The card keeps Heading to and Still needed. `sg4-final.png` still shows the forecast and is not redrawn; this line overrides it. (Still so unless he turns on Forecast on chart: #166, [oref0-on-now.md](oref0-on-now.md).)
- 2026-12-17 Connor, pre-bolus to target (#54), answered one question at a time over drawings: Start is a switch in the Bolus panel ("A, switch in panel"); the low target is a setting with a per-bolus override ("Default to a setting, default that setting to 80, and let the user override per bolus. Do not remember the override."); while pending, Bolus reads Finish under a tinted card and a mark on Now's chart ("I like that there's a [...] pre-bolus [...] indicator above it. Yes. Yes."), after he said the first try "fucked with the typography"; it lapses untouched after "30 minutes"; suggestions pause while one is pending ("Yes, pause them"); at Finish the total matches no pre-bolus ("I'll still get the same amount of final insulin at the end of it, whether I pre-bolused or not"), so the part below target is taken off only where the calculator did not already take it off ("Yeah, dude."); Day lists it with its minutes ("yep"). The whole set: "locked". Pictures: `mockups/now/pb7-final.png`, drawn by `mockups/prebolus.py`; the rounds are `pb1` to `pb6`. This adds "a pre-bolus is pending" to the Suggested boluses section's None while.
- 2026-12-17 Connor, on two things the pre-bolus lock left open, asked at the build: "Go for it." The Settings row Pre-bolus target opens its own page, shaped like Suggested boluses with one row, Pre-bolus target, typed in mg/dL; a value from 70 to 180 is kept as he types, any other is not and the target stays as it was. The "Pre-bolus ended" bar stays 10 seconds; Undo brings back the same pre-bolus, its 30 minutes still counted from when it was first sent, and the bar offers no Undo once they are up. A Finish ends the pre-bolus when the pump takes it (Sent to pump); a Finish not sent leaves it pending. Picture tests: `settings_preBolusTarget`, `prebolus_ended`.
- 2026-12-18 (#117) Connor, on setting the dose: "I need to be able to type it, not increment with button pressed in .05 increments, that's crazy." Then "yep" to typing it on the first screen, and "yep" to the lock. The dose on the Bolus panel's first step is a box like Carbs and Blood sugar, labelled with the job (Bolus, Pre-bolus, Finish), typed on the decimal keyboard in hundredths of a unit, with Next beside it. It starts with the calculator's dose and follows it until he types; what he types is his amount until the panel is opened again, and a new quote for other carbs or another blood sugar does not change it. Next is offered whenever the amount is at least 0.05 U, with no carbs and a calculated 0.00 U included; a pre-bolus still needs a blood sugar and a Target. The recap adds a line, Adjusted: the typed amount less the calculator's, + or −, after On board (and after Pre-bolus for a Finish), so the lines add up to the dose sent. With nothing typed, or a typed amount equal to the calculator's, there is no Adjusted line. The recap's dose is read only: − and + are gone. No confirmation beyond the recap and Deliver; the pump's own max bolus is the limit. Pre-bolus and Finish work the same. This replaces "the dose with − and +" in the 2026-12-16 Bolus panel entry and in the Pre-bolus section, and "− and + (0.01 U a tap)" and "− stops at 0.05 U" in the 2026-12-17 insulin amounts entry. Pictures: every Bolus and Pre-bolus picture test, redrawn, and `bolus_recapAdjusted`.
- 2026-12-17 Connor, on Carbs needed (#97), relayed by the coordinator: "I almost feel like we could just throw that in right now", then, on a design round: "I don't even think I need to approve a lock on that, really." No round: Carbs needed reuses the suggested boluses' patterns exactly, with grams in place of units. The coordinator's instruction, and the details settled at the build, are the section Carbs needed below. Pictures: `mockups/now/cn1-structure.png` (the draft, drawn by `mockups/carbs.py`) and the picture tests `now_carbsNeeded`, `carbsNeeded_log`.
- 2026-12-17, the Insulin card's split of suggested boluses (#78), built from Day's patterns, the rows of three approved by the planning session: a day with a delivered suggestion gains a fifth part, Suggested, between Correction and Control-IQ, in Primary blue as its row in the day's list. Its units leave Correction, so the parts still add up to the total. A day with none keeps the four parts in one row, unchanged. Five do not fit one row at 360 dp, so with Suggested the key runs in rows of three: Basal, Meal, Correction; then Suggested, Control-IQ. Overview's Insulin summary and Bolus review are averages the engine serves and still count suggestions as Correction. Picture test: `day_suggestedInsulin`.
- 2026-12-17 (#100) Connor, relayed by the planning session: swiping between days on Day "stopped working". The phone's Day never had the swipe; the website's phone Day does (harmonichq/harmonic #619), and the phone now follows it. A horizontal swipe on Day's body, under the title, steps to the previous day with data (finger moving right) or the next (left). The body follows the finger, with the day it would step to drawn beside it, bare until that day is answered. (Amended 2026-12-23, #153: until then its body shows the ring over "Processing data", not a bare page.) A press becomes a swipe once it has moved 10 dp and more across than down, so one that moves down first scrolls and never steps, and a press that starts within 24 dp of either screen edge is left to the system's back gesture. A release past half the width steps, as does a flick faster than 500 dp/s. Anything shorter, or a cancel, eases back. Where no day with data lies that way the body moves against resistance and eases back. The title names the new day at once. The step crosses months by reading that month's navigator. Tests: `DayPageTest`'s swipe tests.
- 2026-12-17 (#101) Connor, relayed by the planning session: every date is US style, month first ("December 3", not "3rd December"). Day's title reads "Sun, May 25" and a question's time "Sat, May 24, 10:35 PM", the picker's first of a month "May 1"; Insights' dates "Oct 14" and "Snoozed until Dec 31"; Overview's range "May 11 to 25", or "Apr 27 to May 11" across months. Pictures: every picture with a date, redrawn.
- 2026-12-18 Connor, relayed by the planning session: "disable oref recommendation notifications during control-iq sleep, but still keep the notifications in the app". This replaces "none while Control-IQ's Sleep is on" in the 2026-12-17 structure above. While Sleep is on, oref0 still runs and a suggestion shows on Now as its card, with no notification, so nothing reaches the watch. A live one no longer ends when Sleep starts: its notification goes, and its card stays. If Sleep ends while it is live, the notification comes then and alerts once. Carbs needed is no longer paused by Sleep and notifies as usual.
- 2026-12-17 Connor, on navigation motion (#59): "I do not like that everything is just a fade in, fade out. For example, when you're drilling down, you should drill, like it should be a drill view." Drilling into a page slides it in from the right over its parent and Back slides it out; switching tabs uses a quieter fade; the cross-fade is gone everywhere. See Motion above.
- 2026-12-18 Connor, on Overview's Climb by meal size (#56), shown that the phone drew the website's older card (`o5-lower.png`: a 10–90% whisker and Peak at) while the website had replaced it on 2026-10-20 (harmonic ADR 602, "Yeah, that looks great") and the engine no longer serves those numbers: "Rebuild to match". Each size is its bounds over its meal count, then two lines on one shared mg/dL axis with a stronger line at 0: Climb in ink, then At 3 h in blue, each its median as a dot on a thin whisker capped at its 25th and 75th percentiles, a line of one meal its dot alone. The signed medians stand in one column after the plot; where At 3 h was read from fewer than the size's meals, "n of N meals" follows on the line beneath. The key reads Climb, At 3 h, 25–75%. Peak at, the 10–90% whisker and the Range bar are gone. Picture: the picture test `overview_basalAndMeals`, redrawn.
- 2026-12-18 Connor, on "the pump's calculator is the only dose math" (#116): "Revoke this ban." Harmonic may work out a dose of its own beside ControlX2's calculator, for example one that counts carbs on board. This lifts "All of it is ControlX2's calculator's answer, never worked out again in Harmonic" in the 2026-12-17 Bolus recap entry as a ban on any other dose. The calculator's answer is still what the recap shows and adds up to today. Any dose of Harmonic's own, and where it shows, needs its own locked design first.
- 2026-12-18 (#123) Connor, the structure of the Bolus compare, answered one question at a time: oref0's insulin on board as well, "essentially this would be like an O ref section versus a pump section and I could kinda be able to audit what's happening there"; "I'd wanna see it while typing the dose", then entry, then "a recap letting me see all the recommendations, pump vs oref, then I can type my own insulin number"; "add a confirmation, we can always pull it back if it's too much"; "today's recap, there's no reason to change it"; "Those four rows"; "Ask oref0 fresh"; "Keep it" (oref0's answer with each bolus). The Bolus panel has three steps: entry, compare, confirm. This replaces "in two steps" in Screens. The dose box leaves the first step for the compare step; this replaces "The dose on the Bolus panel's first step is a box like Carbs and Blood sugar [...] with Next beside it" in the 2026-12-18 (#117) entry. Its "Next is offered whenever the amount is at least 0.05 U" moves with the box to the compare step; its "a pre-bolus still needs a blood sugar and a Target" stays on the entry step's Next. Its other rules for the box stand. A confirm step, today's recap and Deliver, follows the compare step. oref0's own insulin and carbs on board show on the compare step; this lifts them from the Suggested boluses section's Not shown, for that step only. See Bolus compare below.
- 2026-12-20 (#123) Connor, the compare step's layout, over three drawings: "A, one table". Picture: `mockups/now/bc1-layout.png`, A.
- 2026-12-20 (#123) Connor, the oref0 column while it works and when it cannot answer, on my recommendation of a ring in each cell and the error under the table: "whatever you recommend". Next stays offered in both. Picture: `mockups/now/bc2-states.png`, Waiting A and Error B.
- 2026-12-20 (#123) Connor, Pre-bolus and Finish on the three steps, the pre-bolus's blood sugar row reading its own target and its Carbs 0 g: "Yes, as drawn". Picture: `mockups/now/bc3-prebolus.png`.
- 2026-12-20 (#123) Connor, the whole set (entry, compare, a typed dose, confirm, oref0 waiting and error, Pre-bolus and Finish) and the section below: "locked". Picture: `mockups/now/bc4-final.png`, drawn by `mockups/compare.py`.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority for #124 ("you have design decision and merge authority"), on the structure of the glucose sources screens: "Structure approved, with the changes below." Settings' Dexcom row becomes Glucose; Glucose, Sensor and Pair sensor are new pages; the Dexcom page is renamed Dexcom Share and opens from Glucose, its "Last reading" Share's own newest reading again (this ends ADR 124's "until the screens that show the source exist"); "Current source" is its own row; the reading on Now opens Glucose in every state, with no source label on Now. Key import is "PASTE ONLY. No scanner, no camera, no new dependency." "Sensor not found" after two of the sensor's five-minute wakes, about 11 minutes. This replaces "Dexcom — opened from Settings" in Screens, the s1 entry's Dexcom row and the dx1 entry's "Settings' Dexcom row reads the last reading's age, or Not signed in": that row's words move to the Dexcom Share row on Glucose. See Glucose sources below.
- 2026-12-20 (#124) the coordinator, on the direction for the glucose sources screens, after Connor saw the three and the critique and left the choice to the coordinator ("I don't care actually"): A, rows, sibling-exact with Dexcom Share and Tandem Source. B and C are dropped. The critique's fixes to every direction were confirmed: Current source reads amber "None" with no reading, never a source that the order does not use; Try again is drawn; the keypad is digits only; the bans name a real code.
- 2026-12-20 (#124) Connor, relayed by the coordinator, on importing the G7 keys: "I want the same legal distancing, but without the shitty user experience". The keys are added to the app when it is built on a developer's Mac and are never committed (issue 124, "The G7 keys are added at build time, not committed"); nothing is imported. A build made without them (every CI build and published APK) has no direct link: Glucose's Sensor row reads grey "No keys" and Pair sensor and Forget sensor are not offered (the design worker's choice, put to the coordinator, over an amber line under a Pair sensor that cannot work). This replaces the key import in the structure entry above ("PASTE ONLY"): Keys, Paste, Remove keys, Imported, Not imported and "Not an xDrip G7 code" are gone, and a refused key folds into "Couldn't pair". With the import gone the Sensor page held only what Glucose's Sensor row already says plus Pair sensor and Forget sensor, so it folds into Glucose (the design worker's choice under the deletion test, put to the coordinator): Pair sensor is three taps from any tab. Pictures: `mockups/now/gs2-*.png`.

- 2026-12-20 (#124) the coordinator, on the cold critique of the composed glucose sources screens: a failed or stopped pairing leaves the earlier sensor as it was, and "Code didn't work" and "Couldn't pair" are Pair sensor's words only, never Glucose's Sensor row; every amber end on Pair sensor keeps the typed code with Try again (an old sensor nearby can refuse a correct code); "Code didn't work" means the search ended, a sensor was found, and none accepted the code; Glucose's Pump row opens Pump; Current source reads amber "No reading", and "None" is dropped; the lone step loses its number. A paired sensor that later refuses the sign-on reads amber "Couldn't connect", Pair pump's word (the design worker's choice, put to the coordinator). This replaces the direction entry's amber "None" for Current source. Pictures: `mockups/now/gs2-*.png`.
- 2026-12-20 (#124) the coordinator, on the confirming critique: "Couldn't connect" means the paired sensor answered and refused sign-on (a refused key cannot be told apart, per piece 4a, and shows as a pairing that never completes); the Bluetooth ends keep Turn on or Open settings as their one button and pairing resumes by itself with the kept code; Glucose's Pump row does exactly what Now's "Pump not connected" does; the kept code outlines its last box. Then: "locked", for every screen in Glucose sources (Settings' Glucose row, Now's reading, Glucose, Pair sensor, Dexcom Share), given by the coordinator under Connor's delegation ("you have design decision and merge authority") and his "I don't care actually" on direction, not by Connor himself.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on reading the earlier sensor during a pairing: while a pairing runs, the earlier sensor stays paired but is not read; the pump and Dexcom Share still feed glucose. It is read again once the pairing ends, whatever the result. Replaces "keeps being read" on Pair sensor and "paired and read" in Served vocabulary.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the 4b plan review: "Couldn't pair" means the pairing could not be completed for a reason other than the code or no sensor found: the bond was declined, failed or never completed, the sign-on stalled, the scan could not start, or the pairing could not be saved. No new word on screen. Replaces the narrower meaning on Pair sensor, in the Glossary and in Served vocabulary.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the 4c plan review: "Couldn't connect" on the Sensor row means the paired sensor was reached but could not be signed on to or gave no reading (pairing lost, sign-on refused, no reading before the search ended), or its saved key is gone. No new word on screen. Replaces "answered and refused the sign-on" on Glucose, in the Glossary and in Served vocabulary.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the 6a order: Dexcom Share is asked when the pump is late and no sensor can be asked (none paired, a pairing running, Bluetooth off or not allowed), and also after the paired sensor's last read missed, until a sensor read succeeds. Replaces "when the pump is late and no sensor is paired" in Glucose sources.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority: added the date to each line under Glucose sources' Approved screens (" — locked 2026-12-20" at the line's end), so each screen's line carries its lock. The lock is the coordinator's, as the paragraph above those lines says, not Connor's own "locked".
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the 6a code review: a wording correction, nothing visual. Glucose sources' first paragraph now says the sensor is read when the pump's reading is late or no pump is connected, as built; it said only "when the pump's reading is late".
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the 6b order: until the phone's sensor link has loaded, just after the app starts, Glucose's Sensor row shows no value and neither Pair sensor nor Forget sensor; when loading fails (a phone with no Bluetooth) that lasts for the whole process. Adds to "No loading state" on Glucose.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the 6b plan review: the Sensor row's age is the time of the last reading the paired sensor gave the phone, whether or not the store still holds it as the sensor's (the pump's copy of a reading replaces the sensor's); "None yet" there means a paired sensor that has given the phone no reading yet. No new word on screen. Replaces "the store's newest reading per source" for Sensor in Served vocabulary.
- 2026-12-20 (#124) the coordinator, under Connor's delegation of design and merge authority, on the fourth real pairing run: a sensor that answers a pairing's first sign-on as already bonded holds a bond another app made (on the real runs the sensor was in session with Dexcom's app on the phone, Connor said), and on those runs sent no data. Pairing removes that bond and goes back to "Looking for sensor" until the sensor's next appearance, under the same 11 minutes; once per sensor per pairing. "Couldn't pair" now also covers that bond not being removable, or the sensor reporting one again after its removal. No new stage, word or picture. Adds to "Couldn't pair" on Pair sensor, in the Glossary and in Served vocabulary. Re-pairing the paired sensor goes the same way, so a re-pairing that then fails or is stopped leaves it paired without its bond, and its next read ends "Couldn't connect". Amends "a pairing that fails or is stopped leaves it as it was" on Pair sensor.
- 2026-12-20 (#137) Connor, after he stopped using Dexcom's app: "I need a dexcom-style glucose chart in the perma-notification now." Then, to the coordinator: "the notification thing is all your calls". The structure, frames and lock below were drawn by the design worker. The coordinator ruled under that delegation on the two open questions and locked it; this is not Connor's own "locked". The two rulings: the standing notification moves to a new channel, silent (no sound, vibration, lights or badge) and of default importance, so it sits near the top and may show on the lock screen, with the old channel deleted; and the age is Android's own header time ("3m"), set to the reading's time. This amends the Connection notification line under Details settled (2026-12-16) for the age only: the other words still match Now. The shipped notification's pump title, "LOW"/"HIGH" and Battery, IOB and Cartridge text are replaced by Now's words. See Notification chart below. Pictures: `mockups/now/nc1-*.png`, drawn by `mockups/notification.py`.
- 2026-12-20 (#139) Connor, after pairing a G7 from the phone: "I feel like with pump and cgm now we've kind of lost the plot of the setting screen vs the 'pump' screen", then, to a Devices tab holding the pump and the sensor with Settings keeping preferences and accounts: "Yes, Devices tab". The Pump tab becomes Devices, in the same fifth place, with a pump-and-sensor icon. This replaces "Pump" in Navigation and Screens and every "Pump tab" or "Pump page" in the amendments above: the badge of p3 and p10; "opens the Pump tab" (2026-12-17); "Now and Pump read the pump" (2026-12-17, the working mark), which now reads Now and Devices; and "Success returns to Pump" (2026-12-16 details), which now returns to Devices.
- 2026-12-20 (#139) Connor, on round one (one card of Current source, Pump and Sensor over the pump's details, `mockups/now/dv1-devices.png`): "needs a better CGM/pump split". Replaced by two titled sections, Sensor and Pump, with every row in exactly one of them; Current source is a card of its own above both. The pump's "Sensor 6 days left" row moves to the Sensor section as Session (the coordinator's ruling), so "Pump's Sensor row, unchanged" in Glucose sources' Must survive no longer holds. Each section starts with a Connection row that opens that device's pairing. The Pump page's "Not connected" card and its Connection row (m1; the 2026-12-16 detail "Pump when not connected") become the Pump section's Connection. There is no Sensor page: Forget sensor is a text row in the Sensor section. The Glucose page is deleted, and the pump's reading age is no longer shown. Dexcom Share returns to Settings as its first row, reading what Glucose's Dexcom Share row read; this replaces the #124 move of the s1 and dx1 Dexcom row. Now's reading opens the Devices tab. Pair sensor closes to Devices. The pump's alerts sit at the top of the Pump section rather than the top of the page; this replaces "An alert sits at the top" in the m1 entry. Pictures: `mockups/now/dv2-sensor-first.png` and `dv2-pump-first.png`.
- 2026-12-20 (#139) Connor, choosing between the two orders: "Sensor first, locked". Sensor section first, then Pump. That also settles the tab's badge as drawn: a stopped sensor link shows in amber on Devices and puts no "!" on the tab. Locked as the Devices section below, with the states the build is checked against drawn after the lock (`dv2-states`, `dv2-more`, `dv2-settings`, `dv2-path`), and with the cold critique's fixes: each Connection row's spoken name carries its section. `dv2-pump-first.png` stays as the record of the choice and is not approved.
- 2026-12-20 Connor, on the compare step's oref0 column showing 0.00 U required beside the pump's 6.83 U for 45 g: oref0 should be given the carbs, "of course it should", and "it needs to be a hypothetical though, if I back out of that screen oref0 needs to drop those carbs". oref0 is asked with the entry step's carbs as a meal eaten now (0 g for a pre-bolus), in that ask's inputs only; the carb log, the pump and Suggested boluses never see them.
- 2026-12-21 (#139) the coordinator, under Connor's delegation of design authority, on the build order: with the pump not connected, Session keeps its last value and is drawn grey (its name in Meta), as the pump's other last-known details are; dv2-sensor-first.png ("Pump not connected, sensor paired") and dv2-states.png ("Couldn't connect, Share feeding") drew it undimmed and are redrawn. Session shows whenever the pump has served it, with or without a sensor paired or the keys. In the Pump section the pump's alerts sit directly under Connection, then "As of" when not connected, then the details, as drawn (the shipped page put "As of" above the alerts). Devices tells every age by Now's clock. No new word.
- 2026-12-21 (#137) the coordinator, under Connor's delegation of design and merge authority, on the build order's plan review: a reading turns Old or No reading on the notification at the next new reading, the next 5-minute pump refresh (up to about 5 minutes of awake time late) or the screen turning on, not at the feed's late asks. Android 17 shows a standard template's title without colour spans, so the collapsed number and arrow may show in the system's text colour, and an Old reading collapsed is then marked only by Android's age in the header. Both accepted for now; whether One UI on Android 16 keeps the colours is a phone check. Also on this build: the small icon stays the pump icon; the arrow is a text glyph chosen by Now's arrow rule (↑ ↗ → ↘ ↓) in both views; the fallback tile's corners are square; and posts are about twice the 288 a day the Cost line expected, since each On board change in hundredths posts too, reusing the drawn chart. Amends Behaviour's Redraw and Cost lines and the fallback look in Screens. Amended by the coordinator: since this notification cannot be dismissed, a swiped-away card is posted again at once.
- 2026-12-21 (#137) Connor, after seeing it on his phone: "it needs to follow the phone's theme". Amended: the card follows the phone's light or dark theme and is no longer the app's dark Surface. It is Android's own card; the expanded words and chart take Now's colours on a dark card and their light partners on a light one, and the collapsed line takes Android's colours. This replaces the light-shade tile accepted earlier the same day. The nc1 frames still show the old dark card; the notification pictures, dark and `_light`, are the reference.
- 2026-12-21 (#137) Connor, on his phone: "what's up with the ugly mustard colors? and is there no way to see a preview of the chart without expanding the whole notificati?" Amended: the notification's high and amber warning words are orange in both themes (he chose option A: light high #C75D00, light words #A34100, light low #D32F2F, light in range #2E7D32; dark high #FFA24C, dark words #FFB26B), Now keeping its own colours; and the collapsed card shows the number and arrow beside a small chart of the same 3 hours. The notification pictures, including the collapsed ones, are the reference.
- 2026-12-21 (#137) Connor, on his phone: "this orange color is yucky, what does the default dexcom app do? Can we just use their colors". Amended: the notification uses Dexcom's G7 yellow (#FFCC3D), red (#D5272F; #F73D45 on a dark card) and green (#32AD10; #65DD46 on a dark card), in both themes. A high number and arrow sit on a filled yellow chip with black text and a low one on a filled red chip with white text, as Dexcom draws them; in range is plain ink and Old plain grey. Warning words ("No reading", "Pump not connected") and No reading's dashes are ink, the words after a small yellow dot; nothing is orange. High dots on a light card carry a thin darker-yellow outline (#C79A00). Now keeps its own colours. The notification pictures are the reference.
- 2026-12-22 (#190) oref0 is removed from the app. The module that held it, `harmonic-oref`, is now `harmonic-suggestions`, and `docs/oref0.md` is now [suggestions.md](../suggestions.md).
- 2026-12-23 (#181) Connor, on days the phone's clock changed, by a move or daylight saving. First: "yes, the local time I lived it", when asked whether past days stay in the local time they were lived in. Then, over two drawings, "Use the bottom one": the day is drawn in the order it was lived, so it is as long as it was (27 hours after a move 3 hours west, 21 after one 3 hours east) and the glucose line neither overlaps itself nor breaks. A thin line marks where the clock moved, with "Clock back 3 h" or "Clock ahead 3 h" beside it, inside the chart and clear of the glucose line where there is room. Hour labels never overlap: where two would, the earlier stays. The day's list runs in the same order. A day with no clock change looks as it did. Picture: `mockups/now/d9-moved.png`, from the built pictures; picture tests `chart_movedWest`, `chart_movedEast`, `chart_movedLate`, `chart_savingEnds`, `chart_movedByHalfAnHourToo` and `day_movedWest`.
- 2026-12-23 (#297) Connor, on Day's Insulin card: "split out the Basal number on my day report between Control-IQ delta and default basal rate. I think that the basal number should just feed the Control-IQ number". Basal is what the pump profile's own rates would have delivered. Control-IQ is its automatic boluses, plus the basal given above the profile, less the basal held back. The total, order, colours, layout and other labels stay, and the parts as printed add up to the total: where rounding would leave them a hundredth or two out, the parts nearest the next hundredth take it. The difference is the one the chart draws, so a suspend counts against Control-IQ by the whole profile rate, whoever suspended; time with no pump record counts for neither; and today counts as far as the pump has told. The chart now draws a suspend that runs over midnight from the day's start, as the card counts it; days the phone worked out before this keep the old chart. Known limit: where the pump gives no rate during a suspend, and the clock ran the same hour twice, the card can count that suspend at the other pass's rate. Another: when an automatic bolus of the same size lands within three minutes of a suggested one, both count as Suggested while Control-IQ keeps its own, so the parts exceed the total, as they did before.
  - A day that held back more than it gave prints a negative number ("−2.41"), following Connor's "Let it go negative" on the Bolus panel (#243). The bar is the insulin delivered: Control-IQ has no piece in it, and Basal's piece is shorter by what was held back. Picture test: `day_real`. Connor, shown it beside a bar with the held-back units outlined, 2026-12-23: "Oh, perfect. Yeah, yeah, that's great."
  - The label is "Set basal", every day, so the number does not read as what was delivered. Connor: "maybe on basil you just say set or programmed or something". "Programmed", the app's word elsewhere, does not fit: at 360 dp Meal's and Correction's numbers touch, as Connor expected ("That might be too long").
  - Where part of the day comes before the first profile rate the phone has from the pump, Basal and Control-IQ print "–", as Overview does for a figure it lacks, and share one plain piece of the bar. Picture test: `day_profileUnknown`.
  - Overview's insulin figures are unchanged: its Basal is still all the basal delivered.

## Suggested boluses (issue #53), locked 2026-12-17
Harmonic (`docs/suggestions.md`) suggests small boluses beside Control-IQ, from its own forecast (amended 2026-12-21, #177; it was oref0). The pump takes no temp basal from Harmonic, and nothing doses without his tap. Pictures: `mockups/now/sg4-final.png`, drawn by `mockups/suggest.py`; every value in them is made up.
- When: Harmonic works one out from its own forecast on each new reading (amended 2026-12-21, #177). A suggestion starts at 0.05 U or more. Back-to-back readings with a suggestion are one suggestion whose amount updates in place; it ends when there is nothing to suggest, or carbs are needed.
- None while: its switch is off, though the Forecast row still shows on Now (amended 2026-12-21, #166: [oref0-on-now.md](oref0-on-now.md)), the pump is not connected, the reading is old or missing, a bolus is running or has no answer, a pre-bolus is pending (amended 2026-12-17, #54), a tuning round is running (amended 2026-12-22, #218: [tuning.md](tuning.md); this one does not stop Carbs needed), or oref0 returned an error. A live one goes too: from Now as soon as its reading is over 10 minutes old, and its notification at the next look, every 30 seconds while the phone is awake and at each pump message or reading. After one missed reading it comes back silently; after more it alerts as a new one (amended 2026-12-21, #162). The Forecast row is gone: Lowest on the chart is what shows, and opens the page (amended 2026-12-22, #238: [now.md](now.md)).
- Now: a card under On board, Bolus 40m ago and Basal, there only while a suggestion is live. "Suggested" over the units, Dismiss (an X) and Deliver (tinted, so Bolus stays the screen's one filled button); a second row, Lowest (the lowest point of Harmonic's own forecast over the next two hours, mg/dL) and Still needed (worked out from it, U) (amended 2026-12-21, #177: [oref0-on-now.md](oref0-on-now.md)). The chart is unchanged: it draws no forecast (amended 2026-12-17) unless Forecast on chart is on, and with no suggestion live the Forecast row stands in the card's place (amended 2026-12-21, #166: [oref0-on-now.md](oref0-on-now.md)). Amended 2026-12-22, #238: the card is redrawn: "Suggested bolus", "of 0.90 U needed" beside the units, and the X in its corner. The row of On board, Bolus and Basal, the Forecast row and the card's Lowest are gone: On board is beside the reading, boluses and basal are under the chart, and Lowest is on it: [now.md](now.md).
- Sleep: while Control-IQ's Sleep activity is on, a suggestion shows on Now as usual but posts no notification, so nothing reaches the watch. If Sleep ends while it is live, the notification comes then and alerts once (amended 2026-12-18).
- Notification: it alerts once, when a suggestion starts. "Suggested 0.30 U", then "Lowest 164 · Still needed 0.90 U" (amended 2026-12-21, #177), then Deliver and Dismiss. Updated silently as the amount changes, removed when the suggestion ends or is dismissed. Garmin Connect mirrors it, buttons included, to the watch; the watch app gains no screen.
- Deliver, on the card or the notification: sends a bolus of the units shown, only if that suggestion is still current; if a new reading changed it, the new amount shows and nothing is sent. Then the bolus states locked above: sending, Sent to pump, Not sent (Try again), No answer (Check again), and Cancel bolus on Now while it runs. It sends nothing once the reading is over 10 minutes old. After Not sent the suggestion stays, to deliver again, while it is still current. Not sent from the notification posts a notification of its own, "Not sent" then "0.30 U", which alerts once and stays until he taps or clears it, or delivers again (amended 2026-12-21, #162).
- Dismiss: hides the suggestion on Now and removes the notification until a reading has nothing to suggest; the next one alerts again. It stays hidden when it ends for want of an answer (an old reading, the pump not connected): only an answer that suggests nothing clears it (amended 2026-12-21, #162).
- Day: a delivered suggestion is a bolus on the chart and in the day's list, its row labelled "Suggested". Dismissed and lapsed ones are not drawn. The Insulin card counts it as Suggested, apart from Correction (amended 2026-12-17, #78).
- Not shown (the Forecast row and page show oref0's carbs on board, until #190: amended 2026-12-21, #177, [oref0-on-now.md](oref0-on-now.md)): oref0's reason text, its other forecasts, its temp basal, its own insulin and carbs on board (except on the Bolus panel's compare step: amended 2026-12-18, #123). Kept with each suggestion in the phone's store: start and end, every amount offered, the outcome (delivered with units, time and from where; dismissed with time; lapsed), and the forecast it came from (oref0's answer, for Carbs needed). On Now, carbs on board stand beside the reading (amended 2026-12-22, #238: [now.md](now.md)).
- Settings (now Suggestions, with a switch each for Boluses and Carbs, and Forecast on chart; nothing dims) (amended 2026-12-21, #166: [oref0-on-now.md](oref0-on-now.md)): a "Suggested boluses" row under Tandem Source, reading On or Off. Its page: Suggestions (a switch, off until he turns it on), Max on board (oref0's max_iob, 10.00 U) and Largest (minutes of basal one suggestion may be, 30). The last two are dimmed while Suggestions is off. No setting delivers without a tap.
- Amounts are in hundredths of a unit, as every insulin amount here; suggestions are in the pump's 0.05 U steps.

## Bolus compare (issue #123), locked 2026-12-20
Amended 2026-12-23, #243, for a bolus: Connor, on `mockups/now/bc6-adds-up.png`, relayed by the coordinator: "locked". The table shows how each dose adds up, in units, and [How a bolus adds up](#how-a-bolus-adds-up-issue-243-locked-2026-12-23) wins over the four rows below. A pre-bolus and a Finish followed the same day, so the four rows below are the record of what shipped before.
Amended 2026-12-22, #190, by the coordinating session's ruling: the second column is headed "Harmonic" and holds Harmonic's own figures, and oref0 is not asked. Insulin, "required", is the entry step's carbs over the carb ratio in force plus Still needed ([oref0-on-now.md](oref0-on-now.md)); Blood sugar is the one the forecast used, over "heading to" and the forecast's Lowest; On board is the bolus insulin acting; Carbs, "on board", are Harmonic's own, from earlier meals only. With no answer the reason is in amber, in the Forecast page's words. Kept with the bolus is Harmonic's answer. Where the lines below say oref0, read this one; the layout and every other word stand.
The Bolus panel shows the pump's calculator beside oref0 before he types the dose, so he can audit where they disagree. Display only: Harmonic works out no dose of its own, and oref0's answer never fills, changes or sends the dose. Pictures: `mockups/now/bc4-final.png`, drawn by `mockups/compare.py`; the rounds are `bc1` to `bc3`. Every value in them is made up.
- Steps: entry, compare, confirm. Back on compare returns to entry; back on confirm returns to compare. Pre-bolus and Finish take the same three steps.
- Entry: the Pre-bolus switch, then Carbs (0 is valid) and Blood sugar, filled in and editable as today, then the Correction switch except for a pre-bolus (amended 2026-12-21, #165: [bolus-correction.md](bolus-correction.md)); a pre-bolus has Blood sugar and Target. Next, full width, is offered for a bolus or Finish whatever the carbs, and for a pre-bolus once it has a blood sugar and a Target. No dose on this step.
- Compare: the title names the job (Bolus, Pre-bolus, Finish). A table: column heads Pump and oref0, then four rows.
  - Blood sugar: the blood sugar in the box, over "target" and the target the dose aims at (the pump's target; for a pre-bolus, its own Target), or over "not used" with Correction off, as On board then is too (amended 2026-12-21, #165). oref0: the reading it used (bg), over "heading to" and its eventual BG (eventualBg), mg/dL.
  - On board: the pump's whole insulin on board, as Now prints it. oref0: its insulin on board (iob), boluses plus basal above or below the profile.
  - Carbs: the carbs entered, g (0 g for a pre-bolus). oref0: its carbs on board (cob), over "on board": earlier meals still absorbing, not the same quantity.
  - Insulin: the dose the panel offers, as today's recap adds it up before any typed amount: the calculator's dose for a bolus, with Below target added for a pre-bolus and the Pre-bolus line taken off for a Finish. oref0: its insulin required (insulinReq), over "required".
  - Then the dose box, labelled with the job, filled with that offered dose, typed on the decimal keyboard in hundredths, with Next beside it. The box keeps the #117 rules: it follows the offered dose until he types, and what he types stays until the panel is opened again. Next is offered when the dose is at least 0.05 U; the 0.05 U minimum now applies here, not on entry. It fits above the keyboard at 360 x 780.
- oref0's answer: asked fresh each time the compare step opens, whatever the Suggestions switch says, and also while a pre-bolus is pending (unlike Suggested boluses' None while). Same inputs as Suggested boluses, the pump's last bolus counted, and the carbs from the entry step as a meal eaten as oref0 is asked, for that ask only: Back drops them, and nothing stores them (amended 2026-12-20).
  - Waiting: a small turning ring in each of the four oref0 cells. Next stays offered.
  - Error: the four oref0 cells empty, and oref0's error text in amber on one line under the table, right-aligned, wrapping if long. Next stays offered.
- Confirm: today's recap, unchanged except that with Correction off Blood sugar and On board are 0.00 U with the amounts not used (amended 2026-12-21, #165), as the Bolus panel and the Pre-bolus section have it: Carbs for a bolus or Finish, Blood sugar (correction), Below target for a pre-bolus, On board (what the calculator took off), Pre-bolus for a Finish, Adjusted for a typed dose, adding up to the dose; then Deliver. Then the bolus states locked above.
- Kept with each bolus sent from the panel, in the phone's store: oref0's whole answer as the compare step last showed it (or its error, or none if it had not answered), beside the pump's quote and the typed dose, and whether Correction was off: then the quote's blood sugar and on board parts are the amounts not used (#165).
- Words: Pump, oref0, Blood sugar, target, heading to, On board, Carbs, on board, Insulin, required, Next, and oref0's own error text. Amounts in hundredths of a unit; carbs whole grams; glucose mg/dL.

## How a bolus adds up (issue #243), locked 2026-12-23
The compare step: Carbs plus Correction equals Insulin, in units, Pump and Harmonic side by side. It shows which part makes the two doses differ. Picture: `mockups/now/bc6-adds-up.png`; every value in it is made up. The dose offered does not change, and the dose box, Next, waiting and error stay as in Bolus compare.
- **Carbs**, over the grams entered. Pump: the calculator's units for them. Harmonic: the same grams over the carb ratio.
- **Correction**, over "target 110". Its sign is shown.
  - Pump: Blood sugar plus On board, exactly as the recap has them. Under it "212 now" and "less 2.40 on board", which is only what the calculator took off, so it can be under Now's On board. With Correction off, 0.00 U over "off", red below 70.
  - Harmonic: the lowest point of the forecast from 5 to 120 minutes, less target, over the correction factor, less the bolus insulin acting that earlier carbs do not need (amended below, #295). It goes under zero when more comes off than that calls for (amended below). Under it "168 at lowest" and "less 0.65 acting", which is left out at zero.
- **Insulin**, under a line: the dose offered, and Harmonic's.
- The two parts add up to the total in every column, rounding included. A total stops at 0.00 U; the correction is then cut to what the carbs leave.
- Not shown: carbs on board, though it lowers "less 0.65 acting" (#295), and "heading to": the figure is the lowest point, and the forecast does not count the carbs just entered.
- Only this panel's figure goes under zero. Suggested boluses, Still needed on its card and the Forecast page (never under 0.00), Carbs needed and the dose in the box are as they were.
- Amended 2026-12-23, relayed by the coordinator: Connor asked why Harmonic's correction never went below zero, as `bc6-adds-up.png` drew it in 2 and 3, and answered "Let it go negative". Picture: `mockups/now/bc8-negative-correction.png`, which replaces those two.
- Amended 2026-12-23, for a pre-bolus and a Finish: Connor, shown `mockups/now/bc7-prebolus-finish.png`, asked "Should I build Pre-bolus and Finish as drawn?" by the coordinator, with the blank Harmonic cell pointed out: "yeah looks good".
  - **Pre-bolus:** no Carbs row. Correction gives each column its own target: the pump's is the pre-bolus's Target ("target 80"). The pump's correction is Blood sugar, On board and Below target, as the recap has them.
  - **Finish:** a row after Correction, **Pre-bolus** over "below target", with what the pump's dose takes off for the pre-bolus. Harmonic's cell is blank, also while it works: its insulin acting already counts what is still acting of the pre-bolus, all of it (#295).
- Amended 2026-12-23 (#295): Harmonic's "less 0.65 acting" is only the insulin that carbs still absorbing do not need: the bolus insulin acting, less Harmonic's carbs on board over the carb ratio, never under zero. Those carbs are from earlier meals, never the grams just entered. If they are not known, all the acting insulin comes off. A Finish always takes off all that is still acting of its own pre-bolus; only the rest is set against those carbs (the coordinating session's ruling, not Connor's words). Connor, shown a replay on his own history and asked by the coordinator "Should I build the middle option?": "Yes ... build it". A bolus, a pre-bolus and a Finish all use it. No word and no layout changed.
- Amended 2026-12-23 (#292), at large text: Connor, shown `mockups/now/bc11-large-text-ab.png` with A recommended and asked "A or B?": "Yeah, looks good Your recommendation." A is built. Connor had turned down a table that scrolls the same day: "no scroll". Every state: `mockups/now/bc9-large-text.png`.
  - Only above normal text size, and only where the step as designed does not fit above the keyboard or across the screen. The small lines are left out until the keyboard is closed, the grams stand beside Carbs, and "off" stays. Names, heads and amounts take the largest size at which they all stand whole, and the title's row grows with its text. The dose box and Next are always above the keyboard.
  - The builder's calls, not Connor's: under a keyboard so tall that this does not fit either, the table's text and rows get smaller, never the dose box. On the first step a switch's name also gets smaller rather than lose its end.
- Amended 2026-12-23: the dose box and Next: [Calmer Bolus panel](#calmer-bolus-panel-issue-292-locked-2026-12-23).
- The builder's calls, not Connor's: a blood sugar he typed, or a reading that is old, reads "blood sugar 212", not "212 now"; with none, the pump's says "no blood sugar"; if the two targets differ, each column gives its own, the pump's only when its correction used one (not with Correction off or no blood sugar). Where a Finish's dose stops at 0.00 U, its Pre-bolus row shows only what came off, so the column adds up; the recap's line and what is sent are as they were. A pre-bolus's Target above the pump's adds nothing to the dose, so the pump's column then says the pump's target.
- Words: Carbs, Correction, Pre-bolus, below target, Insulin, target, now, at lowest, less, on board, acting, off, blood sugar, no blood sugar.

## Calmer Bolus panel (issue #292), locked 2026-12-23
Status: locked by Connor, in Connor's own word: "Locked". It wins over the sections above on the panel's layout and sizes. Words, amounts, the order of the steps, and when Next and Deliver are offered do not change. Picture, before and after: `mockups/now/bc13-calmer.png`; every value in it is made up.
- **Why:** Connor, on the first step's Next squeezed at the largest text: "Draw a fix". Then, on the second step: "The goofy ass gigantic tall next button and gluke gluke bolus numbers are just so silly to me".
- **How it was chosen:** Connor was given a page to tap through with three questions of A or B, and answered "ABA": the dose beside Next, not on its own line; carbs and blood sugar on one line each, not in two boxes; the final dose a little bigger than the rest, not as big as it was. Then the three together, at normal and largest text: "Locked".
- **First step:** Carbs and Blood sugar are a line each, name at the left and number (20 sp) in a field at the right. An old reading's age is under the name; "No reading" is in the field. The whole line takes the tap.
- **Pre-bolus on:** Target takes the place of Carbs, and Blood sugar stays where it is. (design; on the page Connor locked, and named in the message with it)
- **Second step:** the dose (20 sp) and Next share one row, both 56 dp tall.
- **Third step:** the lines' amounts are 18 sp and the dose 22 sp.
- **Log carbs** follows the second step. (design; on the page Connor locked, and named in the message with it)
- A field without the keys has a thin grey edge, so that it reads as one. (design)
- **Large text:** nothing more is designed for it. Connor, 2026-12-23, relayed by the coordinator: "Tell everyone to chill on large text fixes, this app is just for me, and it's pretty data dense." What was built for it before stays.

## Wrong carbs, and Day's marks (issue #310), locked 2026-12-23
Locked by Connor on 2026-12-23 ("Locked"), on a page to tap through with today's app beside the new one, drawn on Connor's real days. A first page, with made-up data, was unlocked the same day: "you can't render demos that are fucking bullshit to ask me to read against". Pictures, made up: `carbs_open`, `carbs_changed`, `carbs_notChanged`, `carbs_remove`, `day_bunched`, `day_bunchedList`, `chart_bunched`, `insights_patternNoLine`, `settings_preBolusTargetOutside`. The details below are the design's own choices unless they quote Connor. (design)
- **Logged carbs open from Day's list,** and only they have an arrow. The panel is Carbs, with their time and grams beside its title: the grams in a field, Change, and Remove beneath in red. Remove asks once, "Remove 50 g carbs". A write that fails says "Couldn't change" or "Couldn't remove" in amber, on a line kept for it, so nothing moves.
- **Carbs that do not open:** those that came with a pump bolus, which are the pump's record, and a tuning round's own.
- **Day's marks stand at their own times,** in two rows. Food keeps its glyphs, above: ones of a kind within about half an hour of the first are one, midway between the first and last, with how many in grey beside it; one that falls on another stands in front, logged carbs before meals.
- **Insulin without food is a bar each,** below, 2 dp wide and taller for more, in the Insulin card's colors: Correction (a pre-bolus counts there too), Suggested, and grey for Control-IQ's own. Drops could not show a real day: with 35 boluses their counts were drawn over each other. The chart's key names the bars.
- **Control-IQ's own boluses** are named Control-IQ in the list, with a grey drop, and in the chart's key.
- **An Insights pattern's key** names Pattern only when its line is drawn.
- **Pre-bolus target is typed on its row in Settings;** its page is gone. Connor: "We shouldn't have to enter a page that holds a single card to edit a single text box." A tap anywhere on the row picks out the number, so that typing replaces it. While the number is not one that is kept, "70 to 180" stands under the name in amber. Done, or leaving the field, brings back the target that is kept.
- **Review:** a newcomer read the real days, then scored Flow 9, Hierarchy 8, Type 8, Alignment 8, Controls 8, Drill-downs 9, Chart 6, Wording 7. Left: Suggested doses 5 minutes apart touch, and the list has each; a suspend's hatching is also Control-IQ's on the Insulin card, and the key names a Site change the chart does not draw, both as shipped; grams on a row that opens end left of the arrow.

## The app stays upright on a phone (issue #293), 2026-12-23
Sideways, the keyboard left no room for the Bolus panel's boxes or Next. Connor, shown `mockups/now/bc12-sideways-ab.png` with A (the app stays upright) recommended: "Yeah, looks good Your recommendation." Connor was told this was read as A here too and asked to say if not. What it gives up, Day's wider chart above all, is drawn in `mockups/now/bc10-sideways.png`.
- On a phone the app does not turn. On a screen at least 600 dp across it still does (the builder's call: the design keeps a rail for wide windows).

## Carbs needed (issue #97), locked 2026-12-17
oref0's own carbs figure (`carbsReq`), from the oref0 already in the app: the grams it asks for when its forecast reaches its low threshold within 45 minutes even with the basal cut to zero. It doses nothing. Pictures: the picture tests `now_carbsNeeded` and `carbsNeeded_log`; every value in them is made up.
- When: worked out from the same answer as the suggestion, at each new reading. It starts when oref0 asks for 1 g or more; back-to-back readings that ask are one Carbs needed whose grams update in place; it ends when oref0 asks for none.
- None while: everything that stops a suggestion (the Suggested boluses section's None while). Control-IQ's Sleep does not stop it: it shows and notifies as usual (amended 2026-12-18). It has its own switch, Carbs (amended 2026-12-21, #166; was: Suggestions turned both on and off). A bolus starting does not end it; the next reading does while that bolus runs. It goes once its reading is over 10 minutes old, as a suggestion does (amended 2026-12-21, #162).
- Now: a card in the Suggested card's place and shape, there only while it is live. "Carbs needed" over the grams, Dismiss (an X) and Log (teal on dark teal, so Bolus stays the screen's one filled button); a second row, Heading to (oref0's eventual BG, mg/dL) and Low in (oref0's minutes, as its reason gives them). It takes the place of a suggestion; a pending pre-bolus keeps its own card. Amended 2026-12-22, #238: the card is redrawn: a red "Low in 25 min" tag beside the grams, and the X in its corner; Lowest is on the chart only; a pre-bolus or a bolus going out stands under it, in the same card: [now.md](now.md).
- Log, on the card: opens Log carbs with the grams typed in, which he can change; nothing is logged until he taps Log there. Any carbs logged while Carbs needed shows dismiss it.
- Notification: its own, on the Suggested boluses channel. It alerts once, when it starts. "Carbs needed 15 g", then "Heading to 62 · Low in 25 min", then Dismiss; a tap opens the app. Updated silently as the grams change, removed when it ends or is dismissed. Garmin Connect mirrors it to the watch; the watch app gains no screen.
- Dismiss: hides it on Now and removes its notification until oref0 stops asking; the next one alerts again. It stays hidden when it ends for want of an answer: only an answer that asks for none clears it, or one that asks for 10 g or more over the grams he dismissed, which shows and alerts as a new one. 2026-12-21 Connor, asked "Should a dismissed Carbs needed alert you again when the grams rise?": "Yes" (amended 2026-12-21, #162).
- Kept in the phone's store, beside the suggestions: each reading's grams and minutes, dismissed and lapsed, and oref0's answer at that moment. Day draws nothing new; carbs he logs are carbs.
- Words: Carbs needed, Low in, Log, Dismiss, Heading to. Grams are whole.
- Amended 2026-12-22 (#190), approved by the coordinating session: Carbs needed is Harmonic's own, worked out from its forecast, wherever this section says oref0; so are the carbs on board that Suggested boluses' Not shown calls oref0's, and an error from oref0 no longer stops a suggestion. Heading to now means glucose less On board times the correction factor (or the forecast's lowest point, when that is under 40 and lower), shown as "<40" under 40 on the card and the notification. The phone's store keeps Harmonic's figures, not oref0's answer.
- Amended 2026-12-22 (#214), Connor's decision relayed by the coordinator: Carbs needed is worked out from Harmonic's forecast line alone. It asks when the forecast goes under the low threshold within 45 minutes, for the grams that lift its lowest point back to it. **Lowest**, the chart's own figure, takes the place of Heading to on the card, the Forecast page and the notification ("Lowest 62 · Low in 25 min"), wherever this section says Heading to. A dismissed one comes back at 5 g over the grams he dismissed, not 10. 2026-12-22 Connor, asked whether to lower it now that a typical ask is 4 g: "Yes, change it to five". Words: Lowest replaces Heading to. Details in [oref0-on-now.md](oref0-on-now.md) and ADR 177's "ADR 190".

## Pre-bolus to target (issue #54), locked 2026-12-17
Phone only, for about 15 minutes before eating: dose the correction early down to a low target, then at the meal deliver the rest. Over the pre-bolus and its Finish he gets the same insulin as a bolus at the meal with no pre-bolus. Pictures: `mockups/now/pb7-final.png`, drawn by `mockups/prebolus.py`; every value in them is made up (target 110, 1 U per 34, pre-bolus target 80).
- Numbers: the calculator's answers, as the Bolus panel has them, and one sum of Harmonic's own. Below target = (the lower of blood sugar and the pump's target − the pre-bolus target) ÷ correction factor, rounded down to 0.01 U.
- Start: a Pre-bolus switch in the Bolus panel's first step, under the title. On, the title reads Pre-bolus and Carbs gives way to Target, filled from Settings each time; a typed target lasts for that pre-bolus only. The dose is labelled Pre-bolus. Recap: Blood sugar (the calculator's correction), Below target ("110 to 80, 1 U per 34"), On board, and Adjusted when he typed the dose (2026-12-18); the dose; Deliver. Then the bolus states locked above. Under 0.05 U offers no Next. The switch is not offered while one is pending.
- Pending, from Sent to pump: a tinted card on Now where the Suggested card sits, in its type: "Pre-bolus · 3.08 U · 2:15 PM" over the minutes since ("15 min"), and X. A dotted Pre-bolus mark on Now's chart at the time it was given. Bolus reads Finish, same size and type. Amended 2026-12-22, #238: the card is redrawn: "Pre-bolus" over the units, and "Sent 15 min ago" beside them; the chart no longer has the dotted mark, its bolus being a dot under the chart as any other; while its bolus is going out, that stands under it: [now.md](now.md).
- Ends: Finish delivered; X, which ends it at once with a "Pre-bolus ended" bar and Undo above the buttons; or 30 minutes after Sent to pump with no tap, silently. Then the card and the mark go and Finish reads Bolus again.
- Finish: the Bolus panel titled Finish, carbs and blood sugar as any bolus. The recap adds a line, Pre-bolus ("2:15 PM, below target"), taking off Below target only as far as the calculator left it: the smaller of Below target and (the pump's insulin on board − the calculator's On board). It reads 0.00 when the calculator already took off everything on board. The dose is labelled Finish.
- Suggested boluses: none while a pre-bolus is pending; a live suggestion ends when the pre-bolus is sent.
- Day: the pre-bolus is its own row in the day's list, a blue clock, "Pre-bolus", the minutes to its meal ("18 min") and its units; Finish is a Meal row. One that ended without a meal shows no minutes.
- Settings: a "Pre-bolus target" row under Suggested boluses, reading "80 mg/dL", 80 until he changes it, typed on the row since #310. (Suggested boluses is Suggestions since 2026-12-21, #166.)
- Kept in the phone's store: start time, dose, target, Below target; then Finish's time, carbs, dose and the Pre-bolus line, and the minutes between; or ended by X or lapsed, with its time.
- Words: Pre-bolus, Target, Below target, Finish, Pre-bolus ended, Pre-bolus target. Amounts in hundredths of a unit.

## The Tandem Source page (issue #19), locked 2026-12-17
Built the way the Dexcom page (dx1) is: the same top bar, sign-in boxes, card rows, buttons and amber words. Pictures: `mockups/now/ts1-tandem-source.png`, drawn from the built screens' picture tests.
- Opened from Settings → Tandem Source. Signed out: Email and Password, then Sign in.
- Signed in: a card with Account (the email), Uploads (a switch) and Last upload ("2:05 PM", "Dec 16, 2:05 PM" on another day, or "None yet"), then Sign out.
- The Uploads switch is the one part the Dexcom page does not have: a card row with a switch, flipped by tapping anywhere on the row. Signing in turns uploads on and uploads once at once; turning them on uploads once at once; signing out turns them off.
- When the newest upload failed, its words sit in amber over the card, where "Wrong password" sits on the Dexcom page, and Last upload keeps the last one that went through. The words: "Can't reach Tandem Source", "Tandem Source sign-in failed", "Tandem Source refused the upload", "Couldn't read the pump", "Upload failed".
- A refused sign-in, on the page or during an hourly upload, reads "Wrong password" over the boxes, keeps the email, and empties and highlights the password; nothing is uploaded until he signs in again. Any other answer to a sign-in reads "Sign-in refused"; no answer reads "Can't reach Tandem Source".
- Settings' Tandem Source row, as s1 locked it: grey "Synced 2:05 PM" (only the day for an older one), amber "Not synced" while the newest upload failed. Also "Off", "No upload yet" and "Not signed in" in grey, and a refusal's words in amber.

## Devices (issue #139), locked 2026-12-20
Status: locked 2026-12-20 by Connor ("Sensor first, locked"), every screen in this section (Approved screens, Amendments).
Embodiment: shipped (revise). Devices is the Pump tab revised in place; the Glucose page is deleted.
Stack: Kotlin and Jetpack Compose in `harmonic-ui`, Material 3 in Harmonic's colours and Inter, from `harmonic-ui/.../components` (TopBar, HarmonicCard, CardRow, ConfirmDialog, BottomBar, NavRail, BadgeDot) and the Pump page's own meters, rows, alert rows and profile table (`pump/PumpPage.kt`).
Frames: 360x780
Button sizes: 2
Pictures: `mockups/now/dv2-sensor-first.png` (locked), `dv2-states.png`, `dv2-more.png`, `dv2-settings.png` and `dv2-path.png`, drawn by `mockups/devices.py`. The rounds before are `dv1-*.png` and `dv2-pump-first.png`. Every value is made up.

The pump and the sensor are both things he wears, so both live on one tab, in two titled sections, and every row belongs to exactly one of them. Settings keeps preferences and accounts. This replaces the Pump tab, and the Glucose page that held the sensor under Settings.

### Navigation
- Devices — the fifth tab, in Pump's place, with the pump-and-sensor icon. Back returns to Now.
- Devices → Sensor's Connection → Pair sensor; paired, or Back, returns to Devices.
- Devices → Pump's Connection → Before you pair → Pair pump; paired returns to Devices.
- Settings → Dexcom Share.
- Now's reading → the Devices tab, as "Pump not connected" does: a tab switch, with the stack back to Now and its state saved, so Back on Devices returns to Now.

### Screens
- Devices — owns: where the reading came from, each device's state, the sensor's session, the pump's alerts and details, and the way into pairing each. From the top:
  - Current source, a card of its own, not tappable: "Pump", "Sensor" or "Dexcom Share" while Now shows a reading (old ones included); amber "No reading" while Now shows No reading.
  - "Sensor", a section title, over one card:
    - Connection: the phone's link to the sensor, with the values and meanings of Glucose sources' Sensor row: the paired sensor's last reading's age, "Off", "None yet", "Warming up", amber "Sensor not found", "Sensor ended", "Couldn't connect", "Bluetooth off", "Bluetooth not allowed"; grey "No keys". It opens Pair sensor in every state but No keys, where it has no chevron and opens nothing. Until the link has loaded it shows no value and opens nothing.
    - Session: the sensor's time left as the pump serves it ("6 days left", "Ended"), shown once the pump has served it. When the pump is not connected it keeps its last value, as the pump's details do.
    - Forget sensor: a text row in Primary, shown while a sensor is paired in a build with the keys. It asks in the "Forget sensor" dialog, with Cancel and Forget.
  - "Pump", a section title, then:
    - Connection, a card of one row: grey "Connected" or amber "Not connected", opening Before you pair in every state.
    - The pump's alerts, as shipped, at the top of the pump's content.
    - While not connected: "As of" the time it last answered, and the details grey. Never paired: nothing under Connection.
    - Insulin left and Battery; Control-IQ and Site and cartridge; the active profile. Read only.
  - No filled button on the page: each device pairs from its Connection row.
  Not here: the Dexcom sign-in (Settings → Dexcom Share); bolus (Now); pairing itself (Pair pump, Pair sensor).
- Pair sensor — as locked in Glucose sources, opened from the Sensor section's Connection; paired closes to Devices.
- Settings — the services card: Dexcom Share, Watch, Tandem Source, Suggested boluses, Pre-bolus target; then Glossary and Send a problem report. Dexcom Share reads Share's newest reading's age, "None yet" or "Not signed in", or amber Wrong password, Account locked or Sign-in refused, and opens Dexcom Share. (Suggested boluses is Suggestions since 2026-12-21, #166.)
- Dexcom Share — as locked, opened from Settings.
- Now — unchanged, except the reading opens the Devices tab, with the screen-reader action "Devices".

### States
- Devices: usual; a pump alert (badge); never paired, neither device (Current source amber No reading, Sensor Connection Off with no Session or Forget sensor, Pump Connection amber Not connected with nothing under it, badge); pump paired, no sensor (Connection Off, Session if the pump serves one); sensor paired, pump not connected (Current source Sensor, As of, grey details, badge); each amber Sensor Connection word; Share feeding (Current source Dexcom Share); a build without the keys (Connection No keys, no chevron, no Forget sensor); the Forget sensor dialog. No loading state: it reads the pump's last values and the phone's store.
- Settings' Dexcom Share row: an age, None yet or Not signed in, in grey; a refusal, in amber.
- Tab badge: the red "!" while the pump has an alert or is not connected. A sensor state never badges the tab; it shows in amber on the Sensor section.

### Interaction map
- Tap a row that opens a page or a dialog (Sensor's Connection and Forget sensor; Pump's Connection; Settings' Dexcom Share) — desktop: click, or Enter on focus. A screen reader names the two Connection rows "Sensor connection" and "Pump connection".
- Tap the reading on Now — screen reader: the action "Devices".
- Back on Devices returns to Now; Back on Pair sensor stops pairing and returns to Devices. Back or Cancel closes the dialog. No swipes or long presses.

### Glossary
- Devices — the tab holding the sensor and the pump, their state and their pairing.
- Current source — the source of the reading Now shows.
- Sensor — the G7 read by the phone itself; also its section on Devices. Connor says CGM; the locked word stays.
- Pump — the t:slim X2; also its section on Devices.
- Connection — on each section, that device's link to the phone; it opens the device's pairing.
- Connected — the pump is connected.
- Session — how long the sensor has left, as the pump reports it.
- Every other Glucose sources term keeps its entry; Glucose is gone.

### Served vocabulary
- Current source — the store's source column (PUMP, SENSOR, SHARE), as in Glucose sources.
- Sensor's Connection values — SensorDirect.state and its last reading time, as Glucose sources' Sensor row.
- Session — PumpLink.status.sensorEnds (shipped as the Pump page's Sensor row).
- Connected, Not connected — PumpLink's connection (shipped).
- Dexcom Share's age and words — DexcomAccount and the store's newest SHARE reading (shipped).
- The pump's alerts, meters, rows, profile and As of — PumpLink.status (shipped).

### Allowed strings
- Devices
- Session
- Sensor connection
- Pump connection
- Every Allowed string of Glucose sources, and the Pump page's shipped words: Insulin left, Battery, Control-IQ, Site and cartridge, days left, days ago, Ended, Active profile, Basal, Carb ratio, Correction, U/h, g/U, mg/dL/U, As of, Low insulin.

### Tokens
- As in Glucose sources.

### Components
No new component. The Pump page's state card ("Not connected") is retired, and nothing of the Glucose page is kept but its rows.
- Section title (the page's group label, shipped as "On your phone") — Secondary 15 in Meta, 20 dp above, 8 dp below.
- Card row (CardRow, shipped) — Current source, both Connection rows, Session, Settings' rows; 60 dp.
- Text row (CardRow with Primary text) — Forget sensor: Body 17 semibold in Primary, no value, no chevron, 60 dp; pressed and focused as CardRow.
- Confirm dialog (shipped) — Forget sensor.
- Tab bar and rail (BottomBar, NavRail, shipped) — the fifth item renamed Devices, with its new icon drawn in the shipped icon style (24 dp, 1.7 stroke).
- Pump meters, info rows, profile table, alert rows (shipped, unchanged).

### Bans
- Every ban in this page's Bans section, in design-rules.md and in Glucose sources.
- No row about one device in the other's section.
- No filled button on Devices.
- No sensor state on the tab's badge.

### Must survive
- Pump's read-only content: alerts at the top of its section; Insulin left, Battery, Control-IQ, Site and cartridge; the active profile with units in its headings; grey "As of" when not connected — m1, pump_notConnected, dv2-sensor-first, dv2-states.
- The sensor's time left, moved from the pump's card to the Sensor section's Session — m1, dv2-sensor-first.
- The badge for an alert or a pump not connected — m1, p10, dv2-states.
- "Pump not connected" on Now opening the pump's tab, and Back returning to Now — p10, the 2026-12-17 amendment.
- Pair pump and Before you pair, unchanged — m2, m3.
- Pair sensor, every state and word — gs2-pair-*.
- Glucose's Sensor row words and meanings, now on the Sensor section's Connection — gs2-glucose-*, dv2-states, dv2-more.
- Current source's words — gs2-glucose-1, dv2-sensor-first.
- The Forget sensor dialog — gs2-glucose-3, dv2-more.
- Dexcom Share's page, sign-in and three refusals; its row's words, now on Settings — dx1, gs2-share, dv2-settings.
- Settings: Watch, Tandem Source, Suggested boluses, Pre-bolus target, Glossary, Send a problem report, in that order, after Dexcom Share — s1, dv2-settings. (Suggested boluses is Suggestions since 2026-12-21, #166.)
- Now's reading's look and its 48 dp target — p12, p14, gs2-now.

### Approved screens
Locked 2026-12-20 by Connor ("Sensor first, locked").
- Devices — dv2-sensor-first; its other states dv2-states, dv2-more — locked 2026-12-20
- Settings' Dexcom Share row — dv2-settings — locked 2026-12-20
- Now's reading opening Devices, and pairing a sensor from there — dv2-path — locked 2026-12-20

## Glucose sources (issue #124), locked 2026-12-20
Status: locked 2026-12-20 by the coordinator under Connor's delegation, every screen in this section (Approved screens, Amendments). Structure approved and direction A (rows) chosen 2026-12-20.
Superseded in part by Devices (#139), locked 2026-12-20 by Connor: Glucose is deleted; Current source, and the Sensor row as the Sensor section's Connection, are on Devices; Pair sensor and Forget sensor start there; Dexcom Share opens from Settings; Now's reading opens the Devices tab. Lines this makes false are marked "Superseded by Devices, #139". Where the two sections differ, Devices wins.
Embodiment: shipped (revise). Settings, the Dexcom page and Now ship; Glucose and Pair sensor are added in the running app from its own components, as the Tandem Source page was. Built in #124 piece 6.
Stack: Kotlin and Jetpack Compose in `harmonic-ui`, Material 3 in Harmonic's colours and Inter, from `harmonic-ui/.../components` (BackTopBar, HarmonicCard, CardRow, HarmonicButton, SignInForm) and Pair pump's code boxes and step row (`pump/PairPages.kt`).
Frames: 360x780
Button sizes: 2
Pictures: `mockups/now/gs2-*.png`, drawn by `mockups/glucose.py`; the direction round is `gs1-a-rows.png` (drawn by that file at a055c7fb; its Sensor frame shows the key import since dropped). Every value is made up: no picture or test shows a key, a real sensor's name, a MAC or a real applicator code.

Glucose reaches Harmonic from three sources, in this order: the pump; the sensor directly when the pump's reading is late or no pump is connected, and a sensor is paired; Dexcom Share when the pump is late and no sensor can be asked (none paired, a pairing running, Bluetooth off or not allowed) or the sensor's last read missed, until a sensor read succeeds (ADR 124). These screens say which one gave the reading, pair the sensor, and keep the Share sign-in. The G7 keys are added when the app is built on a developer's Mac and are never committed: nothing is imported on the phone. A build without them has no direct link. No glucose alarms.

### Navigation
- Settings → Glucose → Pair sensor. Three taps from any tab. (Superseded by Devices, #139.)
- Settings → Glucose → Dexcom Share. (Superseded by Devices, #139.)
- Settings → Glucose → Pump: a switch to the Pump tab, as "Pump not connected" on Now does; Back on Pump returns to Now. (Superseded by Devices, #139.)
- Now's reading → Glucose. (Superseded by Devices, #139.)

### Screens
- Settings — the Dexcom row becomes Glucose, in the same first place in the services card. Its value: the current source ("Pump", "Sensor", "Dexcom Share") in grey; amber "No reading" while Now shows No reading. Every other row and the order stay. (Superseded by Devices, #139.)
- Glucose — owns: where the reading Now shows came from, each source's newest reading, the sensor link's condition, pairing a sensor and forgetting it. One card, then the buttons: (Superseded by Devices, #139.)
  - Current source: the source of the reading Now shows, "Pump", "Sensor" or "Dexcom Share", while Now shows a reading (old ones included); amber "No reading" while Now shows No reading. Not tappable.
  - Pump: its newest reading's age ("3 min ago"), "None yet", or amber "Not connected". Opens Pump in every state, exactly as Now's "Pump not connected" does (p10): it switches to the Pump tab as tapping the tab would, closing Settings and Glucose (the stack goes back to Now, its state saved, then to Pump), so Back on Pump returns to Now. Pump pairing lives there.
  - Sensor: grey "No keys" in a build made without the G7 keys, with Pair sensor and Forget sensor not offered (a build with the keys never shows "No keys", so the row reads as below and the screen is unchanged); "Off" while no sensor is paired; otherwise the paired sensor's newest reading's age, or "None yet"; grey "Warming up"; amber "Sensor not found", "Sensor ended", "Couldn't connect", "Bluetooth off" or "Bluetooth not allowed" while the paired sensor's link is stopped, in place of the age. "Couldn't connect" (Pair pump's word): the paired sensor was reached but could not be signed on to or gave no reading (pairing lost, sign-on refused, no reading before the search ended), or its saved key is gone. The row never shows a pairing's result: "Code didn't work" and "Couldn't pair" are Pair sensor's words only. Not tappable.
  - Dexcom Share: Share's own newest reading's age, "None yet", "Not signed in", or Share's amber words (Wrong password, Account locked, Sign-in refused), as Settings' Dexcom row read them. Opens Dexcom Share.
  - Pair sensor (primary, the screen's one filled button), in a build with the keys; with a sensor paired, Forget sensor under it (secondary). Forget sensor asks in a dialog titled "Forget sensor" with Cancel and Forget.
  Not here: the Dexcom sign-in (Dexcom Share); the pump's sensor session (Pump).
- Pair sensor — opened from Glucose (from Devices since #139); Pair pump's sibling: back bar, title, steps card, label over code boxes, the boxes' place for progress.
  - While the Dexcom G7 app is installed: "On your phone", the step "Stop the Dexcom app" with no number (it is the only one), "Tap Force stop", Open (its App info page). Gone when it is not installed.
  - "Applicator code" over four boxes and Android's digits-only keypad, no autofill. The fourth digit starts pairing. The earlier sensor stays paired until the new one is paired, and is not read while pairing runs (the pump and Dexcom Share still feed); a pairing that fails or is stopped leaves it paired; if that pairing found the paired sensor itself already bonded and removed the bond, its next read ends "Couldn't connect" until it is paired again.
  - Then, in the boxes' place and with the keypad down, a ring and the stage: "Looking for sensor", "Waiting for approval" (Android's pairing prompt), "Checking code"; the minutes since pairing began in grey beside it ("2 min").
  - Paired: the page closes to Glucose. (Superseded by Devices, #139.)
  - Pairing ends at about 11 minutes (two of the sensor's five-minute wakes) without success: "Code didn't work" if at least one sensor was found and none accepted the code, otherwise "Sensor not found". A refusal does not end the search early: another sensor nearby may be the one that refused.
  - "Couldn't pair" when the pairing cannot be completed for a reason other than the code or no sensor found: the bond is declined, fails or never completes (a refused key shows only this way), a bond another app made cannot be removed or the sensor reports one again after its removal, the sign-on stalls, the scan cannot start, or the pairing cannot be saved.
  - "Bluetooth off" with Turn on (Android's own dialog). "Bluetooth not allowed" with Open settings, after Android's permission prompt is refused or no longer shown.
  - Each of these ends shows its words in amber in the label's place and keeps the typed code in the boxes, with the keypad up and the last box outlined in Primary; backspace clears that box, and typing the fourth digit again pairs. One 56 dp primary button sits under the boxes: Try again, which pairs again with the code shown, after "Code didn't work", "Sensor not found" and "Couldn't pair" ("Code didn't work" can come from an old sensor nearby refusing a correct code, so the same code may work); Turn on after "Bluetooth off" and Open settings after "Bluetooth not allowed", with no Try again: once Bluetooth is on or allowed, pairing resumes by itself with the kept code and the page shows "Looking for sensor", as drawn in the Looking for sensor frame (no frame of its own).
  - Pairing goes on with the screen off or the app in the background; coming back shows the stage it reached. Back stops it and leaves the earlier sensor paired. No Cancel button.
- Dexcom Share — the Dexcom page renamed, opened from Glucose. Its states and words do not change; "Last reading" is Share's own newest reading. (Superseded by Devices, #139.)
- Now — the reading (number, arrow, age, or the amber dashes and No reading) opens Glucose when tapped, in every state, with a 48 dp target at least and a screen-reader action "Glucose" ("Devices" since #139). Nothing else on Now changes: no source label. (Superseded by Devices, #139.)

### States
- Settings' Glucose row: a source — grey; no reading — amber "No reading". (Superseded by Devices, #139.)
- Glucose: usual (pump feeding, sensor paired); first run (Sensor "Off", Pair sensor alone); pump late, sensor feeding; pump late, Share feeding, no sensor paired; no reading (Current source amber "No reading"); a "None yet" value (a sensor paired, no reading from it yet); Sensor "Warming up"; each amber Sensor word ("Sensor not found", "Sensor ended", "Couldn't connect", "Bluetooth off", "Bluetooth not allowed"); Dexcom Share amber ("Wrong password" drawn; its other refusals are the same row); a build without the keys (Sensor "No keys", no buttons); the Forget sensor dialog. No loading state: it reads the phone's store. (Superseded by Devices, #139.)
- Pair sensor: entry with and without the Dexcom app step; Looking for sensor; Waiting for approval; Checking code; Code didn't work; Sensor not found; Couldn't pair; Bluetooth off; Bluetooth not allowed — each amber end with the code kept.
- Now's reading: default, pressed, focused; No reading (amber dashes) as a way in.
- Dexcom Share: signed out, signed in, and the three refusals, as dx1.

### Interaction map
- Tap a row that opens a page (Glucose's Pump and Dexcom Share; Settings' Glucose) — desktop: click, or Enter on focus. (Superseded by Devices, #139.)
- Tap the reading on Now — screen reader: the action "Glucose". (Superseded by Devices, #139.)
- Back or predictive back on Pair sensor stops pairing. Back or Cancel closes the dialog. No swipes or long presses.

### Glossary
- Glucose — the Settings row and page that say where readings come from and pair the sensor. (Superseded by Devices, #139.)
- Current source — the source of the reading Now shows.
- Pump — readings the pump passes on from the sensor.
- Sensor — the G7 read by the phone itself.
- Dexcom Share — readings from Dexcom's servers, with the Dexcom sign-in; also its page.
- Pair sensor — finds a new sensor by its applicator code and signs on; once it is paired, it replaces any earlier sensor. Also the page.
- Forget sensor — drops the paired sensor; the phone stops reading it.
- Forget — the dialog's button for Forget sensor.
- Cancel — closes the dialog without acting.
- Applicator code — the 4-digit code on the sensor's applicator.
- Warming up — the sensor's first readings are not ready yet.
- Looking for sensor — pairing is searching for a sensor.
- Waiting for approval — Android's pairing prompt is up.
- Checking code — the sensor is checking the applicator code.
- Code didn't work — pairing's search ended, at least one sensor was found, and none accepted the code. Pair sensor only.
- Sensor not found — no sensor answered in time.
- Couldn't pair — the pairing could not be completed for a reason other than the code or no sensor found: the bond was declined, failed or never completed, a bond another app made could not be removed or the sensor reported one again after its removal, the sign-on stalled, the scan could not start, or the pairing could not be saved. Pair sensor only.
- Couldn't connect — the paired sensor was reached but could not be signed on to or gave no reading (pairing lost, sign-on refused, no reading before the search ended), or its saved key is gone. Pair pump's word, reused.
- Sensor ended — the sensor's session is over.
- Bluetooth off — the phone's Bluetooth is off.
- Bluetooth not allowed — Harmonic lacks Android's Bluetooth permission.
- None yet — no reading from that source so far.
- Off — no sensor paired.
- No keys — this build of the app was made without the G7 keys, so the phone cannot read the sensor itself.
- Not connected — the pump is not connected.
- Not signed in — no Dexcom account signed in.
- Wrong password — a Dexcom refusal, shipped (dx1), shown on Glucose's Dexcom Share row (on Settings' Dexcom Share row since #139).
- Account locked — a Dexcom refusal, shipped (dx1), shown on Glucose's Dexcom Share row (on Settings' Dexcom Share row since #139).
- Sign-in refused — a Dexcom refusal, shipped (dx1), shown on Glucose's Dexcom Share row (on Settings' Dexcom Share row since #139).
- No reading — no reading for 30 minutes, as on Now.
- Turn on — opens Android's dialog to turn Bluetooth on.
- Open settings — opens Harmonic's Android app settings.
- Open — opens the Android page for a step.
- Try again — pairs again with the code in the boxes.

### Served vocabulary
- Current source — the source of the reading Now shows: PUMP, SENSOR or SHARE (the store's source column, piece 3; SENSOR from piece 4c).
- Pump and Dexcom Share ages and None yet — the store's newest reading per source (piece 6 reads it). Sensor's age and None yet — SensorDirect's last reading time for the paired sensor, kept in the store or not (piece 6 reads it).
- Not connected — PumpLink's connection (shipped).
- Not signed in, Wrong password, Account locked, Sign-in refused — DexcomAccount (shipped).
- Off — SensorDirect: no sensor paired (4b).
- No keys — SensorDirect: this build has no G7 keys (4b, from the build-time key file).
- Glucose's Sensor row (the Sensor section's Connection on Devices since #139): Warming up, Sensor ended, Sensor not found, Couldn't connect, Bluetooth off, Bluetooth not allowed — the paired sensor's SensorDirect.state: warming up; sensor ended; not found; the sensor was reached but could not be signed on to or gave no reading, or its saved key is gone; Bluetooth off; no permission (Bluetooth off and Bluetooth not allowed 4b; the rest 4c). Idle, searching, signing on and reading show the age.
- Pair sensor's ends: Code didn't work, Sensor not found, Couldn't pair, Bluetooth off, Bluetooth not allowed — pair(code)'s result: wrong code (search ended, a sensor found, none accepted the code); not found; bond declined, failed or never completed (a refused key shows only this way, per 4a), another app's bond not removable or reported again, sign-on stalled, scan could not start, or pairing not saved; Bluetooth off; no permission (4b). A failed or stopped pair() leaves the earlier sensor paired, and it is read again once pairing ends; it is replaced only on success.
- Looking for sensor, Waiting for approval, Checking code — SensorDirect's pairing stage (4b).
- Minutes since pairing began — SensorDirect's pairing start time (4b).
- Stop the Dexcom app — whether the Dexcom G7 app (package `com.dexcom.g7`, still to confirm on Connor's phone; mobile's manifest queries it) is installed; needs a `<queries>` entry in mobile's manifest (piece 6).

### Allowed strings
- On your phone
- Tap Force stop
- min ago
- min
- Watch — a shipped Settings row, drawn unchanged
- Connected — a shipped Settings value, drawn unchanged
- Tandem Source — a shipped Settings row, drawn unchanged
- Suggested boluses — a shipped Settings row, drawn unchanged
- On — a shipped Settings value, drawn unchanged
- Pre-bolus target — a shipped Settings row, drawn unchanged
- Glossary — a shipped Settings row, drawn unchanged
- Send a problem report — a shipped Settings row, drawn unchanged
- Settings — the shipped page title
- Now — shipped Now words, drawn unchanged
- Day
- Insights
- Overview
- On board
- Basal
- Bolus
- Log carbs
- U
- U/h
- Account — shipped Dexcom page words, drawn unchanged
- Last reading
- Sign out
- Sign in
- Username
- Password

### Tokens
- Source: `harmonic-ui/src/main/java/com/harmonichq/ui/theme/Color.kt` and `Theme.kt`.
- Colour: Canvas #0F0D0B, Surface #221E1B, Rail #2B2622, Rule #3F3833, Ink #F2EDE2, Meta #A49C90, Primary #7AA8E6, OnPrimary #0D1522, Amber #D7A75C.
- Type: Inter. Title 22 semibold, Body 17, Button 17 semibold, Secondary 15 in Meta, Label 12 in Meta.
- Sizes: screen button 56 dp, 16 dp corners; step Open and dialog buttons 48 dp; card 16 dp corners; card row 60 dp; code box 60 dp tall, 12 dp corners; side margin 20 dp.

### Components
Inventory for direction A. Shipped components are reused unchanged, their pressed and focused states included (not redrawn here); two are new.
- Card row (CardRow, shipped) — states: default, pressed and focused when it opens a page; value grey or amber, never colour alone (the words differ); chevron only when it opens a page; fields: the row names and values above; size: 60 dp, Body 17 name, Secondary 15 value.
- Screen button (HarmonicButton, shipped) — states: default, pressed, focused; primary (Pair sensor, Try again, Turn on, Open settings, Sign in) or secondary (Forget sensor, Sign out); size: 56 dp, Button 17, 16 dp corners.
- Step row with Open (Pair pump's, shipped) — states: default, pressed; size: Open 48 dp, Inter 15 semibold.
- Amber line (shipped) — Secondary 15 medium, Amber; in the code label's place on Pair sensor, as on Pair pump.
- Code field, four boxes (new: Pair pump's six-box CodeField with its length as a parameter) — states: empty, typing (the next box outlined in Primary), full with the code kept after an amber end, the last box outlined, backspace clears it; size: 60 dp boxes, 12 dp corners, 8 dp apart; Android's number-password keyboard.
- Progress row (Pair pump's "Connecting", shipped) — ring 24 dp, stage Body 17, minutes Secondary 15; 60 dp, in the boxes' place.
- Confirm dialog (new; none ships yet) — Material 3 AlertDialog in Rail with 28 dp corners over a scrim; title 22 semibold; Cancel and the act's button, text buttons in Primary, 48 dp; Back or Cancel closes it.
- Now's reading as a button (revised) — states: default, pressed (a light tint over the number and age), focused (Primary outline); target at least 48 dp (it is far larger); screen-reader action "Glucose" ("Devices" since #139).

### Bans
- Every ban in this page's Bans section and design-rules.md.
- No key text, MAC, real sensor name or real applicator code on any screen, in a picture or in a test; pictures show made-up digits.
- No sentence about how long pairing takes; the minutes carry it.
- No source label on Now.

### Must survive
- Settings: Watch, Tandem Source, Suggested boluses, Pre-bolus target, Glossary, Send a problem report, in that order — s1, ts1, gs2-way-in. (Superseded by Devices, #139.)
- Dexcom Share's sign-in and signed in — dx1, gs2-share.
- Dexcom Share's three refusals, with their words — dx1.
- The Dexcom refusal words, moved from Settings' row to Glucose's Dexcom Share row — dx1. (Superseded by Devices, #139.)
- Now's reading: number and arrow; low in red; old in grey with an amber age; amber dashes over No reading — p12, p14, gs2-way-in, gs2-now.
- Pair pump and Before you pair, unchanged — m2, m3.
- "Pump not connected" and Glucose's Pump row both opening Pump — p10, gs2-glucose-1. (Superseded by Devices, #139.)
- Pump's Sensor row, unchanged — m1. (Superseded by Devices, #139.)

### Approved screens
Locked 2026-12-20 by the coordinator under Connor's delegation of design decision authority ("you have design decision and merge authority"), with his "I don't care actually" on direction; not Connor's own "locked".
- Settings' Glucose row — gs2-way-in — locked 2026-12-20 (Superseded by Devices, #139.)
- Now's reading — gs2-now, gs2-way-in — locked 2026-12-20
- Glucose — gs2-glucose-1 to gs2-glucose-4 — locked 2026-12-20 (Superseded by Devices, #139.)
- Pair sensor — gs2-pair-1 to gs2-pair-3 — locked 2026-12-20
- Dexcom Share — gs2-share, dx1 — locked 2026-12-20

## Notification chart (issue #137), locked 2026-12-20
Status: locked 2026-12-20 by the coordinator under Connor's delegation ("the notification thing is all your calls"), not Connor's own "locked".
Embodiment: shipped (revise). `StatusNotification` gains the chart. Everything the Must survive list names keeps working.
Stack: an Android notification. Collapsed and expanded are `DecoratedCustomViewStyle` RemoteViews layouts of TextViews and an ImageView holding a bitmap drawn with `android.graphics.Canvas`. No new dependency.
Frames: 360 dp wide (Samsung S22); dark shade, light shade, lock screen.
Pictures: `mockups/now/nc1-*.png`, drawn by `mockups/notification.py`; every value is made up. Structure, rulings and critique: `mockups/notification-chart-structure.md`.

The standing notification shows the reading as Now does and, expanded, the last 3 hours as dots between the 70 and 180 lines. It stays silent, stays on this phone and never reaches the watch.

### Screens
- Collapsed: the app icon; the app's own row in the 48 dp Android gives a decorated custom view: the number and arrow (24 sp), on a chip when high or low, or dashes over "No reading"; "Pump not connected" in small ink after a yellow dot under them when it is; on the right a sparkline of the same 3 hours (140 by 40 dp, fitted to the width left): the same dots smaller, the 70 and 180 lines, the newest reading's ring, no numbers or times. Android's age and expander. On board shows only expanded.
- Expanded: Android's header ("Harmonic · 3m"); a row with the number and arrow (34 sp) on the left and On board (12 sp label over 17 sp value) or "Pump not connected" after a yellow dot on the right; then the chart, the content width (about 304 dp) and 116 dp tall.
- Chart: 3 hours, ending at the time it was drawn. The 70 and 180 lines dotted in target green with their numbers on the right, and four times along the bottom, all 12 sp in Meta. One dot per stored reading, 2.6 dp in radius, in Dexcom's green, yellow or red by range (yellow dots outlined on a light card), never shifted. The newest is Now's ring (a white 4 dp dot with a 2.4 dp ring in its range colour and a 7.5 dp halo). The y range is Now's (`GlucoseChart`): 50 to 220, widened to the lowest reading −10 and the highest +10, with `<40` plotted at 40 and `>400` at 400. The picture's description for screen readers is Now's, "Glucose, 3 hours"; the number is a picture described as the number, and On board is text (amended 2026-12-23).
- The card is Android's own, light or dark with the phone's theme. The notification takes Dexcom's G7 colours (`CardPalette`): a high number and arrow sit on a yellow chip (#FFCC3D) with black text, a low one on a red chip (#D5272F) with white text, the same in both themes; in range is plain ink and Old plain grey, each the theme's; the chart's dots are Dexcom's yellow, red and green; warning words are ink after a small yellow dot. Yellow is never text on a light card.
- Contrast exception (Connor's choice of Dexcom's colours, 2026-12-21): on a light card the chart's yellow and green dots and the yellow chip's edge are below the 3:1 this page asks of things that are not text. Measured on the emulator's light card (#DADBE5): yellow 1.09:1 (its darker ring 1.89:1), green 2.14:1, red 3.66:1. Text on the chips (black on yellow 13.96:1, white on red 5.05:1) and all words on both cards meet 4.5:1 (light: ink 12.42:1, grey 4.87:1; dark card #151721: ink 15.29:1, grey 6.58:1). On the dark card every dot and chip meets 3:1 (red 4.85:1, green 10.19:1, yellow 11.86:1; the red chip's edge 3.54:1).
- Not here: insulin left, battery and cartridge (Devices, #139; was Pump), buttons, the pump status title, an urgent level (Now has none), a setting for the span.

### States, and the frames the build is checked against
- In range — nc1-usual (collapsed and expanded, both shades), nc1-lock.
- Low (under 70), High (over 180) — nc1-low-high, nc1-lock.
- `<40`, `>400` (Dexcom's LOW and HIGH, as Now prints them) — nc1-bounds.
- Old (10 to 30 minutes): the number and arrow in Meta, with no chip; the last dot solid, then a dotted trail to a hollow ring at the right edge, as on Now — nc1-old-none.
- No reading (over 30 minutes, or none): ink dashes over ink "No reading" after a yellow dot, collapsed and expanded; no age; earlier dots and the trail stay — nc1-old-none, nc1-few-never.
- Pump not connected: "Pump not connected" in ink after a yellow dot, in On board's place; the reading still shows from the sensor or Share — nc1-pump-gap.
- Gap (readings more than 15 minutes apart): nothing is drawn there — nc1-pump-gap.
- Few readings: only the dots there are — nc1-few-never.
- Sensor warming up: no state of its own; it reads as No reading, as on Now — nc1-few-never.
- Light theme — the notification pictures' `_light` twins (the frames show only the old dark card).

### Behaviour the build is checked against
- Channel: a new channel, named Harmonic, of default importance with no sound, vibration, lights or badge. The current `harmonic-status` channel is deleted on the first build, as ControlX2's is. It alerts once, is local only, ongoing, category service, priority below HIGH, and has public visibility on the lock screen.
- Redraw: the chart picture is drawn only when a reading is kept (the feed's `changes`, which already reposts), and when the reading turns old (10 minutes) or becomes No reading (30 minutes). Those two are noticed at wakes the app already makes: the feed's own late asks and the 5-minute pump refresh. The notification sets no timer or alarm of its own.
- Age: Android's header time, `setWhen` set to the newest reading's time and shown; Android keeps it current without a post. Hidden with No reading.
- Nothing new: a post is skipped unless something it shows changed. The key is the newest reading's time, its level (in range, low, high, old, none), On board and the pump's connection, not the title and text alone.
- Cost, to measure and report in the build's pull request: the pictures' size in bytes (four since 2026-12-21; 2,256,240 bytes at 2.625× on the emulator; drawing at 2× is allowed if it measures better and still looks sharp), the time to draw it, and posts per day over a normal day (expected about 288, one per reading, plus the old and No reading changes).
- Tap opens the app. Expand and collapse are Android's.

### Amendments
- 2026-12-23 Connor, on his phone: "arrow and text in notification silly compared to in app". Android draws a notification's words without the app's fonts, so the number showed in the phone's thin font and the arrow as a small character. The number (Inter SemiBold) and Now's own arrow icon, turned by the trend, are now one picture, tinted as before, and described to screen readers as the number. The other words are in the phone's font, the ones that were Inter Medium or SemiBold in its medium weight. The notification pictures draw the views as the shade does, without the app's fonts.

### Words
On board, No reading, Pump not connected, U; the reading as Now prints it (`<40`, `>400`); 70, 180 and the chart's times; Android's age. Nothing new for the Glossary.

### Served vocabulary
- Number, arrow and level — `Glucose.feed().latest()` under NowModel's rules (`numberOf`, `rangeOf`, `OLD_AFTER_MS`, `NONE_AFTER_MS`, `arrowDegrees`).
- Dots — `GlucoseFeed.since(now − 3 h)`.
- Age — the newest reading's `timeMs`, rendered by Android.
- On board — the pump's `ControlIQIOBResponse`, in hundredths, as Now prints it.
- Pump not connected — PumpLink's connection.

### Must survive
- No sound, vibration, lights or badge; alert once; local only; ongoing; category service; priority below HIGH, so Garmin Connect forwards nothing — `StatusNotificationTest` (its channel assertions change to the new channel and importance).
- Posted again when Harmonic's notifications are allowed again — `StatusNotificationTest`.
- No post when nothing shown changed — `CommService.updateNotification`.
- Tapping it opens the app.

### Bans
- Every ban in this page's Bans section and design-rules.md.
- No sound, vibration, heads-up or watch forwarding, in any state.
- No timer or alarm of the notification's own.
- No real readings in a picture or test.

### Approved screens
Locked 2026-12-20 by the coordinator under Connor's delegation ("the notification thing is all your calls"); not Connor's own "locked".
- Collapsed — nc1-usual, nc1-bounds, nc1-old-none, nc1-pump-gap, nc1-few-never — locked 2026-12-20; amended 2026-12-21: the collapsed card is the app's own view (number, arrow and a sparkline), not Android's standard template, checked against the notification pictures' `collapsed` frames.
- Expanded — nc1-usual, nc1-low-high, nc1-bounds, nc1-old-none, nc1-pump-gap, nc1-few-never, nc1-lock — locked 2026-12-20

## Pump history notice (issue #179), locked 2026-12-21
Status: locked 2026-12-21 by the coordinator under Connor's delegation of notification decisions
Embodiment: one Android notification, in Android's standard template. No screen changes.

Pump history is a record the pump connection and boluses do not need. When the phone cannot use its history file, this says so once; everything else goes on.

### Words
- "Pump history is unavailable". The text says why, then what still works:
  - Newer version: "It was saved by a newer version of Harmonic. Install that version to get it back."
  - Cannot open: "Its file could not be opened, and has been left as it is."
  - Cannot write: "It could not be saved. The phone may be out of storage."
  - Then, for each: "The pump connection and boluses still work. Suggested boluses are off until history is back."
- "Pump history was damaged": "The damaged file was kept, and history is being read from the pump again. The pump connection and boluses still work. Suggested boluses are off until history is back." (its last sentence added 2026-12-21, approved by the coordinator under the same delegation)

### Behaviour
- Channel: its own, named Pump history, of low importance: it shows in the shade with no sound or vibration, and he can raise it himself. On this phone only, so it never reaches the watch.
- Once per failure, remembered across restarts; with notifications off, it is said once they are on and the app starts again. The same failure after history worked in between is a new one.
- He can swipe it away. Tap opens the app. No buttons.
- Unavailable goes as soon as history is available again, also while the app runs: for a full disk, when a fetch has the pump's missing records, also after a restart. Damaged goes at the next start.

### Approved screens
- The notification, every case under Words — locked 2026-12-21

## Review findings, 2026-12-16 (cold critique, one pass; 12 findings)
Fixed in the pictures: the old-reading dot now sits at its number; Pump's 7:30 AM carb ratio matches the Bolus recap; the Open buttons are 48 dp.
Open, to take to Connor one at a time:
1. DONE. Now after "No answer from pump" is closed: "Looks good". Check again takes Bolus's place until the pump answers; the last-bolus cell reads "No answer" in amber over the units asked for. Picture: `mockups/now/p15-unsure.png`, right. (Amended 2026-12-22, #238: "No answer" stands on the bolus card; the cell is gone: [now.md](now.md).)
2. DONE. Bolus panel's blood sugar when the reading is old or missing: "yeah, that's good". Old (up to 30 minutes): filled in, with its age in amber beside it. No reading: amber "No reading" in the box, dose from carbs alone, and he can type a value. Picture: `mockups/now/p16-bg.png`.
3. Lows count on Day against the panel's "1 of 2", and questions about other days.
4. Peak and Nadir on Insights: a level in one place, a rise or fall in another.
5. Carb ratio and correction factor written "1:34" on Pump, "1 U per 34" in the recap.
6. Basal estimate's triangles have no key entry.
7. Meal on Day, Food on Overview; where Override goes on Day.
8. Pairing: connecting, could not connect, the 16-character field; Pump when not connected.
9. The notifications: pump connection, and a bolus being delivered.
10. Today on Day, ending at the current time.
11. Whether On board counts a bolus while it is being delivered.

2026-12-16 Connor, delegating the rest: "I think I've made enough decisions. I I think I trust you at this point to get these all rendered. let's let's get building". And on organizing the work, "with raising to me for testing as needed for as a human": "I'm leaving that up to you." Findings 3 to 11 are the coordinator's to settle under this page's rules; looks he approved stay as they are.

## Details settled by the coordinator, 2026-12-16, under Connor's delegation
- Lows and Rises count every unanswered question, not only the open day's, as on the website. The row's number always equals the panel's total, and each question prints its own date and time.
- Peak and Nadir are always a glucose level, as the glossary defines them. The difference from Typical sits beside the level as ▲ or ▼ with its amount, and is never labelled Peak or Nadir by itself. This corrects the closed rows on Insights.
- Pump's profile table puts units in its column headings (U/h, g/U, mg/dL/U) and plain numbers under them, so a correction factor cannot be read as a carb ratio. The Bolus recap keeps "1 U per 10 g" and "1 U per 34".
- Basal estimate's key gains one entry for its triangles: "Suggested", ▲ to raise and ▼ to lower.
- Meal (Day) and Food (Bolus review) both stay: the glossary defines them as different amounts. An overridden bolus for carbs is a Meal on Day.
- Pairing: after the last digit, "Connecting" in the same place as the boxes, no button. Success returns to Pump (to Devices since #139). "Couldn't connect" in amber, with Try again. The 16-character code is one wide field with the letter keyboard, split in fours as it is typed.
- Pump when not connected: an amber "Not connected" row on top that opens Before you pair; the last known values stay, grey, under "As of 2:10 PM". (Superseded by Devices, #139.)
- Connection notification (silent, cannot be dismissed): the reading, its arrow and age, then On board. The words match Now for old, missing and not connected. (Replaced 2026-12-20 by Notification chart, #137: the age is Android's own header time, and the notification gains a 3-hour chart.)
- Bolus notification while one is delivering: "Bolus 6.70 U", "Sent to pump", and Cancel bolus. It follows the panel's words for canceling, canceled, no answer (Check again) and a cancel with no answer (Try again).
- Today on Day ends at the current time: the line stops there and the rest of the chart is empty.
- On board on Now always prints what the pump reports. Nothing is added to it while a bolus runs; the cell beside it says the bolus was sent. (The Bolus recap's On board is what the calculator took off: 2026-12-17.) (Amended 2026-12-22, #238: the card says it; the cell is gone, and On board is beside the reading: [now.md](now.md).)
- Overview's states the pictures do not draw are carried over from the website, 2026-12-17: before the engine's first answer, the window switch over three empty cards, with no spinner and no words; a figure the engine does not serve prints "–" alone, and a figure with nothing in the period before prints without ▲ or ▼; a card with nothing in it keeps its title and reads "No data" in the label colour where its chart or table goes. Each window keeps its last answer, so a switch never shows the empty cards again. Picture tests: `overview_waiting`, `overview_noPrevious`, `overview_noData`. (Amended 2026-12-23, #158: Basal estimate reads "No data" only when its window has none. Until that window's first estimate is worked out, the ring over "Processing data" stands in the chart's place, at its height: `overview_basalWaiting`.)
