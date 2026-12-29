# Meal (#419) — design lock
Status: locked 2026-12-29 by Connor: "Locked". Shipped (#419)
Embodiment: shipped (revise). This page replaces [describe-meal.md](describe-meal.md). It amends [now.md](now.md) on Now's buttons
Stack: Jetpack Compose, the app's own components. Frame: 360 x 780 dp, dark
Pictures: `mockups/now/mw*.png`, drawn by `mockups/meal_flow.py`, which also writes `build/meal-flow.html` to tap through. Every food and figure is made up

**What it is for.** Connor puts together what he is about to eat, however he knows it, and decides whether its figures are right before they reach his diary and his carbs.

## Screens
- **Now** owns the way in: Bolus, Meal, Log carbs, in that order. Bolus stays the one filled button. For three to fit, their text is 16 and their gaps 8 dp, not 17 and 12. (`mw2-usual-1`)
- **Meal** owns the food: one box, one list, one Save. It sends nothing to the pump and shows no units. (`mw2`, `mw3`, `mw4`, `mw9`)
- **A row's panel** owns that food's name, amount and four figures. (`mw5`)
- **Saved in SparkyFitness** owns what the carbs are for: Bolus, Log carbs, or Done. (`mw3-mixed-2`)
- **Bolus and Log carbs** own the dose and the log, as shipped. Their line Describe meal reads Meal. (`mw7`)
- **Settings** has SparkyFitness as shipped, and a page like it for Claude, with the API key alone. (`mw11`)

## Flow
1. **Meal** opens with what he has eaten in the last 30 days. What he eats most often within 2 hours of now is first, then the last eaten. (design)
2. **Add food,** as often as he likes and in any order. Each becomes a row.
   - A tap on something eaten before adds it, with the diary's own figures.
   - Letters narrow the list to his meals and foods that have them.
   - **Add** takes the words. Claude gets them with his meals of the last 30 days and says which part is a meal among them, and which meal of today it is for. It gives no figures: those are the diary's. Words that point at a past meal it cannot find become a row that says Not found, and are never estimated. The rest go to SparkyFitness to estimate. While the list has matches, Add is not the filled button. (`mw4`)
   - The barcode mark opens Google's scanner, which closes on the first code. SparkyFitness looks the number up. 8, 12, 13 or 14 digits typed in the box do the same. Closing the scanner changes nothing.
   - **Enter figures** stands while he is in the box, and opens an empty row's panel with his words as the name. Done needs the name and all four figures.
3. **The rows** stand in the table that shipped: calories, carbs, protein and fat, and a total that is their sum. A tap opens the row's panel. A new amount takes the four figures with it. Under its name each row has its amount and where its figures are from: "1 sandwich · Lunch yesterday", "2 large · Estimated", or "1 medium · Unsure", the model's own low confidence. A product or his own figures have the amount alone.
4. **The title** is the meal's name, made from its foods, and a tap on it changes it; the pencil is only its mark. Beside it is the meal it goes in: his pick, else what his words said, else the clock's.
5. **Save** is the approval. The meal is in SparkyFitness before its carbs go anywhere.
6. **Bolus or Log carbs** opens with the carbs in and the meal's name under them. Next and Deliver, or Log, are taps of their own.

From Bolus or Log carbs, Meal has one button, "Save, use 13 g", and goes straight back with the carbs in. A second meal says "Save, add 29 g" and goes on top. If he has typed another number over Carbs, it says "Save, use 13 g, not 30 g". (`mw13`)

## States
- **Now:** Meal stands only while SparkyFitness is set up and the other two read Bolus and Log carbs with nothing over them. With Finish, Cancel bolus, Check again or a round, the buttons are as shipped, and Meal is the line inside Bolus and Log carbs. (`mw10`) (design)
- **List:** nothing eaten yet, the box alone; not read, why in amber and Try again; more than fit, it scrolls. (`mw8`)
- **A row with no figures** says why: Looking in your diary, Estimating, Looking up barcode, No carbs listed, No amount, Not found, or the reason there was no answer. Save is dark and the total is dashes until he fills it in, tries again or removes it. One still working opens with Remove. Nothing is taken as 0 g. (`mw3`, `mw6`)
- **A product with no serving size** says No amount and has no figures until he gives one, since SparkyFitness then answers for 100 g.
- **The scanner cannot open:** "Scanner not ready", in amber under the box. The digits can still be typed, and a later tap on the mark tries again.
- **Claude does not answer:** "Can't reach Claude", or "Claude refused the key", with Try again in the row's panel. His words are not estimated instead. (`mw8`, `mw13`)
- **No Claude key:** Add sends the words to SparkyFitness to estimate, as shipped. The row says Estimated.
- **Many rows:** they scroll; the box, the total and Save stay. 25 at most, SparkyFitness's own limit. (`mw8`)
- **Over 999 g:** "Carbs over 999 g", and Save is dark, as shipped.
- **Saving:** no way back to the rows, but the panel closes, as shipped. (`mw12`)
- **Not saved:** the rows stand still, "Meal not saved" and why, Try again. It looks in the diary first. Closing does not lose it, and no time limit drops it. Back starts another meal, after that same look. (`mw6-trouble-2`)
- **Left before Save:** Meal opens on it again for 2 hours, with "Started 7:20" and Clear. (`mw12`) (design)
- **Saved, carbs not used:** first in the list for 2 hours, only while it is known that no bolus or carbs have been recorded since. A tap offers Bolus and Log carbs again, with no second save. Opened from Bolus or Log carbs, it says "Use 13 g" or "Add 13 g". It is not listed while a meal has rows. (`mw9`) (design)
- **Saved, but a bolus or carbs were recorded since, or that is not known:** Done alone. (`mw12`)
- **A tap on Deliver or Log ends the offer,** before anything is recorded. It returns only if that is known to have failed.
- **Saved, and the pump cannot take a bolus now:** Bolus is dark, as on Now. With the pump not connected, Done alone.

## Words
Meal, Add food, Add, Enter figures, Save, use, add, not, Started, Clear, Done, Remove, Try again, Name, Amount, Total, Calories, Carbs, Protein, Fat, Estimated, Unsure, Breakfast, Lunch, Dinner, Snack, today, yesterday and the days of the week, g carbs, Saved food, Looking in your diary, Estimating, Looking up barcode, No carbs listed, No amount, Not found, Scanner not ready, Saving, Meal not saved, Saved in SparkyFitness, Saved, carbs not used, Carbs over 999 g, Can't reach Claude, Claude refused the key, Claude, API key, Connect, Connected, Disconnect, Not set up, and the reasons in `MealFailure`.

Gone: Describe meal, Estimate, Checking, Meal saved, save only, Carbs unchanged. Their states stay, in the words above.

## Must survive
- Nothing on Meal reaches the pump. Bolus and Log carbs keep every step, state and safety line they have.
- The meal is saved before its carbs are used, and a meal whose save got no answer is looked for before it is saved again.
- A meal's carbs are never offered twice: not after a bolus or a log since, and not when that is not known.
- A button that saves or adds takes no tap until what it stands under has stood half a second.
- Each figure is a whole number, and the total is their sum. A changed food is saved as a new one.
- The same words, added again before the meal is saved, bring back the answer already paid for.
- The list is searched by a meal's name, its foods, the words he used, and when he ate it. Those words stand with it, and a saved food has its amount.
- Opened from Log carbs, the buttons have its color.
- With SparkyFitness not set up, Now, Bolus and Log carbs are exactly as they were.
- https only. Both keys are encrypted on the phone and are in no log, backup or problem report.

## Not in it
- The watch. Connor: "The watch stays unaffected by all of this in my opinion".
- Photos, of food or of barcodes. Connor: "Live scanning only".
- Usual meals to set up. The list learns them.

## The directions
- **A, the meal comes first** (taken).
- **B, more ways in under Carbs:** the features stacked up, and a meal only inside a bolus.
- **C, a chat:** the meal is spread over the messages, and each correction costs a call. (`mw1`)

## The two reviews of this page, 2026-12-29
| | Flow | Hierarchy | Type | Alignment | Controls | Drill-downs | Wording |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Design reviewer | 6 | 8 | 8 | 8 | 6 | 6 | 6 |
| Newcomer | 8 | 7 | 7 | 9 | 7 | 7 | 7 |

The pictures and this page changed after these scores and were not scored again.
- **Fixed:** a past meal not found was estimated; carbs could be offered again after a dose by hand; a meal left earlier could mix into the next; a product with no amount; where a row's figures are from; a typed number replaced unseen; no way on from a failed save; a row still working could not be removed; Add outshone the matches; shipped behavior not named.
- **Left:** a long name is cut in the title, and whole on the saved panel; the arrow beside the amount and the small grey line, as shipped; "Unsure" gives no reason, since the model gives none.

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
