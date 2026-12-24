# ADR 347 — One rule each for stacked corrections and for lows treated with too much

Status: accepted, 2026-12-24. Decided by Connor. Amends what was copied from the Python engine ([#230](https://github.com/harmonichq/android/issues/230)).

## Context

Python judged stacked corrections and over-treated lows in more than one way, and not always as its own description said ([#347](https://github.com/harmonichq/android/issues/347)). Kotlin copied it as it was.

## Decision

Two corrections are stacked when the second comes up to an hour after the first. A bolus that was cancelled before it gave any insulin is stacked with none.

1. **Insulin still at work** is that of every bolus before the second correction, for food too. The second correction itself does not count, nor does a bolus at the same time. One correction alone was already judged this way.
2. **Every stacked pair in an episode is judged.** The last pair that brought on a low counts.
3. **Stacking counts from the start of its run**: the first of the corrections that each came up to an hour after the one before. A cause that comes before that wins, and one that comes after does not. A correction hours earlier has no part in it.
4. **A low starts an episode of its own only where it is judged to have been treated with too much.** So the rebound stops at the next meal, and a low that he said he ate nothing for is left with what came before it.
5. **Day tells a low that stacked corrections brought on**, whatever cause the episode of the corrections was given. It does the same for a correction on active insulin. Where more than one pair in an episode brought on a low, it tells the last one's (rule 2).

## Not chosen

* **Counting stacking from the second of the pair**, as Python's description says. A high that starts between the corrections would then take the episode. Insights would tell of a missed meal, and no longer of the corrections, even where a deep low followed them.
* **Counting the insulin of corrections alone.** Insulin for food still at work lowers glucose too.

## Consequences

* A bolus that was cancelled and given again is no longer stacked on itself.
* Causes in Day, and patterns, charts and the order of cards in Insights can change. No dose, suggested bolus, basal rate or carb ratio reads these causes.
* Kotlin now differs from Python on purpose. `OnPurpose.kt` names each place where it does in the made-up history, and the comparison finds any other. `compareEngines` on another history says that they differ where these rules matter.
* Two corrections with a meal, or the start of a high, between them can be in two episodes. They are then judged neither as stacked nor each alone.
