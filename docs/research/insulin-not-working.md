# Can the app tell that insulin is not working?

2027-01-02. Issue #96, piece 1. Not with this rule: it warns too often when nothing is wrong.

## The rule

A warning to check the infusion site when all of these hold:

* glucose has been over 180 mg/dL for 2 or 3 hours, with no gap in the readings over 15 minutes and none rejected;
* the bolus insulin that acted in that time, on the curve the suggestions use ([ADR 177](../adr/adr-177-forecast-suggestions.md)), should have brought it down 40, 60 or 80 mg/dL by the correction factor;
* it came down less than a tenth, a quarter or a half of that;
* no carbs in the last 3, 4 or 5 hours;
* no stop of the pump and no refill in the time it was high.

`InsulinNotWorking`, in the tests of `harmonic-suggestions`, is that rule. Nothing in the app uses it.

## How it was tried

`InsulinNotWorkingReplayTest` ran all 54 settings over about six months of Connor's history, on his Mac. The setting was chosen on the earlier half and scored on the later half. A warning counts as a likely false alarm when glucose came back under 180 before any new site: the old one was working. The bar, set before the run, was one false warning a month.

## What came out

* **No setting passes.** The strictest gave about two false warnings a month on the days it was not chosen on. The one first drafted gave more than twice that.
* **Nearly every warning was a likely false alarm**, by day and by night.
* **A new site soon after a warning was hardly more common** than after any high reading.
* **The cause seen in the days looked at:** a high that lasts after food, with several boluses on top of each other. The rule fires just before they show.

So a shift in sensitivity of some 15% cannot be read from the same signal either. A much larger one is already lost among ordinary days.

## What is not known

* How many failing sites it would catch. Nobody has the dates of any.
* Whether a stricter rule works: over 180 for 4 hours, and not falling now. It looked better, but it was found by looking at all of the days, so it proves nothing. It can be tried on new days. The phone's record of decisions ([ADR 386](../adr/adr-386-decision-record.md)) keeps what that needs, except the stops and refills, which the store has.
* The store does not say which readings the pump rejected, and not every carb was logged in those months.
