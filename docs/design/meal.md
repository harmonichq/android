# Meal (#419) — design lock
Status: locked 2026-12-29 by Connor: "Locked". Built. Revised and locked again 2026-12-30 (#434): "locked". Built. Revised 2026-12-30 (#443): how much of an estimated food, a saved food's amount, and when he ate. Locked 2026-12-30: "everything is locked just get it built please". Built. The carbs of a meal not saved: locked 2026-12-30 (#443): "locked". Built
Embodiment: shipped (revise). It amends [now.md](now.md) on Now's buttons
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark, normal text size
Pictures: `mockups/now/mp*.png`, drawn by `mockups/meal_page.py`, which also writes `build/meal-page.html` to tap through. Every food and figure is made up. Now, Settings and the panels Bolus and Log carbs are as in `mw2-usual-1`, `mw7` and `mw11`. The revision is `mockups/now/mr*.png`, drawn by `mockups/meal_parts.py`, which writes `build/meal-parts.html` to tap through. Where the two differ, `mr*` holds. The second revision is `mockups/now/mq*.png`, drawn by `mockups/meal_time.py`, which writes `build/meal-time.html`, and it holds over both

**What it is for.** Connor says what he is about to eat in a sentence, and decides whether its carbs are right before they reach his diary and his dose.

## Screens
- **Meal, as it opens** owns saying what he eats: the box, then recipes cooked this week, then meals to have again. No carbs in these lists. (`mp1`)
- **Typing** owns the words: the box with Add, the scanner and Enter numbers, and Matches under it. (`mp2`, `mp6`, `mp18`)
- **The meal** owns the figures: carbs large, the other three on one line, when he ate, his sentence with Edit, the foods with their carbs, what was left out, Save. It sends nothing to the pump and shows no units. (`mp3`, `mp5`, `mp7`, `mp9`, `mp13`, `mp21`)
- **How much** owns a recipe's share or a product's count. (`mp4`, `mp12`, `mp19`, `mp20`)
- **A food's panel** owns its name, amount and four figures. (`mp8`, `mp10`)
- **A food's ingredients** owns what an estimated food is made of: its carbs large, the other three on one line, each ingredient with its amount and carbs, how much of it he has, Remove for the whole food, and Done. (`mq1`, `mq2`)
- **Cooked this week** owns all of the last 7 days' recipes. (`mp17`)
- **Saved** owns what the carbs are for: Bolus, Log carbs, or Done. (`mp14`)

## Flow
1. **Meal opens** on the box. Under it:
   - **Cooked this week:** the two newest of his own recipes from the last 7 days, by the day he entered them in SparkyFitness. "5 more" opens the rest. With two or fewer that line is not there. (design)
   - **Lunch again,** or Breakfast, Dinner or Snack, after the meal at the top right: at most three, only from what the diary has under that meal. Yesterday's is first and is all he had then. The rest are what he has most often, then last. (design)
   - A part with nothing to show is not there.
2. **He types a sentence** and taps Add, as often as he likes. Each part of it is one of these, and Claude says which:
   - **a meal he has eaten,** with the diary's figures;
   - **a recipe of his,** with SparkyFitness's figures;
   - **a share of either.** The app works it out. "1/4 serving" goes by the recipe's own servings, and a recipe that was not split is one serving, the whole batch. "1/8 of the soup" is of the whole recipe. The row says which, and of a past meal how much of it, such as "75 g, 1/2 of yesterday’s"; (design)
   - **a change to a past meal:** foods left out, and foods swapped for others;
   - **new food,** which SparkyFitness estimates, each food he names by itself and all of them at the same time. Nothing else is estimated. Each is one row under his name for it, without the amount, with its ingredients' figures added up. Of several ingredients the row says how many: "4 ingredients, estimated". (`mr3`) It goes in his diary as that one food, and its ingredients are not kept.
   What cannot be found or worked out is a row that says so.
3. **While he types** one or two words, his recipes, meals and saved foods that have them stand under Matches, and Add is not the filled button.
4. **A recipe, tapped,** asks how much of it, with none chosen and Add dark until he has. One with servings asks how many servings. **A scanned product** asks how many of what its label counts, with the carbs of one, such as "How many slices?" for a serving of 2 slices. With no such count it asks how many servings, and says how many g or ml one is. Other takes 1/6, 1 1/2 or 0.75, so its keyboard has a space, and shows the amount as read. More than the whole recipe leaves Add dark.
5. **The meal:** "Type anything else" opens an empty box. Edit opens the box on that sentence, and Add then replaces the foods it gave. Emptied, the box has Remove in place of Add, which takes the sentence and its foods. (design) After a second sentence each stands on its own line with its own Edit. (design) Whatever he adds while editing replaces them. Words he had typed and not added are back in the box once the edit is added, or he goes back out of it. (design) A tap on a food opens its panel. A tap on a food of several ingredients opens those, and a tap on one opens its panel, to change or remove it. The food and the meal follow, and removing the last ingredient removes the food. (`mr4`, `mr5`) A tap on a share opens How much, which then changes that row and has Remove. A swipe on a food, either way, removes it, as Remove on its panel does. "Brown rice removed" then stands at the foot of the list with Undo, for 10 seconds as on Food. Undo puts the food back in its place, as it was. (`swiping`, `swiped-off` in the picture tests) (design)
   - **How much of it?** stands under an estimated food's ingredients: 1/2, 3/4, All, 1 1/2 and Other. A tap applies at once, and every ingredient goes with it, one he corrected too. The row then says "1/2 of it, 4 ingredients, estimated". Other is the one How much has: it counts at Done, which is dark until it is an amount, and Back drops it. (`mq1`, `mq2`) (design)
   - **A saved food, tapped,** opens its panel on Amount, with the number selected to type over. Done keeps what he typed, and Back keeps one serving. (`mq4`) (design)
   - **Eaten now,** at the end of the line with the carbs, opens the clock. The line then says "Eaten 11:24". Today it takes no time later than now. The mealtime follows the time, until he picks one. (`mq3`) (design)
6. **Save** is the approval. The meal is in SparkyFitness before its carbs go anywhere, unless the save fails.
7. **Bolus or Log carbs** opens with the carbs in and the meal's name under them. Next and Deliver, or Log, are taps of their own.

From Bolus or Log carbs, Save reads "Save, use 30 g", and goes straight back with the carbs in. A second meal says "Save, add 29 g". If he has typed another number over Carbs, it says "Save, use 13 g, not 30 g". When he gave another time, the carbs go in only once it is known that no bolus or carbs were recorded since that time.

**An earlier day:** Meal on Food opens for the day on show. "For yesterday" stands under the title, on the opening page and on the meal, in place of the calories left. The meal is saved on that day, at the clock's time until he gives another. Save says "Save" alone, Saved says "Lunch yesterday" and has Done alone, and the carbs are not offered anywhere. The lists, and the days he names in a sentence, still count from today. (`mq5`, `mq6`) (design)

## States
- **A food with no figures** says why in its row, and stands first when his sentence gave it: looking up barcode, No carbs, calories, protein or fat listed, No amount, Not found, or why there was no answer. The total is a dash, the line under it names the food, and Save is dark until he fixes it. Nothing is taken as 0 g. (`mp7`, `mp9`)
- **Waiting for his words:** they show once, as the quote. One line under it, with the turning ring, says "Looking in your diary…", then "Estimating…". There is no row and nothing under the dash. When the meal has foods with figures, those stand below and the line names what it waits for: "Estimating grilled zucchini…". Edit is how he takes it back. (`mr1`, `mr2`, `mr6`)
- **One food gets no estimate:** it is a row with why and Try again. The others keep their figures, and Save is dark.
- **A restaurant's dish** is looked up while the other foods stand: "Looking up fish tacos on the web…", and under it "Only the first time. Up to a minute." Then its row says "from FatSecret" or "estimated from the web", and the next time "saved estimate". The panel of one from the web has what makes up its carbs and the pages, each opening the browser. With nothing found it says so in amber, with Estimate and his own numbers. Not locked. (`mv1` to `mv7`) (#456)
- **No Claude key:** nothing splits his words, so all of them are one row.
- **No answer from Claude,** or his diary or recipes not read: the row's panel has why, Try again and Estimate. (design)
- **Not found** offers Estimate, his own numbers with Done, or Remove. It is estimated only by that tap. (`mp8`)
- **Left out:** one line under the foods, by name. (`mp3`)
- **Many foods:** they scroll, with the last one cut so that it shows; the total and Save stay. 25 at most. (`mp13`)
- **Left before Save:** first on Meal for 2 hours as "Not finished", with "Started 12:20" and Clear. One of an earlier day says "For yesterday, started 12:20", and stays of that day wherever he goes back to it, until its last food is removed: what he adds then is another meal, of the day Meal was opened on. A tap goes back to it. Anything he adds from the opening page starts another meal, and one he typed and left is gone. (`mp15`) (design) One he spoke into the watch waits on, as [watch-meal.md](watch-meal.md) says (#430).
- **Saved, carbs not used:** first on Meal for 2 hours, only while it is known that no bolus or carbs have been recorded since. With another time given, both count from when he ate. (`mp16`)
- **Meal not saved:** why, in amber, over Try again. Under it, while it is known that no bolus or carbs have been recorded since, "Use 30 g", or from Now Bolus and Log carbs. The panel they go to says "Not in your diary" before the meal's name. The meal stays, for Try again. (#443) (`unsaved`, `unsavednow` and `unsavedused` among the app's own pictures)
- **The lists could not be read:** why, in amber, and Try again, in their place. The box stays.
- **Nothing eaten or cooked yet:** the box alone.
- **As shipped, in the words above:** no serving size; Scanner not ready; Claude does not answer, and no Claude key; over 999 g; Saving; Meal not saved; saved with a dose since, or not known; the pump cannot take a bolus, or is not connected; Meal on Now only while SparkyFitness is set up.
- **No Claude key:** words go to SparkyFitness to estimate, as shipped. Words that point at a past meal are then estimated too, and the row says so.

## Words
Meal, Type what you're eating, "Same lunch as yesterday, no tomatoes", Cooked this week, more, Breakfast again, Lunch again, Dinner again, Snack again, of your last 10, Matches, Add, Add to meal, Enter numbers, Edit, Type anything else, Left out, How much of the whole recipe?, How much of it?, of it, Eaten now, Eaten, For yesterday, started, How many servings?, All, Other, Whole recipe, of the recipe, Cooked, makes, servings, Scanned, as yesterday, of yesterday’s, times yesterday’s, under 1%, estimated, Estimating…, Looking in your diary…, ingredients, unsure, Not found. Tap to fix, Looking up … on the web…, Only the first time. Up to a minute., from FatSecret, estimated from the web, saved estimate, What makes up the 58 g, Nothing found on the web, or get a rough estimate with no sources, Not found in your meals or recipes, Fill in the numbers, or have it estimated, Estimate, Remove, Done, Meal name, Save, use, add, not, Not finished, Started, Clear, Saved, Saved, carbs not used, Meal not saved, Try again, Not in your diary, and the reasons in `MealFailure`.

On the message after a swipe: removed, Undo.

Gone: Add food, Enter figures, Total, Saved in SparkyFitness, The amount changes the rest, and the table of four figures.

## Must survive
- Nothing on Meal reaches the pump. Bolus and Log carbs keep every step, state and safety line they have.
- The meal is saved, or its save was tried and failed, before its carbs are used, and a meal whose save got no answer is looked for before it is saved again.
- The carbs of a meal eaten earlier are never put in Bolus without a look at what was recorded since he ate. Those of a meal opened for an earlier day are never offered. One eaten at 23:00 and saved at 0:20 is not such a meal.
- A meal's carbs are never offered twice: not after a bolus or a log since, and not when that is not known.
- A button that saves or adds takes no tap until what it stands under has stood half a second.
- Each figure is a whole number, and the total is their sum. A figure he changes of a saved food corrects that food, and one under another name is saved as a new one (2026-12-30, #456).
- The same words, added again before the meal is saved, bring back the answer already paid for.
- Past meals are searched by name, foods, the words he used, and when he ate them. A match by his words shows them.
- Opened from Log carbs, the buttons have its color.
- With SparkyFitness not set up, Now, Bolus and Log carbs are exactly as they were.
- https only. Both keys are encrypted on the phone and are in no log, backup or problem report.

## Not in it
- The watch. Connor: "The watch stays unaffected by all of this in my opinion".
- Photos, of food or of barcodes. Connor: "Live scanning only".
- Writing recipes. He makes them in SparkyFitness.

## Amendments
- 2026-12-29 (#419) Connor, asked for a third button on Now: "Add Meal to Now". On barcodes: "Live scanning only". On sentences about past meals: "AI call", with the "Same provider" as SparkyFitness: "it's Claude Code with an API key." On lows on the watch: "Leave the watch". On the whole: "Structure approved".
- 2026-12-29 (#419) Connor, on the order of Now's buttons: "move meal next to bolus, log carbs goes on the right. otherwise good."
- 2026-12-29 (#419) Connor, shown this page, the pictures to tap through, the reviews' scores and what they changed: "Locked".
- 2026-12-29 (#419) Connor, asked whether Bolus on Saved in SparkyFitness stays dark while the pump cannot take one, as on Now, with Done alone when the pump is not connected: "yeah that's fine". This page had said that Bolus opens and says so, which is not what Now does.
- 2026-12-29 (#419) Connor, asked whether a scanner that cannot open says "Scanner not ready" in amber under the box, while the digits can still be typed and a later tap tries again: "sure I guess".
- 2026-12-29 The build's own call, not Connor's (#419), for him to overrule: "The same words bring back the answer already paid for" holds for Claude's answer only on the same day and while the diary is the same. "Same as lunch yesterday" typed on Monday and again on Tuesday would else bring back Sunday's lunch.
- 2026-12-29 (#419) Connor, on Meal opening with his past meals: "Why would I want to see an ugly unfiltered list of all past meals like this. I didn't ask for htis." How he enters meals: "my typical morning latte"; "scanned barcode of bread, plus 12g mayo, 4oz turkey breast, 1oz cheddar"; "1/4 serving of the roasted sweet potatoes I made yesterday"; "1/8 of the potato soup I created a few days ago"; "Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g". The sweet potatoes are a recipe he "already entered", and "I didn't split servings so it's just the whole batchn." On drawing the five, with nothing built before he approves them: "go for it". The drawings are `mockups/now/ms*.png`. They are not locked, and the page above still describes the list.
- 2026-12-29 (#419) Connor, shown the five ways drawn on the shipped layout (`ms*.png`): "it's not clear that "add food" is a free fomr text box, like t his whole design is kind of jank". Drawn anew in `mockups/now/mn*.png`, not locked: his words are written large on the open page and stay above the foods they gave, and carbs lead in place of the table of four figures. (design)
- 2026-12-29 (#419) Connor, shown the open page in `mn*.png`: "no now it's just empty... wtf" and "you didn't actually design anything." Designed whole in `mockups/meal_page.py`, pictures `mockups/now/mp*.png`, not locked. Meal opens with a large box for a sentence, up to two recipes cooked this week, and up to four meals he is likely to repeat at this mealtime. A recipe asks for a share of it, with none chosen beforehand. The result leads with carbs, keeps his sentence, shows each food's part of the carbs, and strikes out what was left out or swapped. (design)
- 2026-12-29 (#419) Connor, shown the whole design with a tall box, tiles, a very large teal total, bars and a pie: "that's perhaps a bit heavy handed but it's a good idea." Redrawn lighter in the same `mp*.png`: a two-line box, plain rows, a 40 px total, no bars, no pie. Not locked. (design)
- 2026-12-29 (#419) Connor, shown the lighter set: "yeah right weight but drop the carb counts." The lists he picks from have no carbs; the meal itself keeps them. He then asked "and what if we have many meals cooked this week, or whatever, and iced latte isn't a lunch category item". Cooked this week shows the two newest recipes of the last 7 days and "5 more" opens the rest. "Lunch again" has at most three meals, only ones logged as lunch, and follows the meal picked at the top. A latte is found by typing it, or stands under the meal it is logged as. (design)
- 2026-12-29 (#419) A design reviewer scored the first 17 pictures: flow 6, hierarchy 8, type 7, alignment 8, controls 5, wording 7. Fixed after it, and not scored again: a sentence that adds to a past meal keeps every food of that meal; adding more opens an empty box; a scan asks how many, with none chosen; numbers he types himself get Done; Add is plain while there are matches; an unfinished meal has Clear; a long list shows it goes on. The states above that `mp1` to `mp21` do not draw keep their shipped words and behavior. (design)
- 2026-12-29 (#419) Connor, shown the full set `mp1` to `mp21` and what the review had found: "Locked". The page above describes it. Lines marked (design) are the design's own, for him to overrule.
- 2026-12-29 (#419) A review of the build orders found ways to a wrong carb figure that the page left open. The page now settles them, and no other screen changes: what a scan counts, what Other takes, that a share tapped again is changed and not added twice, and that Edit replaces whatever way he adds. `mp4` and `mp12` do not show Remove, and `mp20` has no space key. (design)
- 2026-12-29 (#419) Drawn after it: `mp4-again`, a share tapped again, with Remove and Done, as `mp12` has them too; and the space key in `mp20`.
- 2026-12-29 (#419) A review of the build found that Edit lost words he had typed and not added. They now wait, and are back in the box after the edit, added or not. (design)
- 2026-12-29 (#419) A review of the sentences found that a share of a past meal with a food swapped gave the new food at its full figures, and that a share read "as yesterday" though it was half of that. The new food now says No amount like the rest, and its panel shows how much it was estimated for. With no food of the past meal left, the row says Not found. A share says how much of the past meal it is. (design)
- 2026-12-29 (#419) That note on swaps no longer holds. Claude now gives the amounts, and its reading is trusted ([ADR 419](../adr/adr-419-meal.md), 16). In a share of a past meal the foods he kept are shared, and the new food stands in the amount said for it. One food of a past meal can have its own amount. No amount is left for what cannot be worked out. (design)
- 2026-12-29 (#427) Opened from Log carbs, Meal starts under Blood sugar, his category for lows, and its list is headed "Had before". Blood sugar is in the mealtime menu everywhere. [candy.md](candy.md) has it.
- 2026-12-30 (#431) Meal opens from the new Food tab too, and does there what it does from Home. Its top says what is left of the day's calories, "724 calories left", or "253 calories over" in amber. The line is not there when that is not known. [food.md](food.md) has it.
- 2026-12-30 (#434) Connor, on Meal on his phone: "I did not eat a slice of lettuce for lunch, I had a sandwich." Decided by him: one row for each food he names, under his name for it, its parts behind a tap, and one food in his diary.
- 2026-12-30 (#434) Connor, asked whether he can change the ingredients or just see them: "change."
- 2026-12-30 (#434) Connor, shown the waiting screen to tap through, his sentence once with one line under it: "Yes, that's right".
- 2026-12-30 (#434) A newcomer's review scored flow 7, hierarchy 8, type 8, alignment 8, controls 6, wording 6. Fixed after it, and not scored again: the count of ingredients on the row, and the name of the food that is waited for. Left, since the locked page has them so: Remove without the food's name, "The amount changes the rest" (removed later that day, #456), "g" alone on a row, and a title on one line. (design)
- 2026-12-30 (#434) Connor, told that each new food is an estimate of its own, that a food of several ingredients is corrected through them and not renamed or typed over, and that without a Claude key all he typed is one row: "locked".
- 2026-12-30 (#434) Connor, after the lock, on each food being an estimate of its own: "let's multiplex the sparky calls if possible, this needs to be snappy". The estimates of one sentence are asked for together, and each row stands as soon as its own answer is in.
- 2026-12-30 (#443) Connor, on a list of bugs from a review of Meal: "Fix the ones that are in the spirit of our mission". No screen is new. A failed row from Claude offers Estimate, an emptied sentence can be removed, a meal whose save failed waits as Not finished, and a missing figure is named. The same dish is one line whatever its figures were. (design)
- 2026-12-30 (#443) Three gaps from the same review, drawn in `mq*.png` and built, not locked: some of an estimated food had to be worked out ingredient by ingredient, a saved food went in as one serving with nothing asked, and a meal could only be saved as eaten now. On a phone the keyboard covers the lower part of `mq4`. (design)
- 2026-12-30 (#443) Connor, on the pages still open, `mq*` among them: "everything is locked just get it built please".
- 2026-12-30 (#443) Connor, asked whether a meal's carbs may be used when the diary save fails: "443 yes". Under Try again stand the buttons a saved meal has, by the same rule, and the panel says the meal is not in his diary. (design)
- 2026-12-30 (#443) Connor, shown the page of a meal not saved from Bolus and from Now, and the Bolus panel after Use: "locked".
- 2026-12-30 (#456) Connor, on the pages for a dish looked up (`mv*.png`): "Yeah, fine. That's fine. I don't want to lock it. Just build it, make it work." Built on those words, not on "locked". Two things differ from the drawing. The next time the row says "3 tacos, saved estimate", as SparkyFitness does not keep the words "1 order of". When he has another amount than one order, the heading is "What makes up the 58 g in 1 order of 3 tacos". (design)
- 2026-12-30 (#456) Connor, on a food's panel on his phone: "drop the microcopy." "The amount changes the rest." is gone from the grey line under the name, for every kind of food. The line keeps the maker and where the figures came from, "Casa Luna, estimated from the web.", and is not there when there is neither. `mp10`, `mr5`, `mq4`, `mv3` and `mv4` were drawn before and still show the sentence.
- 2026-12-30 (#456) Connor, on the meal with its foods: "let me swipe to remove items from this screen, with a brief undo toast." A swipe either way takes the food off, and the message is the bar Food has. A food still being looked up has no swipe: Remove on its panel takes it. (design)
