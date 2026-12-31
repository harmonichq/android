# Food (#431) — design lock
Status: locked 2026-12-30 by Connor, and built. Revised for the food QA pass (#443), and that locked 2026-12-30 too: each line that says (QA)
Embodiment: shipped (revise). It amends [harmonic-app.md](harmonic-app.md) on the tab bar, Devices and Settings
Stack: Jetpack Compose with the app's own components
Frames: 360x780

Dark, normal text size, in dp.

**What it is for.** Connor decides what he can still eat today: for dinner, for snacks, and after what he has burned.

What SparkyFitness serves for it was read from its source at v1.14.1. What is left is the server's own `remaining`, never worked out here.

## Navigation
- Tabs: Home (was Now), Glucose (was Day), Food (new), Insights (unchanged), Trends (was Overview). Each tab's title follows its name. Home gets a house icon.
- Devices — opened from Settings, its first row. Tapping the reading or "Pump not connected" on Home still opens it.
- The red "!" for a pump alert or a pump that is not connected goes from the Devices tab to the gear, on every tab. Settings' Devices row then says "Pump not connected" or "Pump alert" in amber, and nothing otherwise. (`fd17`, `fd18`)
- Devices has Back in place of its gear, to where it was opened from. (`fd19`)

## Only for someone who set it up
- Connecting SparkyFitness in Settings is what turns food on, and disconnecting it turns food off. There is no switch besides (design).
- Not connected: no Food tab, so four tabs. (`fd20`, `fd21`) Devices stays in Settings either way, so it has one place (design).
- Meal and Candy are already hidden then, as [meal.md](meal.md) and [candy.md](candy.md) lock.
- Claude's row in Settings, shown today to everyone, is hidden too: it only reads meals. SparkyFitness's row is the one that stays, as the way in.

## How the calories work
All of it is SparkyFitness's own, by the settings he has there. Harmonic adds no rule of its own.
- **Goal** follows the watch: the day's burn less the cut he set. A day with more exercise has a higher goal.
- **Remaining** is the goal less what he ate.
- **Meals have no budget here.** SparkyFitness has one for each; Harmonic does not show it.
- **Deficit** is the day's burn less what he ate. It is a figure only once the day is over. While the day runs, what is left already has it taken off, and the bar's hatched end shows it.
- **While the day runs** the burn is SparkyFitness's estimate for the whole day: resting, workouts so far, and the larger of his other activity so far and his usual. So on a quiet day the goal stays too high until the day is over.

- **The burn** is the server's `maintenance.calories`, the whole day's. "Burned" on an earlier day is the same figure. The server's `burned` is another and is not used. SparkyFitness always sends a goal, its own default when he set none.

## Screens (structure approved 2026-12-29)
- **Food** owns one day's food and calories, today first. From the top (`fd10`, `fd11`):
  - One card that stays on screen while the rest scrolls: calories left, the largest figure, over one bar. The bar runs to the burn: eaten, then what is left up to the goal's line, then the deficit, hatched. On an earlier day the hatching starts at what he ate. When he ate more than the burn, the bar runs to what he ate and has no hatching. (`fd13`, `fd7`)
  - Each part of what he ate has its grams and its name in the bar, "146 g" over "Carbs". A part too narrow for its words has none. A tap anywhere on the card opens it in place: eaten, goal and estimated burn over the bar, then a line each for Protein, Carbs and Fat, "70 of 150 g". It starts closed, and stays as he left it while the app runs. Carbs and fat over their goal show the excess in amber. Protein does not. (`fd22`, `fd23`)
  - Once the meals are scrolled the closed card is one line: the number, a short word ("724 left", "253 over") and a thin bar with no words. Back at the top it is whole again. A tap opens it there too, and an open card stays open. (`scrolled`)
  - Carbs is the app's food teal, `Meal` (`#86BDBD`), as on Log carbs. Fat is its `Meta` (`#A49C90`). Protein is `#6F93C8`, a duller blue than `Primary`, which means a tap. What was eaten is split in them by where its calories come from: 4 a gram of protein and carbs, 9 of fat, scaled to the calories listed. Calories with no grams of any are `Handle` (`#6B6259`). On the day's bar, what is past the goal is amber. (design)
  - Each meal he has eaten, in SparkyFitness's order, in one card: its name, its calories and a bar that is always full, showing only the split. A meal with nothing in it is not listed. A tap opens it in place, one meal at a time: its calories and bar give way to a table like Meal's, with Cal, Carbs, Protein and Fat for the Total, in bold, and then for each food. (`fd11`)
  - Blood sugar, last and apart from snacks, with its calories and no bar, only on a day with one. Opened, it has the same table. It counts in the day's calories, bar and lines. A candy still waiting to be sent does not, until SparkyFitness has it.
  - Meal, which opens the shipped Meal.
- **Over the goal:** "253 calories over" in amber. (`fd8`) (design)
- **An earlier day,** reached as on Glucose, leads with "1,016 calorie deficit", or "calories over the burn" in amber when he ate more than it. Opened, it says "burned". Its Meal button opens Meal for that day (#443, locked 2026-12-30; it had none). Over the goal but under the burn, the number stays white and the bar's excess is amber. With nothing logged it says "0 calories eaten", with no hatching: an empty diary is not a fast. (`fd7`) (design)
- **A food,** opened by a tap on it, owns correcting its amount, meal, day, time and figures, and deleting it. (`fd4`)
- **A saved meal** is one row. Its panel owns its foods, how much of it he had, its mealtime, day and time, and deleting it whole. A food in it opens with Back to it and has no mealtime, day or time of its own. After a change that did not go through, Back goes to the day, read again, since the meal may be another by now. (`fd5`, `fd12`) (design)
- **Correcting:** Amount is a number, with its unit beside it. Another amount scales the figures; one he types stays. Save lights once something differs and no box is empty. The whole row takes the tap. The order is Meal's own: Calories, Carbs, Protein, Fat. (design)
- **How much of a saved meal:** All, 1/2, 3/4, 1 1/2 or Other, which he types. The foods and the calories in the panel are of that share at once, and a food does not open while a share, meal, day or time is picked for the whole. (`fd24`) (QA)
- **A saved meal's changes** wait for Save, as a food's do. Until something differs the button is Done, which only closes. This replaces a mealtime that changed as soon as he picked it: with a share to pick beside it, a tap there would have closed the panel and lost the share. (`fd5`) (QA)
- **Day** opens Food's calendar, up to today. **Time** opens the phone's own picker, as on Glucose. With no time in SparkyFitness it is a dash. The day's calories go with the food to the other day. (QA)
- **Eat again,** over Delete and Done, opens Meal with the saved meal's foods as its rows, at the clock's mealtime. Nothing is saved until he saves it there. A meal under "Not finished" still waits after it. Only a meal from Eat again that he changed and left unsaved takes the place of a typed one. One he spoke into the watch waits beside it. A save that is under way or failed comes first, and then nothing is added. It is not there while anything is picked, nor when SparkyFitness lacks a figure of one of the foods or has it in an amount that cannot be worked out. (`fd5`) (QA)
- **Harmonic's own carbs:** while what is on the panel comes to other carbs than the one entry Harmonic has for the meal, a gray line under the title says "Harmonic still has 45 g". There is a line only when Harmonic has a single entry of exactly the meal's carbs, from its time to 2 hours after. (`fd24`) (QA)
- **Undo:** Delete closes the panel and takes the row away, and the bar Home has for a pre-bolus stands above Meal for 10 seconds: "Apple deleted", Undo. SparkyFitness is asked after them, also when he has left Food, and the calories stay its own until it has done it. If that fails, the row is back and the bar says why. If Android ends the app before then, nothing was deleted. (`fd25`) (QA)
- **Units:** a meal's calories say "cal", so that "48 cal" beside Blood sugar is not read as a glucose. In a saved meal's panel a food has its carbs after its amount, "2 slices · 42 g carbs", and the amount alone without a figure for them. On the day it has its amount alone, since the table has the carbs. (`fd11`, `fd5`) (QA)
- **Fiber** is one gray figure under Fat, when the entry has it. It goes with the amount and cannot be typed. Carbs stay total carbs, with nothing taken off. (`fd4`, `fd12`) (QA)
- **The calendar** has six weeks in view and a dot for each day with something logged: amber when that day's own page has its figure in amber, gray otherwise. Every day up to today opens, also when SparkyFitness gave no dots, and nothing is said of that. (`fd26`) (QA)
- **Which day:** a tap on Food's tab, from another tab or on it, shows today. A day he opened stays while he goes into a panel or Settings and back. (QA)
- **Delete** asks nothing first. While SparkyFitness is asked, the panel takes no second tap. A food he changed does not open again until the day has been read since. If a change does not go through, the panel stays as he left it and says why in amber, in Meal's words. That is so too while the day shows "Can't reach SparkyFitness". (design)
- **Food is read** when he opens it, comes back to the app, picks a day, and after a save, a correction or a candy written. (design) Once a day is there, the one before it is read too, for the usual swipe, and a failure of that says nothing. (QA)
- **Meal** also says what is left of the day at its top, "724 calories left", or "253 calories over" in amber. The line is not there while that is not known. (`fd6`) (design)
- **SparkyFitness not reached:** the last figures it gave stay, with the number and the figures the card opens to in gray and the bars, with their words, in color, with "Can't reach SparkyFitness", the time they are from and Try again, all in the part that stays on screen. A day never read says it alone. Meal stays. (`fd14`, `fd15`) (design)
- **Being read, with nothing to show yet:** the app's ring. Figures already there stay until new ones land. (design)
- **No burn known,** when SparkyFitness has no resting burn for him: the bar runs to the goal, and opened, the burn is a dash. An earlier day then leads with the calories eaten. (`fd16`) (design)
- **A goal that is not under the burn** has no hatched part. (design)
- Correcting or deleting a food changes SparkyFitness only, never the carbs in Harmonic.

## Not in it
- A list of workouts, reports, habits, check-ins, meal plans.
- Meal budgets. Changing goals or the cut. They stay in SparkyFitness, whose call for it replaces every goal at once.

## Amendments
- 2026-12-29 Connor, on the tab bar: "Yes, Food takes Devices' tab, Devices goes in Settings". He was told the cost: insulin left and battery take two taps instead of one, and the "!" is smaller on the gear.
- 2026-12-29 Connor, on the calorie goal: "I don't want to build anything too custom for calorie counting in our app". Then, offered a flat goal: "Why not just use the watch? I trust the watch. And on days where I exercise really heavily, I'll just happen to show a larger deficit. Which, you know, I may eat most of it back, I might not. But either way, I want to maintain that deficit."
- 2026-12-29 Connor, on the structure of the screens: "yes. One caveat is that this should be somethign the user can enable, and I think all five (six?) tabs need to be re-named considerign this new direction. And the user shoudl not see this tab if they haven't set it up, this is pretty niche. Same for the "meal" button and all these other sparky integrations".
- 2026-12-29 Connor, on the tab names: "should Now be Home?", then, to Home, Glucose, Food, Insights and Trends: "yes, use those names and draw the Food screen".
- 2026-12-29 Three directions were drawn: one bar with every food listed (`fd1`), meal by meal (`fd2`) and the next meal first (`fd3`). Both reviewers found that only the second shows each meal's budget and the day at once. It was drawn again with the first one's bar.
- 2026-12-29 Connor, before seeing it: "Keep them tight, always visible calorie number, but keep it sleek. Dials for the other macros. This screenn might end up a bit dense, that's okay."
- 2026-12-29 Two reviews of the merged screen. The design reviewer: flow 9, hierarchy 9, type 8, alignment 7, controls 8, drill-downs 8, chart 7, wording 8. The newcomer: flow 8, hierarchy 9, type 8, alignment 7, controls 7, drill-downs 8, chart 6, wording 7. Fixed since: excess shown on the dials and meal bars, "Surplus", no mealtime on a part of a saved meal, spacing and edges. It has not been scored again.
- 2026-12-29 Not taken: another name for Blood sugar, which is his category's; an explanation of why the meals' budgets left can be more than the day has left, which is no microcopy; calories on Meal's lists, whose lock leaves figures out.
- 2026-12-29 Connor, on each meal's foods, folded or always shown: "Keep them folded".
- 2026-12-29 The design reviewer's last round, on the main screens: flow 9, hierarchy 9, type 9, alignment 9, controls 8, drill-downs 9, chart 9, wording 8. "Ready to lock" once the states around them were settled: they are, above. Not taken: a screen for no goal set, since SparkyFitness always sends one.
- 2026-12-30 Connor, asked for "locked": "hmm, tighter up top? and what does "deficit aim 500" mean that seeems kindn of weird". The words are gone from today and from earlier days, the three figures moved beside the large one, and the dials are 64 dp, not 72. The part that stays on screen went from 116 to about 76 dp. Not reviewed again.
- 2026-12-30 Connor, on that round: "color coded rings? nicer fill bar? seems really barebones atm". Then: "I didn't dislike the way you had laid out the estimated burn etc I just thought "500 deficit aim" was clunky as fuck way of wording it". Then, on lavender, teal and pink: "less cutesy colors?" So the three figures are back under the bar, "for a 500 deficit" says it, the colors are muted, and the dials and the meals each have a card. Not reviewed again.
- 2026-12-30 Connor, on the colored round: "can the rings pop down when clicking the bar or something? This feels a bit heavy still". On how often he checks macros: "once in a while i think? Haven't used it yet." On the meals: "less text in general on the meals please. I don't want to be reading an onslaught of numbers". Budgets that adjust to what was eaten were talked through, then: "let's drop the per-meal budgets entirely, I think. that simplifies right?" and "yes, draw the simple version". Then: "Showing the macro split on each meal is nice though, even if the bar is just a stacked always 100%". This replaces the budgets, the "left" and "over" on meals and the always-open dials above. Not reviewed.
- 2026-12-30 The day's bar keeps the three colors while the dials are closed. In plain teal it read as carbs beside the meals' bars. (design)
- 2026-12-30 Connor, on the simple version: "is carbs color the same as the "log carbs" button", then "yes, switch it to the app's teal and match the others to fit the theme. also make it clear the macros pop down, they don't appear visually anchored to the bar that they split from." So the number, the bar and the dials share one card. Not reviewed.
- 2026-12-30 Connor: "don't you think the top part is too wordy with all the different calories numbers ?" Offered one number, with eaten, goal and burn behind the tap and no words about a deficit while the day runs: "yes let's see all that." Not reviewed.
- 2026-12-30 Connor: "good enough for a first round." Asked for the word: "Locked".
- 2026-12-30 A last review, by a fresh reviewer: flow 9, hierarchy 9, type 9, alignment 8, controls 7, drill-downs 8, chart 8, wording 9. It found no fault in the main screen's layout, and gaps in this page, which the lines on correcting, deleting, reading, an empty earlier day, no macros and a bar past the burn now fill. Fixed: the bar's right edge, the arrow's height, and the unit on Meal's line. Not taken: a lighter track for what is left, since the number and the goal's line say it.
- 2026-12-30 (#456) Connor, on an open meal, after Meal's list became a table: "could these take a denser fit as well?" On the first drawing: "the color coded rows lose their purpose here". On the one without the open meal's bar: "yes build it with no bar". So he chose the table here too, and its Total row takes the place of the meal's calories, bar and grams.
- 2026-12-30 (#456) Connor, on the top card: "I also want the top calorie count and bar to shrink a bit when scrolling, and the bar itself should be taller and hold percentages or grams or something when not scrolling". Of the drawings at rest, scrolled and open: "yes build all three". The dots under the bar and the rings are gone. The arrow stays, beside the number, since he asked on this day that it be clear that the card opens. The older drawings show both as they were.
