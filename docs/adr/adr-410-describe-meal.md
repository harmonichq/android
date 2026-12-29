# ADR 410 — A described meal is saved before its carbs can be used

2026-12-29. Issue #410.

## Context

Connor describes a meal, and the model his SparkyFitness server uses estimates it. The carbs may then go into a bolus. A model's estimate can be wrong, a save can fail, and an answer can be lost on the way.

## Decision

1. **He approves every figure first**: calories, carbs, protein and fat, of the meal and of each ingredient (Connor, 2026-12-29). The meal's figures are the sum of its ingredients' as shown. The model's own total is not used.
2. **His approval saves the meal, and only a saved meal's carbs reach Carbs** ("sparkyfitness saves the meal, then I get the deliver option", Connor, 2026-12-29). When it is not saved, no button uses the carbs all the same. He types them. Saving at Deliver or Log was turned down: he wants the two apart.
3. **Nothing here can dose.** It fills Carbs, as his typing does. Next, Deliver and Log stay his.
4. **A save tried again is for the same meal at the same time**, and looks in the diary first, since the first try may have been saved with its answer lost. So the figures cannot be changed after a failed save, and the meal stays at hand, over closing the panel and new words, until SparkyFitness has said whether it has it. The panel can be closed while it saves, since Cancel bolus is behind it. A meal still at hand when the panel is opened afresh is only saved: he may have dosed it, so its carbs are not offered again. SparkyFitness v1.14.1 takes a retry id (`client_id`) for other entries, but this call refuses any field it does not know.
5. **https only.** The key is sent with every call, so an http address is refused and no redirect is followed.
6. **The address and key are typed on the phone** and kept encrypted, in neither a backup nor a transfer nor a problem report.

## Consequences

- A second entry is still possible when the server has not finished the first save by the time he taps Try again, or when the app is killed before he does. He removes it in SparkyFitness.
- A meal saved for a bolus he then does not deliver stays in his diary. He removes it in SparkyFitness.
- With the server out of reach, describing a meal gives no carbs. Typing them works as before.
- Until SparkyFitness is set up, Bolus and Log carbs are as they were.
