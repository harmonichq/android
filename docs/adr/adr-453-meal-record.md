# ADR 453 — A record of each meal, for a later model

Status: accepted.

## Context

A later model could learn how a meal of his raises his glucose. It needs to know which bolus or carb entry a meal fed, where each food's figures came from, which earlier meal it repeats, and when he ate. Meal had all of that while he approved a meal and kept none of it. SparkyFitness has the foods and their figures, and Harmonic has the insulin and the carbs. Nothing joined the two, and it cannot be worked out later.

## Decisions

1. **The phone keeps the record, in a file of its own.** SparkyFitness has no place for the bolus or for where a figure came from. Harmonic's store keeps its tables as they are, so that the previous build can still open it (#230).
2. **Lines are only added.** The file is `harmonic-meals/runs.jsonl`. A meal has a line when he approves it, one when SparkyFitness has it, and one for each bolus or carb entry its carbs went to. They share an id Harmonic makes when he approves the meal. No line is ever changed, so a line written late or never does not damage another.
3. **SparkyFitness's own id for the meal is kept** when it gives one. His later corrections are made there, and the id is how to find them.
4. **The estimate is kept beside a food only when he changed it.** Otherwise the food's own figures are the estimate.
5. **A number he types over a meal's carbs still joins the meal to the bolus or entry,** with the meal's carbs and the number sent. The number stays his own everywhere else in the app.
6. **When he ate is only in the record.** The carb entry keeps the time of Log, because carbs on board and the suggestions count from it.
7. **Nothing waits for the record, and nothing fails with it.** A line that cannot be written is lost. The meal, the bolus and the carbs go on.
8. **Nothing reads it yet.** It moves to a new phone with the rest of the app's files.

## Consequences

- The record starts with the build that has it. Earlier meals have none.
- The record is what he approved. A food he corrects later on Food is corrected only in SparkyFitness.
- A meal can have no `fed` line. [docs/meals.md](../meals.md#the-record-of-each-meal-453) says when.
