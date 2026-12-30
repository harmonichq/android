# ADR 419 — A meal is rows from any source, saved once

2026-12-29. Issue #419. It adds to [ADR 410](adr-410-describe-meal.md), whose rules on approval, saving and dosing stand.

## Context

Describe meal took one description or one past meal at a time. What Connor eats is often a mix: a coffee he has every day, something a model has to estimate, and something he knows the figures of. Two sources meant two saves and two entries in his diary.

## Decision

1. **A meal is a list of rows, and each row's source is its own affair.** An estimate, a past meal, a saved food and his own figures all become the same row: a food with four figures, or the reason it has none. What is saved, added up and approved does not depend on where a row came from. A new source adds rows and changes nothing else.
2. **One save for all rows.** The meal is one entry in his diary, and it is there before its carbs go anywhere. SparkyFitness keeps all of its foods or none.
3. **A row with no figures blocks the save.** Its carbs are unknown, not 0 g, and a total without it would be a wrong dose. He fills it in, tries again or removes it.
4. **An answer belongs to the row that asked.** Rows are estimated side by side while he goes on adding. An answer whose row or meal is gone is dropped.
5. **A saved meal's carbs are offered only while it is known that they were not used.** Known means that the pump, its history on the phone, the bolus layer and the carb log were all read and none has a bolus or carbs since the save. Yes, and not known, both show Saved with Done alone. A meal he left, one he changed Carbs after, and one found in the diary when he goes back go by the same rule: nothing is put in Carbs without another tap.
   - The phone's own list of boluses was not enough. The pump's history can be behind, and a bolus given on the pump would then be missed.
   - The offer ends at the tap on Deliver or Log, not at the answer, since a bolus with no answer may be running. Only NOT_SENT and NOT_LOGGED bring it back. A later Check again does not.
   - Any Deliver ends every offer, also when the bolus had nothing to do with the meal. He then types the carbs, which is the safe side.
   - A Try again in the same visit goes by it too. The panel can have stood open while he dosed on the pump. Only a first save that is answered within a minute puts the carbs in without asking.
   - It lasts 2 hours.
6. **Try again says only that.** ADR 410 had every button that fills Carbs say with what. The locked page has the meal's figures standing above Try again, and Carbs cannot have changed since he approved them: if it has, the meal is only seen through.
7. **A barcode is read by Google's scanner and looked up by SparkyFitness.** Connor chose live scanning only, with no photos. The scanner is a screen of Google Play services, so the app has no camera permission and no scanner of its own. `harmonic-ui` sees only `BarcodeScanner`; the app's own is `GoogleBarcodeScanner`.
8. **A product's figure counts only when something shows that it is listed.** SparkyFitness gives 0 for one it does not have, which would be a wrong dose. For Open Food Facts the product's own record decides. Other outside sources have no such record that was checked, so there carbs of 0 are not listed. A saved food that came from a product database may hold the same 0, so it counts only in one made by hand. This asks him now and then for a 0 that was right, and never takes an unknown for one.
9. **Claude picks the past meal, and the diary has the figures.** Connor chose a model call for sentences such as "same as lunch yesterday" ("AI call"), with a key of its own. Claude gets his meals without their figures and answers with their numbers, so it cannot put a wrong figure in a dose. It can pick the wrong meal, and each row, or its panel while it has no amount, says which one it is from.
10. **A part that points at a past meal is never estimated unless he asks for it.** Not found, and no answer, are rows with no figures, and block the save as in 3. An estimate in their place would look like the meal he meant. Claude has to account for all his words, or its answer is a failed one: a part it left out would be estimated with the rest, or missing.
11. **The Claude API is called without Anthropic's library.** It is one request, made as SparkyFitness's are, by the same function (`request`). The library would be a new dependency for that alone.
12. **The app works out a share of a recipe, from the whole and before rounding.** SparkyFitness's own way of working out a recipe with a figure missing was not read, so the app adds up the foods itself and leaves out any recipe it cannot add up in full. A share of rounded figures would be off by more the more it is split.
13. **A share is saved as one new food, in recipes or servings.** Its figures are then those he approved, also when he changes the recipe later. An amount in g would claim a weight that nobody weighed.
14. **How much is asked with nothing chosen.** A share or a count picked beforehand would put carbs in the meal that he did not say.
15. **Each row keeps which sentence it came from.** Edit replaces the foods of its sentence, whichever way he adds in their place. The words cannot say which rows those are: a corrected row no longer has them, and two sentences can be the same. Without it a sentence's foods could be in the meal twice.
16. **Claude copies the amount and the app reads it.** "1/4 serving" becomes carbs only by the app's own arithmetic, from words that are his. A number from Claude would be a figure from a model in a dose, and nobody would see it. The words must not cut a longer amount, since "1/2" of "1 1/2" would be a third of what he said. Whether they count servings or a share is Claude's reading, and the row says what was taken.
17. **What cannot be worked out says No amount.** Claude flags a change that its answer has no place for, and the app adds no rule for it. A share of a past meal with a swap in it is one: his words do not say whether the new food is shared too, and either guess could be a wrong dose. So the new food says No amount too, also when it is a recipe, a past meal or an estimate, and never stands at its full figures. An estimate is kept as what his amount is worked out from. With no food of that meal left, the whole part is Not found, since the row would otherwise not say that his share was dropped.
18. **His recipes go to Claude by name, day, servings and foods, without figures,** as his meals do in 9. One the app cannot add up goes by its name alone, so that words that point at it are Not found and not estimated.
19. **A food that is dropped is named.** A past meal with one food fewer looks like the meal, so the page says what was left out.

## Consequences

- The meal's name is made from its foods, or is his own. The model's name for a whole estimate is not shown.
- A correction makes the row's figures his, and the row no longer says where they were from.
- A renamed food is saved as a new food. SparkyFitness would log its own under its old name.
- The scanner needs Google Play services and adds Google's libraries to the app. Without them, or before Google Play has fetched it, the digits can be typed.
- The meal at hand is still only in memory, as ADR 410 has it.
