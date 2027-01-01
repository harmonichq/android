# Meal asks which dish (#471)
Status: locked 2027-01-01 by the coordinating session, in Connor's place: "locked", with "None of these", "needs a choice" and dishes from a food database. Connor had left the locking to it: "I won't be locking your changes btw, just build them and lock them as you see fit"
Embodiment: shipped (revise). [meal.md](meal.md) holds for everything not named here.
Pictures: `mockups/now/mx-all.png`, drawn over the app's own by `mockups/meal_which.py`. Every restaurant, dish and figure is made up.

**What it is for.** He decides which dish of a restaurant he has, when his words fit more than one.

## When it asks
- His words fit two or three of the restaurant's dishes about as well, or one dish in two or three sizes and he said none. Of more than three, the three that fit best.
- Only when it matters: for what he has, two of them are more than 5 g of carbs or 10% of the calories apart. Else Meal takes the best fit, under the menu's name. (design)
- The dishes can be from the web or from one food database. Each from the web is checked cold before he is asked (the coordinator's choice).
- Never for a saved food, a past meal, a recipe or a barcode.

## The row
- The food keeps his name, with dashes for figures, and under it in amber "Which one? 2 dishes fit" or "Which size?".
- Under Total stands "Fish tacos needs a choice". Save is dark.
- Nothing opens by itself. He taps the row.

## The panel
- Title "Which one?" or "Which size?", and under it his words and the restaurant: “Fish tacos”, Casa Luna.
- Over the list, at the left "Web estimates" or "From FatSecret", and at the right Cal and Carbs.
- Each dish has the menu's name, what is in it and the amount, and its calories and carbs for what he has. A name has up to three lines. Nothing is chosen for him.
- One tap on a dish takes it and goes back to the meal. The row then has the menu's name and its figures. Nothing is looked up again.
- "None of these" opens the panel that "Nothing found on the web" has: his own numbers, Estimate, Remove.
- Back leaves the row as it waits.

## Hard cases
- Two foods can each wait for a choice. Each row asks for itself.
- A meal he leaves with a choice open is under Not finished, and the choice is still there.
- After a choice, a tap on the row opens the food's panel as today. To choose another dish he edits his sentence or removes the row. (design)
- The same words in the same meal are not looked up again.
- Spoken into the watch, the food has no carbs and says "Which one? 2 dishes fit". He chooses on the phone. The watch app does not change.

## Must survive
- A food with no figures keeps Save dark, and nothing counts as 0 g.
- Edit, Remove and the swipe work on the row as on any other.
- "web estimate", "unsure" and Sources say what they say today, for the dish he takes.

## Review
One newcomer, twice: flow 9, hierarchy 8, type 8, alignment 9, controls 8, wording 8.
- Fixed: "needs carbs" told him to type a number, and it now says "needs a choice". The choices did not say that they were estimates. "1 bowl" broke over two lines.
- Changed after the score: "Web estimates" moved to the line over the list, since it was easy to miss.
- Left: a stronger line under Total ("Choose which fish tacos below") and "Choose from 2 dishes" on the row. The line under Total is made like its others, and "Which one?" is the title of the panel it opens.

## Changed since the structure
"Neither" is now "None of these", which also fits three dishes. Calories and carbs stand in columns, as in Meal's table.

## Glossary
- **Fit:** his words could mean that dish.
- **Which one, which size:** dishes with other names, or one dish in several sizes.

## Amendments
- 2027-01-01, confirmed by the coordinating session in Connor's place: the dishes can also be foods he has saved of that restaurant, since the look-up has those now. "Saved foods" then stands over the list, each has its own saved name, and none is checked. "Never for a saved food" holds for one that Claude finds in his words without a look-up.
