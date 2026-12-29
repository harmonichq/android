# Describe a meal — design lock
Replaced by [meal.md](meal.md), locked 2026-12-29 (#419), and kept for its history. Settings → SparkyFitness is still as this page has it.
Status: locked 2026-12-29, as shipped in pull request #413. Connor had it on his phone and said he was satisfied; the coordinator read that as the lock (Amendments)
Embodiment: shipped: panels inside Bolus and Log carbs, a new page in Settings
Stack: Harmonic's Compose components, `harmonic-ui`
Frames: 360x780
Canvas: `mockups/now/ml*.png`, drawn by `mockups/meals.py`; every food and figure is made up

**What it is for.** Connor decides whether a model's estimate of a meal is right, before its carbs reach the bolus calculator. The facts that needs: each ingredient, its portion, its calories, carbs, protein and fat, and the meal's.

## Connor's words, 2026-12-29
- "I want to see the meal's macros, each ingredient and i's macros as well in a pop-up before that number can be approved for use in the bolus calculator."
- "carks. protein, fat, total calories. Not ust carbs"
- "sparkyfitness saves the meal, then I get the deliver option. They checkpoint, not wait to move together..."
- "makes ure to go through the design process defined in this repo, but I wont' have to approve or lock anything."
- "And I want you to test this shit for real, minimally please"

The rest is the design's own choice. (design)

## What the shipped panels show and do, all kept
- Bolus, first step: Pre-bolus, Carbs or Target, Blood sugar with its age, Correction with its units, the red line below 70, Next. Carbs opens with the keys.
- Log carbs: Carbs and Log; opens with the grams from Carbs needed.
- Back, swiping down and the Close action; a round's note beside the title.
- With SparkyFitness not set up, both panels are exactly as they were.

## Flow
1. **Describe meal** is a line under Carbs in Bolus, and under the field in Log carbs. It stands only while SparkyFitness is set up, and not for a pre-bolus, which has no carbs.
2. One text box. Under it stand the meals he has eaten, the last first, and once he types, those and his foods that have his words. Each has its name, when he ate it and the words he used, or "Saved food" and how much it is, and its carbs. A tap shows it for approval, with nothing estimated. (#416)
   Under them, Estimate. This is the only step that costs a call of the model. Going back and tapping Estimate on the same words shows the estimate already paid for.
3. **The pop-up:** calories, carbs, protein and fat for the meal and for every ingredient, with its portion. The meal's row is the sum of the rows under it, not the model's own total. "Unsure" is the model's own low confidence. A tap on an ingredient opens its amount, which its four figures go with, corrected ones too, the figures, to correct, and Remove.
4. **"Save, use 62 g"** is the approval. The meal is saved in SparkyFitness first. Only once it is saved are the carbs in Carbs, with the meal's name under them, and Next as today. Deliver and Log are taps of their own, and nothing here reaches the pump.
5. A second meal in the same panel says "Save, add 28 g" and goes on top, unless he has typed another number over Carbs.

## States
- Past meals: none, or not read yet (the box and Estimate alone); more than fit (they scroll, the box and the button stay); not read, with why in amber; Checking, when he picks one and the meal before may be saved.
- Words: empty (Estimate is dark); Estimating; no answer, with why in amber and Try again.
- Pop-up: one ingredient (no Remove); more than fit (they scroll, the meal's row and the button stay); more carbs than the field takes ("Carbs over 999 g", and the button is dark); Saving (no way back to the words, but the panel closes: a bolus under way must stay in reach of Cancel bolus); "Meal not saved" with why, and "Try again, use 62 g" or "Try again, add 28 g", as Carbs stands now.
- After a failed save the meal may be saved with its answer lost. Its figures cannot be changed, and Try again looks in the diary first. Closing the panel, also while it saves, does not lose it: Describe meal opens on it, with when he ate it. By then he may have dosed it, so it is only saved, "Meal saved" and Done, and its carbs are not offered again. The same holds in one opening once he has typed other carbs than he approved the meal with: his stand. The button then says "Try again, save only", and after it "Carbs unchanged". New words look in the diary first too. If the meal is there, it is shown with "Meal saved" and, unless its carbs are no longer offered, "Use 62 g". If not, that meal is dropped and the new words are estimated.
- The buttons that estimate and save, and the past meals, take no tap until what they stand under has stood half a second, as Deliver does. The list counts anew each time it changes. Each stands where the one before it stood.
- Not saved, he goes Back and types the carbs himself.
- Settings, SparkyFitness: Not set up, Connected, or why the last try was refused. Server address, API key, Connect; then the server and Disconnect.

## Words
Describe meal, Estimate, Estimating, Checking, Saved food, Amount, today, yesterday, Meal, Calories, Carbs, Protein, Fat, Unsure, Save, use, add, Saving, Meal not saved, Meal saved, Carbs over 999 g, Remove, Done, Try again, save only, Carbs unchanged, SparkyFitness, Server address, API key, Connect, Server, Disconnect, Connected, Not set up, and the reasons in `MealFailure`.

## The directions
- **A, a table** (taken): four columns that add up to the meal's row. All four figures of every ingredient stand together, and the carbs are the heavier column.
- **B, four figures each:** repeats the four names for every ingredient, and four ingredients already fill the panel.
- **C, carbs lead:** the shortest, but calories, protein and fat go into a grey line. Connor: "Not ust carbs".

## The two reviews, 2026-12-29
| | Flow | Hierarchy | Type | Alignment | Controls | Drill-downs | Wording |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Design reviewer | 6 | 7 | 8 | 7 | 6 | 4 | 7 |
| Newcomer | 8 | 8 | 8 | 9 | 6 | 5 | 7 |

The drawings changed after these scores and were not scored again.

- **Fixed:** a button that used the carbs without saving is gone; ingredients have an arrow; the portion stands on the ingredient's own panel; the ingredients scroll under a fixed total; wider names; the carbs column is the heavy one; "Meal not saved" with its reason; figures level with the name's first line; only "Unsure" is amber; Describe meal stays after a meal is saved, and the meal's name goes when he types over its carbs; Log carbs drawn in its own color.
- **Left:** an Undo for Remove (Estimate on the same words does not bring it back; new words do); naming the diary on the Save button (he set the server up himself).

**Newcomer, on the past meals and Amount (#416), 2026-12-29:** flow 8, hierarchy 8, type 7, alignment 8, controls 7, drill-downs 6, wording 7.
- **Fixed:** a food he has not eaten lately says "Saved food" before its amount.
- **Left:** "Save, use 13 g" and Remove, which are locked words; the amount before the change (Back leaves it as it was); a hint in the empty box (the panel's title says what goes there); an ingredient's arrow beside its portion, as shipped (the whole row takes the tap).

## Amendments
- 2026-12-29 (#410) Connor, with the build on his phone, relayed by the coordinator: "I'm satisfied with it and the estimate meal stuff". The coordinator took it as the lock. He had said before the build that he would not have to approve or lock anything.
- 2026-12-29 (#416) Past meals under the text box, and an ingredient's Amount. Connor, relayed by the coordinator: "is it possible for the sparky integration to know about past meals? "dinner today was the same as lunch yseterday", "iced latte" could be saved as an item that i eat every day for breakfast, etc." And in the building session: "Like basically whatever someone would typically expect to be able to do when entering food in the app.. You feel?" The list, its place and the Amount field are the design's answer to that (design); he has not seen them yet.
