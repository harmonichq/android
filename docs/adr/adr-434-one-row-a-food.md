# ADR 434 — One row for each food he names

Status: accepted. Connor locked the design on 2026-12-30 ([design/meal.md](../design/meal.md)).

## Context

SparkyFitness estimates a described food as a list of ingredients, and Meal showed each as a row. A sandwich came out as bread, turkey, cheese and lettuce, on Meal and in his diary. Connor: "I did not eat a slice of lettuce for lunch, I had a sandwich."

## Decisions

1. **Each food he names is an estimate of its own.** An answer for several foods does not say which ingredient belongs to which food, so one estimate for all of them could not be split. It costs him one paid call for each food in place of one for the sentence.
2. **The estimates of a sentence are asked for at the same time.** Connor: "this needs to be snappy". Each row stands as soon as its own answer is in.
3. **Claude says which foods he names, and what he calls each.** A dish he describes with what is in it is one food. Its reading is trusted, as in [ADR 419](adr-419-meal.md), 16. Without a Claude key all he typed is one food.
4. **A food's carbs are the sum of its ingredients' whole carbs,** which he can open and see. They are what went to Bolus and Log carbs before for the same estimate.
5. **The diary gets the food and not its ingredients.** He eats a sandwich. The figures he approved are saved with it.
6. **A food of several ingredients is corrected through them.** He cannot type over its total or rename it. Connor was told this before he locked it.

## Consequences

- A meal eaten again has the sandwich as one food. Its ingredients are gone, so another amount of it is an amount of the whole.
- The diary has another nutrient of a food, such as fiber, only when every ingredient of it lists that nutrient.
- A food that was not found and that he has estimated goes by SparkyFitness's name for it, since his words point at another meal.
