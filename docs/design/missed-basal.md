# Basal missed while the pump was stopped (#378)
Status: locked 2026-12-26. Connor approved the rule (the comment on the issue) and the picture's wording, "Missed basal" as the reason and as the row, both relayed by the coordinator.
Embodiment: shipped (revise). [now.md](now.md) and [oref0-on-now.md](oref0-on-now.md) hold for everything not named here.
Picture: `mockups/now/tu1-missed-basal.png`. Every value in it is made up. Now and the Forecast page are drawn by the app; the notification and the watch are drawings.

## The rule
There is no second offer. The missed basal is added to what the next suggestion needs, so there is one card, one amount and one Deliver:

    Missed basal = profile rate over the stop − rise since the stop began ÷ correction factor, never under 0
    Still needed = (Lowest − Target) ÷ correction factor − Bolus insulin acting + Missed basal

The rise comes off because it is already in Lowest: without that the same insulin is counted twice. Then come the limits of any suggestion: the room under Max on board, half of that, Largest.

| Settled | Choice | Why |
| --- | --- | --- |
| Which stop | One the wearer made on the pump, of 30 minutes or more | A short stop misses little. |
| Share | Half of the whole need, missed basal included | The half every suggestion has. |
| Largest | Applies, and no more than 30 minutes of basal if Largest is set higher | A suggestion is never smaller than it would be with no basal missed. |
| A bolus before the stop | Does not rule it out | Insulin still acting is taken off, as in any suggestion. |
| The start of the rise | The last reading in the 10 minutes before the stop | With none, nothing is added. |
| How long it stands | Readings in the first 15 minutes after resuming. An offer lasts as any does, 10 minutes after its reading at most | Later the rise shows in the readings. |
| Once | Any bolus after resuming uses it up, whoever gave it. Not sent does not. Kept through a restart | The pump's own last bolus and history say so; the app keeps no note of its own. |
| Two stops | Each on its own. A new stop drops what was left of the last | Adding them up guesses at what happened between. |
| Dismiss, Mute | As for any suggestion. While muted it is on Now with no notification, so it may pass unseen | |

## When it adds nothing
The normal suggestion then comes as ever, if there is one.
- **The stop was not the wearer's:** an alarm, a fault or the pump stopped it, even for a part of it, or its cause is not known. Control-IQ setting basal to zero is not a stop.
- **Glucose is low, or Lowest is below Target.**
- **Carbs are needed.** Then there is no suggestion at all.
- **Glucose fell more than 20 mg/dL** below where it was when the stop began, at any reading since.
- **A cartridge, tubing or cannula was filled** from 30 minutes before the stop on. How well a new site absorbs is not known yet.
- **Exercise was on** in the three hours before resuming, is on now, or the pump does not say. In the last two there is no suggestion at all (#376).
- **The phone lacks one of the pump's records** that could rule it out, or cannot date it. Around the end of a stop the phone asks the pump for its newest records and waits up to three seconds for them.

## The screens
- **Forecast page:** the short reason "Missed basal" whenever some was added, in place of "Heading above target", and a row, Missed basal 0.64 U, under Used. There the figures add up.
- **Now, the notification and the watch** have no new words. They show the amount and what is needed, as before. "needed" on Now opens the Forecast page.
- **The Bolus panel's comparison** does not count missed basal.

## What it does not cover
- **A pump taken off but left running.** Its history shows basal that was never received. Only the wearer can say it was off, and there is no way to say so.
- **Exercise the pump was not told of,** with steady glucose. The fall above is the only check for it.
- **What Control-IQ does next.** It can raise basal itself once insulin is back. The half, the 30 minutes of basal and the 15 minutes leave room for that.

## How it will be judged
Replaying recorded history cannot say how safe this is, or how well it works: a replay models neither the body nor Control-IQ. So each offer with missed basal keeps in the suggestion log how much of its need was missed basal (`missedBasal`) and what it would have suggested without it (`withoutMissedBasal`). Real outcomes are to be reviewed after about two months of use.

## Must survive
- Only Connor's tap on Deliver sends a dose.
- One suggestion at a time, on Now, the notification and the watch.
- Deliver sends only the amount shown, and only while it is current.
- No suggestion while the pump is stopped (#379), or in Exercise (#376).

## Amendments
- 2026-12-28 (#376) While Exercise is on, or when the pump does not say, no bolus is suggested at all. Before, the normal suggestion came without missed basal.
