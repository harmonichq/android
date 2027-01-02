# ADR 456 — A saved food is used by name, and a restaurant's dish is looked up

Status: accepted. Agreed with Connor on 2026-12-30 (#456). It adds to [ADR 419](adr-419-meal.md) and [ADR 434](adr-434-one-row-a-food.md).

## Context

SparkyFitness has the foods he has saved, with figures he has checked. Typing "a spicy deluxe" still asked for an estimate, unless SparkyFitness happened to find one by the same name in grams. A restaurant he named went into one food's words and was lost for the others.

## Decisions

1. **A food he names that is saved is that food.** Claude is given all of his own saved foods and picks by meaning, as it does past meals and recipes. (Amended 2027-01-01, #471: he can have many foods saved under a restaurant, and nothing there tells a restaurant's dish from a food he typed in himself. A food typed in with a brand goes only when he has eaten it in the last 30 days. Of the others Claude gets the brands alone, and says which one he names, in whatever spelling. The look-up then has his saved foods of it, before the food databases and the web, and one that fits is that saved food. The app matches no words itself: it would miss a nickname or a misspelling.) Only a past meal he points back at, and a recipe, come first. No estimate is asked for.
2. **Claude is sent no figure of a saved food and gives none.** It gets the name, brand and serving, and answers with which food and how much. The app scales the saved figures. This is ADR 419, 9, for one more source.
3. **When he does not say an amount the food can be counted in, Claude gives one.** A food kept per 100 g says nothing about what one sandwich weighs. Claude takes it from the diary, and else guesses. A guess is marked unsure until he gives the amount himself. Without it "a spicy deluxe" would say No amount each time.
4. **A restaurant he names once is each food's.** "Burger Barn spicy deluxe, half a medium fry" is two foods of Burger Barn. Each estimate is asked for with the restaurant, and a new food is saved with it as its brand.
5. **A food of the same name from somewhere else is not the one he named.** SparkyFitness matches an estimate to a saved food by name alone, so that match counts only when its brand is the restaurant he named. Otherwise the estimate's own figures stand.
6. **A saved food counts only with every figure listed.** SparkyFitness keeps 0 for a carb figure a product database does not have, so an imported food with 0 g is left out, as with a barcode (ADR 419, 8). One he made by hand, or one the app saved, may have 0 g.
7. **When the saved foods cannot be read, Claude is not asked,** as with the diary and the recipes. An estimate in place of a food he has saved would look like that food.
8. **A figure he corrects in Meal corrects the food.** When the meal is saved, SparkyFitness's food gets the four figures he approved, worked back to its own serving, and the next meal has them. Before, a corrected food was saved as a second one beside the wrong one. The correction goes before the meal, since SparkyFitness logs a food with the figures it has by then. If it fails, nothing is saved. The food no longer counts as an estimate.
9. **Some foods cannot be corrected, and those are saved as new ones, as before:** one that is gone, one kept in another unit by now, and one that is someone else's. A food under another name is a new one too. A new amount corrects nothing.
10. **What is logged is still what he approved** (ADR 410, 8). When the same food is in a meal twice and one is corrected, the other keeps the figures it was shown with, as a new food if they differ.
11. **A dish of a restaurant or maker he names is looked up, once.** The food databases he has on in SparkyFitness are asked first. When one lists that menu item, its figures are used, scaled to what he has. (Amended 2026-12-30: they are searched for its plain name on the menu, and something small he adds or leaves off, such as peppers or onion, still leaves it that item. An extra patty does not.) Else Claude looks on the web. Food with no restaurant or maker is estimated by SparkyFitness, as before.
12. **Only here may a figure be a model's own.** ADR 419, 9, stands for all that is his: Claude gives no figure of a past meal, a recipe or a saved food, nor of a food a database lists. For a dish no database has, it gives calories, carbs, protein and fat of one order. The app scales them.
13. **The web always gives a best guess.** Most small restaurants publish nothing. Claude then works it out from comparable dishes, and asks him nothing. (Amended 2027-01-01, #469: the restaurant's own pages are looked for first, and calories it publishes are used as they are, for the whole dish as served, with no bread or side added that he did not name (Connor), and with a large change of his own, such as "no bun", worked in. Carbs it does not publish are estimated to fit them, less the calories from alcohol, and the source says so. When his words fit more than one of its dishes, or none exactly, the row has the menu's name for the one taken. The row still says "web estimate".) (Amended 2027-01-01, #471: Claude may spend much more on one dish, as Connor asked. A second look that knows nothing of the first then checks the estimate. The first stands when they agree. When they differ, a third look decides and the row says "unsure", as it does when the check fails. The app compares them, and never makes a figure of two. When his words fit two or three dishes, or sizes of one, and it matters for the carbs or calories, the app asks him which. That is the one thing it asks.) "Nothing found" is for words that name no food.
14. **An estimate says that it is one, always.** The row says "web estimate", its panel lists the pages Claude took figures from under Sources, and SparkyFitness keeps it as an estimate. (Amended 2026-12-30: Connor had the panel's own words for it, and what makes up the carbs, removed. A page is listed only when Claude fetched it in that look-up, since a page he tapped was gone.) (Amended 2027-01-01, #471: a row whose two looks differ, or that could not be checked, says "unsure" in place of "web estimate".) The next time it says "saved estimate", without "unsure". Only figures he gives himself end that.
15. **It is saved once, under its restaurant.** Saving the meal saves the dish as a food of his with the restaurant as its brand, by one whole order. The next time it is a saved food (1), with no look-up.
16. **A database's food counts only with carbs and calories above 0,** since some give 0 for a figure they do not have (6).
17. **He waits for the web, with no quick figure first.** Connor chose this. The other foods of the sentence do not wait for it.
18. **Only a model's figure is saved as an estimate.** Until now SparkyFitness was told that of every new food, also one he typed or scanned.

**The screens of 11 to 17 were built without his "locked".** They were drawn (`mockups/now/mv*.png`). Connor on 2026-12-30: "Yeah, fine. That's fine. I don't want to lock it. Just build it, make it work."

## Consequences

- No copy of the old figures is kept. Meals already in the diary keep theirs.
- A correction stays when the meal's own save then fails. Try again sends it again.
- Eating a meal again from before a correction shows and saves its old figures, as a second food.
- A figure corrected in a small amount is coarse for the whole serving: 4 g in 5 g of syrup is 80 g in 100 g.
- Each sentence sends his saved foods along, so it costs more tokens. How many has not been measured.
- A soda water imported with a true 0 g is estimated, or found under Matches. SparkyFitness can still match an estimate to an imported food with 0 g by its name, as it could before. That is not changed here.
- SparkyFitness does not tell cheaply whether a food was ever eaten, so the 30 days of the diary that Meal reads stand for it (#471). A food he typed in with its maker, last ate before then and names without the maker is not matched. One from a barcode, a database or Meal has a source there, and always goes.
- A look-up on the web costs money each time: about 60 cents to $2 by the list prices with its check (#471), not measured. One at its limits costs more. It can take up to 5 minutes before it is given up, and up to 6 more for the check and the look that decides.
- A web estimate can be wrong by a lot. A second look checks it cold (#471), and can make the same mistake. The pages are there for him to look at.
- A true 0 g food in a database, such as a diet soda, is looked up on the web.
- Two orders by other names are two foods. SparkyFitness does not keep "1 order of 3 tacos", so the next time the row says "3 tacos".
- The figures of a saved food are only as good as they were when it was saved.
