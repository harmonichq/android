# ADR 410 — A described meal is saved before its carbs can be used

2026-12-29. Issue #410.

## Context

Connor describes a meal, and the model his SparkyFitness server uses estimates it. The carbs may then go into a bolus. A model's estimate can be wrong, a save can fail, and an answer can be lost on the way.

## Decision

1. **He approves every figure first**: calories, carbs, protein and fat, of the meal and of each ingredient (Connor, 2026-12-29). The meal's figures are the sum of its ingredients' as shown. The model's own total is not used.
2. **His approval saves the meal, and only a saved meal's carbs reach Carbs** ("sparkyfitness saves the meal, then I get the deliver option", Connor, 2026-12-29). When it is not saved, no button uses the carbs all the same. He types them. Saving at Deliver or Log was turned down: he wants the two apart. Since #443 the carbs of a meal whose save failed can be used too, by a tap of their own ([ADR 419](adr-419-meal.md), 20).
3. **Nothing here can dose.** It fills Carbs, as his typing does. Next, Deliver and Log stay his.
4. **A save tried again is for the same meal at the same time**, and looks in the diary first, since the first try may have been saved with its answer lost. So the figures cannot be changed after a failed save, and the meal stays at hand while the app runs, also when the panel is closed. New words look in the diary first: a meal it has is shown, and one it has not is dropped. The panel can be closed while it saves, since Cancel bolus is behind it. A meal still at hand when the panel is opened afresh is only saved: he may have dosed it, so its carbs are not offered again. Nor are they once he has typed other carbs than he approved it with. Every button that fills Carbs says with what, as Carbs stands then. SparkyFitness v1.14.1 takes a retry id (`client_id`) for other entries, but this call refuses any field it does not know.
5. **https only.** The key is sent with every call, so an http address is refused and no redirect is followed.
6. **The address and key are typed on the phone** and kept encrypted, in neither a backup nor a transfer nor a problem report.

## Added 2026-12-29 (#416): a meal eaten before

7. **A meal or food he has eaten before is picked, not estimated**, and goes through the same approval and the same save. Connor rejected setting up saved meals, so his diary is the list: there is nothing to maintain.
8. **What is saved is what he approved, also for a past meal.** SparkyFitness logs a food with its figures of today, which may have changed since he ate it, or since a search found it. The food is looked up before the save, and the approved figures become a new food when they differ. A figure he corrects in Meal goes to the food itself since #456 ([ADR 456](adr-456-saved-foods.md), 8).
9. **Estimate stays a tap of its own.** Words that match a past meal do not turn it into that meal: the match may be another portion or another dish, and he sees both.

## Consequences

- Meals are offered from the last 30 days. An older one is estimated again, or found as a food by its name.

- The meal at hand is only in memory. When the app is killed during a save or after one that failed, it is gone without a word. It fills no carbs, and nobody has asked whether it was saved.
- A second entry is still possible when the server has not finished the first save by the time he taps Try again, when the app was killed and he describes the meal again, or when the phone's time zone changed in between, since the diary is searched by the time of day. He removes it in SparkyFitness.
- A meal saved for a bolus he then does not deliver stays in his diary. He removes it in SparkyFitness.
- With the server out of reach, describing a meal gives no carbs. Typing them works as before.
- Until SparkyFitness is set up, Bolus and Log carbs are as they were.
