# ADR 399 — After a pre-bolus, suggested boluses aim at its target

2026-12-28. Issue #399.

## Context

A pre-bolus (#54) is a correction given before a meal, down to a low target, 80 mg/dL unless he changes it. Its Finish at the meal takes off the part below the usual target. From 2026-12-17 nothing was suggested while one was pending (Connor: "Yes, pause them"). On 2026-12-28 he asked for the opposite: suggestions down to the pre-bolus's target, for up to 30 minutes after it.

## Decision

1. **A suggested bolus aims at the target the pending pre-bolus was given with**, and never above the profile's. Everything else in the rule stays: the pre-bolus counts as insulin acting, half of what is needed is suggested, and Max on board and Largest hold.
2. **The low threshold stays the profile's.** It is worked out from the target, so it would fall from 75 to 60 with a target of 80. The lower target says where to bring glucose, not what is low.
3. **It ends with the pre-bolus**: at its Finish, its X, or 30 minutes after it was sent, which is when a pre-bolus lapses already. There is no setting. A suggestion worked out for the lower target ends then too, and Deliver refuses it.
4. **Carbs needed stays silent**, as it was. A reading that asks for carbs still stops the bolus.
5. **Each saved decision has the pre-bolus's target and its end** in what the rules were given ([ADR 386](adr-386-decision-record.md)).

## Consequences

* **Finish does not know of suggestions delivered below the usual target.** It takes off the pre-bolus's own part below target, as far as the pump's calculator left it. In a simple model, where glucose moves only by a rise and by insulin acting, these suggestions left nothing more in after a Finish when the pre-bolus was given at or over the usual target. When it was given under it, up to the part from its blood sugar up to the usual target stayed in: at 34 mg/dL per unit and a pre-bolus at 80, up to 0.83 U. Changing what Finish takes off changes a meal's dose, and is Connor's to decide.
* A meal bolus given on the pump itself does not end a pre-bolus, so it does not end the lower target either.
* A Finish whose answer from the pump was lost is not in the record of pre-boluses until he checks it. So any bolus sent from the app after the pre-bolus ends the lower target as well, unless it was a suggestion or is known not to have been sent. Now then still lists the pre-bolus as pending, and Carbs needed can show beside it.
* The carb-rise test does not start while a pre-bolus is pending. Until now it could not, as there was no answer about carbs then.
* When the record of pre-boluses cannot be read, the usual target is used.
