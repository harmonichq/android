# ADR 222 — The correction after a carb-rise test is a weak reading; rescue carbs are none

Status: accepted by Connor in chat, 2026-12-23. Issue #222, part of #226.

## Context

[ADR 228](adr-228-measured-correction-factor.md) lets logged rescue carbs and the correction after a carb-rise test add weak readings to a correction factor that tests have measured. [ADR 229](adr-229-correction-factor-estimate.md) weighs them. [The design](../design/tuning-rounds.md) left their limits to be worked out from Connor's own history, with none guessed. That was done on their Mac, and the copy was deleted. No figure of theirs is here.

## Decision

**Rescue carbs are not a reading.** In Connor's history, how far glucose rose after a low hardly followed how much they ate, and lows with nothing logged rose almost as far. The values scattered far more than a weak reading may, and leaned toward a lower factor, which asks for more insulin. Told that they are mostly noise and lean that way, and asked whether to leave them out and build only the corrections: "Great, drop one. Sounds good". The source, its row and its word are gone. Logging carbs is unchanged.

**The correction after a test is one,** when all of these hold:

| What | Rule | Why |
| --- | --- | --- |
| Which bolus | the first of the wearer's after a carb-rise test that counted, with no carbs, not given over time | The design's. A later one has the first still at work. |
| Control-IQ | the pump has said it is on by 10 minutes after the bolus | The design has it on. The pump says so every five minutes, so its word can come just after the bolus. |
| Settled | the first half hour with no more than 15 mg/dL between its highest and lowest, 2 to 5 hours after the bolus | Of the wearer's past corrections, stricter or later ones were fewer and scattered no less. |
| The fall | from the last reading before the bolus to the mean of that half hour, at least 40 mg/dL | Smaller falls gave erratic values. |
| The units | what acted between the bolus and then, at least 0.2 | See below. Dividing by next to nothing says nothing. |
| Left out | carbs logged, or another bolus of the wearer's, between the test and then; a reading missing at the bolus, or more than one as it settles | The design's. |

**The units** are every bolus and all basal above or below what is programmed, Control-IQ's included, each by the share of it that acted between the bolus and when glucose settled, on the curve the suggestions use ([ADR 177](adr-177-forecast-suggestions.md)). Insulin from before the bolus counts the same way, for what it had yet to do.

**A source that disagrees is left out.** It has at least 3 readings, all to the same side of what the tests alone give, and its middle one is outside the tests' range. It then reads "Not counted" and is in neither the value nor the range. That is judged each time, so it counts again when it no longer holds. The estimate with the overnight corrections left out judges it by its own tests.

**Nothing of a reading is kept.** `AfterTestCorrections` works them out again from the pump's history, the glucose readings and both carb logs after every change to what is stored. So carbs logged late, changed or taken out ([#310](https://github.com/harmonichq/android/issues/310)) count as they are now. `TuningRounds` holds them beside the stored readings and never writes them to its file, so everything that reads the correction factor has the same ones.

**It waits for the pump's history.** Until that reaches the time glucose settled, with no record missing and no bolus still open in it, there is no reading.

## Not chosen

* **Rescue carbs at a smaller weight.** They would still lean toward more insulin.
* **Keeping each reading in the rounds' file.** It would go stale when a carb entry is changed.
* **All insulin since the bolus, acted or not.** Some of it has done nothing yet, and the value would read low, which asks for more insulin.

## Limits

* The past corrections the limits come from did not follow a test, for none had been run. They were ones with no carbs or bolus of the wearer's for four hours before.
* The pump's own factor sized those boluses and Control-IQ steers glucose to its target, so part of their agreement with it is built in.
* Carbs eaten and not logged make a reading low.
* The curve is a fitted one. If insulin acts slower than it says, a reading comes out low.
* The records are those of the pump connected now, and a new phone does not get the glucose readings ([ADR 187](adr-187-backup.md)). After either change, the earlier corrections are gone. The tests' own readings stay.
* A bolus more than 12 hours after the test is not looked for.
* No carb-rise test has been run, so this was tried on made-up data only.
