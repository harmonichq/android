# ADR 431 — Food: his day in SparkyFitness

Status: accepted. Connor locked the design on 2026-12-30 ([design/food.md](../design/food.md)).

## Context

Connor wants to see what he can still eat today. SparkyFitness already has his food diary, his goals and what his watch says he burns. Connor: "I don't want to build anything too custom for calorie counting in our app."

## Decisions

1. **The goal follows the watch, by SparkyFitness's own rule.** It is the day's burn less the deficit he set there. He was offered a flat goal and chose the watch: "I want to maintain that deficit."
2. **Harmonic works out no calories of its own.** Left, burn and deficit are the server's figures, each as the server rounds it. The goal shown is eaten plus left.
3. **Meals have no budget.** SparkyFitness has one for each meal. Budgets that adjust to what was eaten were talked through, and Connor dropped them: "that simplifies right?" Each meal shows how its calories split.
4. **A change to a food is made in SparkyFitness only.** The carbs in Harmonic stay as logged, since doses were worked out from them. Nothing on Food reaches a dose. When the changed meal's carbs are not used yet, Meal stops offering them, since they are the old ones.
5. **A corrected food keeps the name and figures of its entry.** SparkyFitness would take the food's present ones for an amount alone. The app sends the entry's own with it.
6. **A change that failed can be sent again.** Its answer may have been lost after SparkyFitness made it. Correcting and moving again end the same, and a food already gone counts as deleted.
7. **Food is there only while SparkyFitness is connected.** Connor: "this is pretty niche."
8. **Undo comes before SparkyFitness is asked** (#443). It cannot bring back an entry it deleted with the same id and figures, so the app waits out Undo first. If Android ends the app in those 10 seconds, nothing was deleted.
9. **"Harmonic still has 45 g" is said only when there is no doubt** (#443). Nothing ties a meal in the diary to a dose or carbs in Harmonic. So the line needs exactly one entry of the meal's carbs, from its time to 2 hours after. Late in the evening those hours run into the next day, and then nothing is said.

## Consequences

- While the day runs, the burn is SparkyFitness's estimate for the whole day. On a quiet day the goal stays too high until the day is over.
- Carbs in Harmonic and in the diary can differ after a correction.
- The nutrients Harmonic does not show, such as fiber, become the food's present ones when an entry is corrected.
- Another version of SparkyFitness can answer differently. These calls are read from its source at v1.14.1.
