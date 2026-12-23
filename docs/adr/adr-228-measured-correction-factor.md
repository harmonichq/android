# ADR 228 — A tuning round may measure and recommend a correction factor

Status: accepted, 2026-12-22. Issue #228, part of #226. For the phone app it replaces rules 1 and 2 of the website's ADR 564 (harmonichq/harmonic), only as far as the decision below says.

## Context

The correction factor is how far one unit of insulin lowers glucose. The app's rule was that it is never advised. The rule came from the website's ADR 564, which also ruled out finding it by asking the wearer to run an experiment.

That rule was written about everyday history with Control-IQ running. Control-IQ changes insulin in response to glucose every five minutes. Glucose and insulin then move together, and nothing in the history shows what insulin did by itself. Several ways of reading the factor from history were tried, and all failed. That finding stands.

ADR 564 said the question reopens only on new identification evidence: a reason to think a method can tell insulin's effect apart from everything else. Tuning rounds are that evidence. They are short tests the wearer chooses to run.

## Decision

1. **A correction factor may be shown and recommended when a tuning round measured it.** There is one measured value, not one per profile segment.
2. **Everyday history still never produces one.** Logged rescue carbs, and the correction that follows a carb-rise test, may add weak readings to a value that rounds measured. They never make one by themselves.
3. **The measured value is shown beside the pump's programmed value**, with a range no narrower than its readings support.
4. **A recommendation appears only when the measured range excludes the programmed value.** When the range includes it, the app says the setting looks right (amended 2026-12-23, below).
5. **Nothing changes on the pump unless the wearer enters it there.** The app never changes a pump setting from a measured value.
6. **The app never names an insulin dose for a round and never sends insulin for one.** The Bolus panel the wearer opens is unchanged (amended 2026-12-22, #218, and 2026-12-23, below). Any correction is what the pump's own calculator gives, and the wearer gives it.
7. **The wearer decides to run a round.** The app may propose one, but never starts one or switches Control-IQ. Turning Control-IQ off is the wearer's decision with their care team. A round changes no low alert of the pump or of the sensor's own app. Harmonic has none of its own (amended 2026-12-22, #218).

## Why the old reason does not apply

The old reason was that the pump reacts while it is being measured. A round removes that reaction.

* **With Control-IQ off, the pump does not respond to glucose.** It gives the programmed basal and nothing else, so its reactions cannot hide the effect being measured.
* **Fast carbs are an input the pump cannot answer quickly.** They raise glucose sooner than insulin can lower it. This is why rescue carbs say something even with Control-IQ on, and why they count for little: the pump still reacts later.

In a carb-rise test the wearer eats a known amount and takes no insulin. How far one gram raised glucose, times the carb ratio, is the correction factor. In an overnight correction round the drop from a known dose gives it directly.

## Terms

This repo has no glossary of its own for terms that are not on a screen yet, so they are defined here.

* **Round** (or tuning round): one short test of one pump setting, which the wearer chooses to run under stated conditions.
* **Reading**: one result that counts toward a setting's measured value, tagged with its source. A clean round gives a full one; rescue carbs or a follow-up correction give a weak one.
* **Measured value**: what the readings so far say a setting is, with its range. It is not the programmed value, which is what the pump holds.
* **Carb-rise test**: a round with Control-IQ off and nothing on board, in which the wearer eats a measured amount of fast carbs, takes no insulin, and the app reads how far glucose rises.
* **Overnight basal round**: a night with Control-IQ off and nothing on board, to see whether the programmed basal holds glucose flat.
* **Overnight correction round**: a night with Control-IQ off after one correction from the pump's calculator, to see how far it lowers glucose. It comes only after overnight basal is known to hold.

## Scope

All tuning-rounds logic is built in the phone app, in Kotlin. The website repo and the Python engine embedded in the app are not changed for this work. The engine still gives no correction factor, so Insights still draws none from its answers.

This record changes no screen, model or suggestion. Suggested boluses, carbs needed and carbs on board keep using the programmed correction factor.

## Not chosen

* **Randomly varying the size of the app's own bolus suggestions.** A smaller suggestion leaves the need in place, so the app suggests the rest again and Control-IQ fills in. Harmonic does not control the pump, so it cannot hold such an experiment steady.
* **Carb-rise tests of 30 g.** The spike is too large. 15 g is the default and 20 g is the most the app offers.
* **Daytime basal rounds.** The fast is too hard, and a long fast distorts the result.
* **Correction rounds the app detects during the day.** The pump corrects first, so a fitting moment does not come up while the wearer is awake.

## Limits

* No round has been run yet. The first carb-rise tests are run by hand, to check the arithmetic (#227).
* A carb-rise test depends on the carb ratio. An error in the ratio passes straight into the correction factor. The overnight correction round does not use the ratio, so it is the cross-check.
* With Control-IQ off, the pump does not cut insulin ahead of a low. The only safeguard is the low alert of the pump or of the sensor's own app; Harmonic sounds none (amended 2026-12-22, #218). The overnight correction round is where that matters most.

## Amendment 2026-12-23 (issues #222 to #225): agreement is drawn, and the Bolus panel has one mark

[The design of the setting pages and the other rounds](../design/tuning-rounds.md) changes what two rules show.

* **Rule 4:** the words "looks right" are no longer shown. The band shows agreement: the pump's value stands inside the measured range. When a recommendation appears is unchanged.
* **Rule 6:** the Bolus panel gains an amber "Control-IQ Off" mark beside its title, or "Control-IQ Unknown", from a round's last step until the pump says Control-IQ is on. Nothing else on the panel changes: the mark blocks nothing and changes no amount.

## Amendment 2026-12-23 (issue #222): rescue carbs add no reading

Rule 2 let logged rescue carbs add weak readings. [ADR 222](adr-222-after-test-corrections.md) drops them. The correction after a carb-rise test stays.
