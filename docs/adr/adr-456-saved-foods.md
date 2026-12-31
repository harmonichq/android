# ADR 456 — A saved food is used by name, with its own figures

Status: accepted. Agreed with Connor on 2026-12-30 (#456). It adds to [ADR 419](adr-419-meal.md) and [ADR 434](adr-434-one-row-a-food.md).

## Context

SparkyFitness has the foods he has saved, with figures he has checked. Typing "a spicy deluxe" still asked for an estimate, unless SparkyFitness happened to find one by the same name in grams. A restaurant he named went into one food's words and was lost for the others.

## Decisions

1. **A food he names that is saved is that food.** Claude is given all of his own saved foods and picks by meaning, as it does past meals and recipes. Only a past meal he points back at, and a recipe, come first. No estimate is asked for.
2. **Claude is sent no figure of a saved food and gives none.** It gets the name, brand and serving, and answers with which food and how much. The app scales the saved figures. This is ADR 419, 9, for one more source.
3. **When he does not say an amount the food can be counted in, Claude gives one.** A food kept per 100 g says nothing about what one sandwich weighs. Claude takes it from the diary, and else guesses. A guess is marked unsure until he gives the amount himself. Without it "a spicy deluxe" would say No amount each time.
4. **A restaurant he names once is each food's.** "Burger Barn spicy deluxe, half a medium fry" is two foods of Burger Barn. Each estimate is asked for with the restaurant, and a new food is saved with it as its brand.
5. **A food of the same name from somewhere else is not the one he named.** SparkyFitness matches an estimate to a saved food by name alone, so that match counts only when its brand is the restaurant he named. Otherwise the estimate's own figures stand.
6. **A saved food counts only with every figure listed.** SparkyFitness keeps 0 for a carb figure a product database does not have, so an imported food with 0 g is left out, as with a barcode (ADR 419, 8). One he made by hand, or one the app saved, may have 0 g.
7. **When the saved foods cannot be read, Claude is not asked,** as with the diary and the recipes. An estimate in place of a food he has saved would look like that food.

## Consequences

- Each sentence sends his saved foods along, so it costs more tokens. How many has not been measured.
- A soda water imported with a true 0 g is estimated, or found under Matches. SparkyFitness can still match an estimate to an imported food with 0 g by its name, as it could before. That is not changed here.
- One call reads up to 1000 foods. Past that, the last ones by name would be missing.
- The figures of a saved food are only as good as they were when it was saved.
