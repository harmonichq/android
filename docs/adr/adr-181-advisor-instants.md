# ADR 181 — The advisor dates what the pump delivered by the pump's own records

Status: accepted, 2026-12-21. Changes what `adr-86-pump-clock.md` says of oref0. The store's writers stay as that record has them.

## Context

The store keeps the phone's wall clock with no offset, and the app reads it in the zone the phone is in now. `PumpClock` keeps its drifts against that zone too. After a change of zone or daylight saving, a bolus four minutes old was read as two hours old, or as still to come. The advisor then counted 1.56 U or 0.0 U on board where there were 3.99 U, and suggested more.

## Decision

1. **`PumpClock` also keeps the pump's offset from UTC**, with the first and last time it was measured, and the phone's offset the same way. `inSequence` dates a pump time by the pump's offset, whatever zone the phone is in.
2. **The advisor takes bolus and basal from the connected pump's own records**, dated that way. Each store row must have its record: the same sequence number and the same amount. Neither the store's times nor its basal lengths count: a move west shortens those lengths.
3. **An offset counts only for the time the pump can have had it**, from the last measurement of the one before to the first of the one after. The pump's own order settles the rest (`PumpClock.inSequence`). A record that can still be newer than it is dated is not guessed.
4. **What cannot be dated gives no suggestion**, with a reason. `docs/suggestions.md` lists each case.
5. **What the pump recorded before the update is dated as it was before it**, and suggestions go on. It is read through the old drifts, in the zone the phone was in when the offset was first measured. A change of zone or daylight saving after that does not move it.
6. **The store is written as before**, byte for byte. `StoredTimesTest` pins it.
7. **A pump glucose reading and the pump's rejection of one are dated the same way** (added 2026-12-23), so a rejected reading does not count as good after a change. The reading takes one moment (`PumpClock.moments`). The rejection marks every moment it can be from (`PumpClock.canBe`): when the pump's clock was set back near then, that is two, and one can be a reading the pump accepted. Marking the newest one stops the suggestion. Marking an older one feeds the forecast the accepted value before it, which can make a dose a little larger or smaller; missing the rejected one was judged worse. A reading the feed kept in the wrong place, before the phone's own clock was put right or by the app before this change, is marked there when it has the rejected one's value.

## Not chosen

* **One home zone for every stored time.** In the hour that clocks repeat, a 4.00 U bolus still counted as 0.0 U or 2.96 U.
* **Finding a set clock by the size of a jump in the pump's times.** Records missing for an hour look like a clock set an hour forward, and moved a bolus by hours.
* **An offset or instant in the store.** It would also mend Day (F24 in #162) and Now's chart (F23). It changes durable data and what Day shows on a trip, so it is a decision of its own. F23 turned out not to need it (below). Day's glucose line does, and #181 stays open for it.

## What is shown (2026-12-23)

`PumpClock.moments` dates what is shown by the same offset: Now's boluses, basal, last bolus and sensor end, and the watch's boluses. Each keeps the time the drifts give wherever the pump's offset allows that time, so with no change of zone, of daylight saving or of the pump's clock every time stays as it was. A time from before the kept offsets is read in the zone the phone was in then; one the phone's clock read twice, near a move west, takes the reading nearest the zone it is in now. Unlike the advisor's dates it never refuses: what cannot be dated shows as before. It is not used to count insulin on board.

Day's "Suggested" and "Pre-bolus" compare the moment the dose was sent with each moment the phone's clock can have read the stored time, by the offsets the phone kept. A time from before it kept any is also read in the zone the phone is in now.

Two limits, both until the phone next measures the pump's clock: a pump set by hand just after a move shows its times off by the amount it was set, and a phone whose own clock was set back while it was away shows them as the advisor dates them. On a new phone, a pump clock set back by hours soon after the first measurement, while the phone was away, can leave the times before it that much too late.

## Costs and limits

Each of these stops suggestions, and none makes a dose larger. `docs/suggestions.md` says when.

* A basal record that would count against another hour's scheduled rate, for up to 12 hours. A trip, a set clock or daylight saving can cause it when the profile has more than one basal rate.
* A new phone, for up to 12 hours: it cannot tell when the pump's clock was last set.
* A new pump or a history import, for 38 hours and the phone's offset from UTC. A zone-less row that far from the window could still be inside it.
* A pump clock set by a few minutes, set back during a gap in its records, or set more than once while the phone was away, for up to 12 hours and the amount it was set.
* A pump clock set wrong and put right within minutes, for about 12 hours after it was put right and the amount it was set forward.
* Records missing for over 15 minutes while the phone was away, until the phone has fetched them. They can hide a clock that was set and set back. The pump itself goes that long without a basal or bolus record less than once in three months, measured on a real pump's history, and it matters only if the phone was away then too.
* Carbs logged near a move west or the end of daylight saving, whose time the phone's clock read twice, or between a change of zone and the next measurement of the pump.
* A change of zone or daylight saving in the 12 hours *before* the update. After a move east, until insulin from before it is 12 hours old. After a move west, for about 12 hours after the update.

These can still be misdated:

* A pump clock set twice while the phone was away can leave a record up to 15 minutes too old, when no gap or step back in the pump's records shows it.
* A record can be further off in two rarer cases. Both need the pump's records to be missing for as long as the clock was set back. In one, the clock is set back while the phone is away and then forward in several steps of 10 minutes or less. In the other, the phone is there, and the clock is set back and put right between two measurements: a bolus in those minutes is too old by the full amount.
* A zone the phone was in only while the pump was out of reach is never seen, so carbs logged there can be misdated.
* A glucose reading the pump recorded after its clock was set and before the phone measured it again. It can be off by the amount the clock was set. Its rejection, once the clock is measured, marks both places.
* A glucose reading from while the phone's own clock ran behind for longer than its error. The pump's copy is marked when rejected, and Dexcom Share's may not be.
