# Candy (#427) — design lock
Status: locked 2026-12-29 by Connor: "Locked". The phone is built. The watch is its own pull request
Embodiment: shipped (revise). It amends [now.md](now.md) and [meal.md](meal.md) on Log carbs, and the watch's `watch-app-one-screen.md` on its Log carbs
Stack: Jetpack Compose on the phone, Monkey C on the watch, each with the app's own components. Frames: 360 x 780 dp and 454 px round, dark, normal text size
Pictures: `mockups/now/cd*.png` (phone) and `cw*.png` (watch), drawn by `mockups/candy.py`, which also writes `build/candy-page.html` to tap through. Every food and figure is made up

**What it is for.** Connor treats a low with candy and says once how much he had. Its carbs count in Harmonic, and the same candy is in his food diary.

He asked for it in his comment on #427. How it looks and is worded is the design's own, which he locked whole.

## Screens
- **Log carbs, phone** owns the count: which candy, how many, the carbs, Log. (`cd1`, `cd2`, `cd3`, `cd5`, `cd14`)
- **Find a food** owns a food that is not one of his candies, for one entry. (`cd4`)
- **Candy, in Settings** owns the list and the default. (`cd7`, `cd8`)
- **Add candy** owns the name and the carbs of one piece. (`cd9`, `cd10`, `cd15`)
- **A candy** owns its name and figures, which he can change, Make default and Remove. (`cd11`, `cd17`)
- **SparkyFitness** also owns where these entries go, and how many wait. (`cd12`, `cd13`, `cd16`)
- **Log carbs, watch** owns the count and the carbs. (`cw1`, `cw2`, `cw4`, `cw5`, `cw6`)
- **The watch's list** owns a change of candy, or Grams. (`cw3`)

## Flow
1. **Log carbs opens on the default candy,** every time, with nothing typed. Opened with an amount already in it, from Carbs needed or a meal, it opens on Grams, so that grams are never read as a count.
2. **He types how many.** The button shows the carbs it will log, such as "Log 11 g": the count times the carbs of one, to the nearest gram. Two digits at most, and on the phone one decimal, for half a bar. The button says its grams for Grams too.
3. **Another candy, or Grams,** is a tap, for this entry only. On the watch he taps the top of the screen for the list. What he typed is cleared, since it counted something else. A tap on the one already chosen clears nothing.
4. **Grams** takes a plain number, as shipped.
5. **Find a food,** on the phone, puts one saved food beside his candies for this entry, counted in its servings, with no count filled in. Going back without choosing keeps the candy and the number.
6. **Meal,** on the phone, is for more than one food. It is the shipped screen. Opened from Log carbs it starts under Blood sugar, and his meals there stand under "Had before".
7. **Log** shows the grams, and what they were, such as "12 Skittles". The carbs are in Harmonic at once. The phone then puts the entry in SparkyFitness under Blood sugar, and keeps trying until it is there.
8. **Add candy:** he types a name. A tap on one of SparkyFitness's foods fills in its figures, and he says how many pieces that serving is unless SparkyFitness counts it in pieces. New takes the carbs he enters. Add is dark until every figure is there. The first candy is the default.
9. **To change a candy** he taps it, types over its name, carbs or calories, and taps Save. Save is dark until something has changed and every figure is there. Going back without Save changes nothing.

## What SparkyFitness gets
- **A candy or a food:** that food, that many, with its own figures. 12 Skittles are 11 g in Harmonic, which counts whole grams, and 10.8 g in the diary.
- **Grams, and Carbs needed's Log:** a food named Carbs, with that many grams of carbs, 4 calories a gram, and no protein or fat.
- **A saved meal's carbs:** nothing more. The meal is there already.
- A candy he has renamed or corrected goes in the diary under his name and figures from then on. What was logged before keeps its own, and the food in SparkyFitness is not changed.
- A new candy is made with its carbs, 4 calories for each gram, and no protein or fat.

## States
- **No candy yet:** Log carbs as shipped, with Find a food on the phone. The watch as shipped. (`cd14`)
- **SparkyFitness not set up:** everything as shipped, and nothing waits to be sent. Candy is not in Settings.
- **SparkyFitness not reached:** the log is as good as ever. The SparkyFitness row in Settings says "2 not sent", and its page says why, in amber, and only then. (`cd12`, `cd16`)
- **No Blood sugar category there:** the same page says Not found, and the entries wait. (`cd13`)
- **A candy whose food lists no carbs, or no count of pieces:** he fills it in. Nothing is taken as 0 g. (`cd10`)
- **A count that comes to 0 g, or over the most Log carbs takes:** Log is dark.
- **The phone is away from the watch:** as shipped.
- **A long name:** cut with "…" on the watch. `cw4` is the longest that fits.

## Words
Skittles and so on (his names), carbs each, Grams, Find a food, Blood sugar, Had before, Candy, Default, Add candy, In SparkyFitness, New, Enter its carbs, Name, Pieces, In, Carbs, calories each, Add, Carbs each, Calories each, Save, Make default, Remove, Low treatments, Not found, Not sent yet, not sent, Add Blood sugar there, Can't reach SparkyFitness.

## Must survive
- One tap on Log is one entry in Harmonic and one in SparkyFitness, however often either is sent again.
- Log never waits for SparkyFitness, on either device.
- Nothing here sends a pump command or changes how a bolus is worked out.
- Log carbs keeps every state and line it has, and Carbs needed keeps its screen on the watch.
- An older watch app works with a newer phone app, and the other way round.

## Not in it
- Building a meal on the watch.
- A round's own fast carbs.
- Changing or removing the diary's entry when he changes carbs on the Day page. He does that in SparkyFitness.

## Amendments
- 2026-12-29 (#427) Two reviews of the first pictures. The design reviewer: flow 6, hierarchy 8, type 7, alignment 6, controls 5, drill-downs 8, wording 7. The newcomer: flow 8, hierarchy 7, type 8, alignment 7, controls 6, drill-downs 6, wording 5. Fixed after them, and not scored again: an amount already filled in opens on Grams; every button says its grams; pieces are asked for, not guessed; the count is limited; every candy and Grams is in view on the phone; Logged says which candy; Settings says when something is not sent. (design)
- 2026-12-29 (#427) Not taken from the reviews. "pieces" after the number: it does not fit beside a long name, and the button says the grams. The diary's carbs rounded to whole grams: Connor asked for the food's own figures. The watch's list drawn so that four rows show: it is the watch's own list, which he scrolls. (design)
- 2026-12-29 (#427) Connor, shown the pages to tap through, the reviews' scores, what they changed and the rounding: "Locked".
- 2026-12-29 (#427) Connor, after locking it: "There's no way to edit a candy once it exists, the name". A candy's page now has its name, carbs and calories to type over, with Save, and the name can be changed on Add candy too. The rest of the page stands as locked. (design)
- 2026-12-29 (#427) Built on the phone. Pictures: `CandyPictureTests` in `harmonic-ui/src/test/snapshots/roborazzi`, each with the name of its drawing. Find a food lists only foods whose carbs are listed, and Candy in Settings has no value while there is none. (design)
- 2026-12-29 (#427) After a review of the build: with no Blood sugar category in SparkyFitness, Meal from Log carbs starts under the clock's mealtime, as it did before, and Blood sugar is not in its menu. (design)
