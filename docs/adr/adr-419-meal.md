# ADR 419 — A meal is rows from any source, saved once

2026-12-29. Issue #419. It adds to [ADR 410](adr-410-describe-meal.md), whose rules on approval, saving and dosing stand.

## Context

Describe meal took one description or one past meal at a time. What Connor eats is often a mix: a coffee he has every day, something a model has to estimate, and something he knows the figures of. Two sources meant two saves and two entries in his diary.

## Decision

1. **A meal is a list of rows, and each row's source is its own affair.** An estimate, a past meal, a saved food and his own figures all become the same row: a food with four figures, or the reason it has none. What is saved, added up and approved does not depend on where a row came from. A new source adds rows and changes nothing else.
2. **One save for all rows.** The meal is one entry in his diary, and it is there before its carbs go anywhere. SparkyFitness keeps all of its foods or none.
3. **A row with no figures blocks the save.** Its carbs are unknown, not 0 g, and a total without it would be a wrong dose. He fills it in, tries again or removes it.
4. **An answer belongs to the row that asked.** Rows are estimated side by side while he goes on adding. An answer whose row or meal is gone is dropped.
5. **A meal whose carbs may be used already is only seen through.** That is one he left, one he changed Carbs after, or one found in the diary when he goes back. It shows Saved in SparkyFitness with Done alone and puts nothing in Carbs. ADR 410 offered the carbs of a meal found that way; now they are his to type.
6. **Try again says only that.** ADR 410 had every button that fills Carbs say with what. The locked page has the meal's figures standing above Try again, and Carbs cannot have changed since he approved them: if it has, the meal is only seen through.

## Consequences

- The meal's name is made from its foods, or is his own. The model's name for a whole estimate is not shown.
- A correction makes the row's figures his, and the row no longer says where they were from.
- A renamed food is saved as a new food. SparkyFitness would log its own under its old name.
- The meal at hand is still only in memory, as ADR 410 has it.
