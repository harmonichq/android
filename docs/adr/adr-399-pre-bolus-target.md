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
6. **Finish takes off what delivered suggestions put below the usual target**, by the rule it has for the pre-bolus's own part. Connor, 2026-12-28, asked whether it should: "Take it off. Finish subtracts it like the pre-bolus; one more build, review and suite". The part is the dose sent less the insulin still needed, when it was suggested, to reach the usual target; never under zero. It counts once the pump is known to have the bolus, as a pre-bolus waits only then, and what the pump reports it did not deliver comes off that part first. The pre-bolus's part and this one together are at most the pump's insulin on board less what its calculator took off, the pre-bolus's first, and this one never more than the dose has left.
7. **It has a line of its own on Finish**, Suggested over "below target", there only when it takes something off. In the Pre-bolus line the sum would stand beside the pre-bolus's time, and could be more than that pre-bolus was. Shown the picture, Connor said "Approve the line".

## Consequences

* In a simple model, where glucose moves only by a rise and by insulin acting, a meal with a pre-bolus, suggestions and a Finish now comes to the same insulin as one without, whether the pre-bolus was given under, at or over the usual target. Before point 6 it left up to 0.83 U more in, at 34 mg/dL per unit and a pre-bolus given at 80.
* The watch app shows one Pre-bolus row. The phone gives it the two parts added up there, and the same dose.
* A suggestion's part below target counts as food in the bolus's food and correction parts, as a pre-bolus's does ([ADR 330](adr-330-food-and-correction.md)).
* A suggestion the pump has not answered for is not taken off, until the pump says it had it. Nor is one he canceled, until the pump says how much went in. If it never says so, what did go in below target stays in.
* A suggestion delivered from the notification or the watch while Finish is open changes its dose. On the phone, Next, Deliver or Try again then sends nothing and goes back to the first step, with his carbs. On the watch the Finish comes back Not sent, with no Try again, and he enters the carbs again. This holds also when the 30 minutes ran out, or the app started again, in between: each suggestion is in the pre-bolus's record.
* Any suggestion the pump took since counts for this, also one with nothing below target: it is insulin the dose was worked out without. So does one ending: a dose worked out while it ran has the pump's insulin on board as it was then. The new dose is worked out with the pump's insulin on board asked for after the last bolus was sent or ended, on the phone and the watch, for every bolus. The phone looks after the pump said how its last bolus went, and once more just before the message that delivers the Finish. If the record cannot be read then, the Finish is not sent. A Finish stopped at that last look may have left its carbs in the pump's history, as any bolus stopped there may.
* After a restart the phone no longer has the figures a watch's Finish was worked out from. It then refuses one whose pre-bolus had any suggestion delivered, once, and he asks for the dose again.
* Once the 30 minutes ran out, carbs entered again on the watch are a plain bolus, as they were before: nothing is taken off for the pre-bolus but what the pump's calculator counts. On the phone an open Finish stays a Finish.
* On Finish's last step the lines scroll when they do not fit, with the largest text and a dose he typed, so that Deliver stays on screen. This holds for every bolus's last step, and changes nothing where they fit.
* A meal bolus given on the pump itself does not end a pre-bolus, so it does not end the lower target either.
* A Finish whose answer from the pump was lost is not in the record of pre-boluses until he checks it. So any bolus sent from the app after the pre-bolus ends the lower target as well, unless it was a suggestion or is known not to have been sent. Now then still lists the pre-bolus as pending, and Carbs needed can show beside it.
* The carb-rise test does not start while a pre-bolus is pending. Until now it could not, as there was no answer about carbs then.
* When the record of pre-boluses cannot be read, the usual target is used.
